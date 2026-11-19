package sink

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"regexp"
	"strconv"
	"strings"
	"time"

	_ "github.com/go-sql-driver/mysql" // MySQL / Doris（Doris 走 MySQL 协议）
)

// MySQLSink 写 MySQL 或 Doris（同一协议、同一实现，只换 DSN 与表名）。
//
// 与 Python 版的差异：用 database/sql 连接池替换裸 pymysql 连接——
// 失败重连、并发写都由池管，不再自己维护 conn。
type MySQLSink struct {
	db    *sql.DB
	table string
}

// jdbcURLRegex 从 `jdbc:mysql://host:port/db` 里取出 host / port / db。
//
// 只认这个前缀（配置由 compose 传，见 SINK_MYSQL 说明）——宁可明确拒绝，
// 也不猜其它 JDBC 变体（如 `jdbc:mysql://host/db?param=x`，参数交给 DSN 选项）。
var jdbcURLRegex = regexp.MustCompile(`^jdbc:mysql://([^/:]+)(?::(\d+))?/([A-Za-z0-9_]+)`)

// ParseMySQLSpec 解析一条 MySQL 目标配置。
//
// 形如 `jdbc:mysql://db:3306/hermitixorbit,hermitixorbit,hermitixorbit`（地址,用户,口令）。
// 返回 DSN 与表名；地址不合法或用户为空时报错（口令允许空——本地无口令实例）。
func ParseMySQLSpec(spec, defaultTable string) (dsn, table string, err error) {
	parts := strings.SplitN(spec, ",", 3)
	url := strings.TrimSpace(parts[0])
	user := ""
	if len(parts) > 1 {
		user = strings.TrimSpace(parts[1])
	}
	password := ""
	if len(parts) > 2 {
		password = parts[2]
	}
	table = defaultTable
	if len(parts) > 3 && strings.TrimSpace(parts[3]) != "" {
		table = strings.TrimSpace(parts[3])
	}

	m := jdbcURLRegex.FindStringSubmatch(url)
	if m == nil {
		return "", "", fmt.Errorf("MySQL 目标地址不合法：%s（应为 jdbc:mysql://host[:port]/db）", url)
	}
	if user == "" {
		return "", "", fmt.Errorf("MySQL 目标缺少用户名：%s", spec)
	}
	host, port, db := m[1], m[2], m[3]
	if port == "" {
		port = "3306"
	}
	// parseTime=true：把 DATETIME 读成 time.Time（本服务只写不读，但驱动程序要求可解析）
	dsn = fmt.Sprintf("%s:%s@tcp(%s:%s)/%s?charset=utf8mb4&parseTime=true&loc=Local&timeout=10s",
		user, password, host, port, db)
	return dsn, table, nil
}

// NewMySQLSink 建立连接并确保目标表存在。
func NewMySQLSink(spec, defaultTable string) (*MySQLSink, error) {
	dsn, table, err := ParseMySQLSpec(spec, defaultTable)
	if err != nil {
		return nil, err
	}
	db, err := sql.Open("mysql", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(4)
	db.SetMaxIdleConns(2)

	s := &MySQLSink{db: db, table: quoteIdent(table)}
	if err := s.ensureTable(); err != nil {
		_ = db.Close()
		return nil, err
	}
	return s, nil
}

// Name 实现 Sink。
//
// table 存的是带反引号的标识符（quoteIdent 的输出，用于拼 SQL），展示时要剥掉，
// 否则日志里会出现 `mysql:`perf_sample`` 这种带引号的名字。
func (s *MySQLSink) Name() string {
	return "mysql:" + strings.Trim(s.table, "`")
}

// ensureTable 建目标表（IF NOT EXISTS 幂等）。
//
// 这张表是**消费链路私有存储**——不在平台主 schema（插件铁律管的是平台建表脚本）。
// 唯一键与 Python 版完全一致（execution_id, ts, label(191), thread(191)）：
// 前缀长度 191 是 InnoDB 索引键长限制下的取值，改它会让老数据失去幂等保护。
func (s *MySQLSink) ensureTable() error {
	ddl := fmt.Sprintf(`create table if not exists %s (
		id bigint not null auto_increment primary key,
		execution_id bigint not null,
		ts bigint not null,
		label varchar(512),
		elapsed int,
		latency int,
		response_code varchar(32),
		success tinyint,
		thread_name varchar(255),
		bytes bigint,
		url varchar(1024),
		create_time datetime default current_timestamp,
		unique key uk_perf_sample_%s (execution_id, ts, label(191), thread_name(191))
	) engine=InnoDB default charset=utf8mb4`, s.table, strings.Trim(s.table, "`"))
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	_, err := s.db.ExecContext(ctx, ddl)
	if err != nil {
		return fmt.Errorf("建表 %s 失败：%w", s.table, err)
	}
	return nil
}

// Write 实现 Sink：批量 insert ignore（唯一键冲突即重复数据，忽略）。
func (s *MySQLSink) Write(ctx context.Context, rows []Sample) error {
	if len(rows) == 0 {
		return nil
	}
	const stmt = `insert ignore into %s
		(execution_id, ts, label, elapsed, response_code, success, thread_name, bytes, latency, url)
		values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
	query := fmt.Sprintf(stmt, s.table)

	writeCtx, cancel := context.WithTimeout(ctx, 60*time.Second)
	defer cancel()

	// 一批一个事务：要么整批落库、要么整体回滚（位点不提交，下轮整批重放，
	// 由唯一键 ignore 兜底幂等）。半批落库会让「失败」变成说不清的状态。
	tx, err := s.db.BeginTx(writeCtx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }() // 成功后再 Commit，这里的 Rollback 是空操作

	// 变量名不能叫 stmt：Go 里它是预声明的字符串类型，会遮蔽 database/sql 的类型
	insertStmt, err := tx.PrepareContext(writeCtx, query)
	if err != nil {
		return err
	}
	defer func() { _ = insertStmt.Close() }()

	for _, row := range rows {
		if _, err := insertStmt.ExecContext(writeCtx,
			intOrNil(row.ExecutionID),
			intOrNil(row.Ts),
			strOrNil(row.Label),
			intOrNil(row.Elapsed),
			strOrNil(row.ResponseCode),
			boolOrNil(row.Success),
			strOrNil(row.Thread),
			intOrNil(row.Bytes),
			intOrNil(row.Latency),
			strOrNil(row.URL),
		); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// Close 实现 Sink。
func (s *MySQLSink) Close() error { return s.db.Close() }

// ---------- 小工具 ----------

func intOrNil(p *int64) any {
	if p == nil {
		return nil
	}
	return *p
}

func strOrNil(p *string) any {
	if p == nil {
		return nil
	}
	return *p
}

func boolOrNil(p *bool) any {
	if p == nil {
		return nil
	}
	if *p {
		return 1
	}
	return 0
}

// isConnErr 判断是否是连接类错误（值得重试一次）。
func isConnErr(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, sql.ErrConnDone) || errors.Is(err, context.DeadlineExceeded) {
		return true
	}
	msg := strings.ToLower(err.Error())
	for _, marker := range []string{"broken pipe", "connection reset", "gone away",
		"closed network", "invalid connection", "driver: bad connection"} {
		if strings.Contains(msg, marker) {
			return true
		}
	}
	return false
}

// quoteIdent 给表名加反引号（MySQL 标识符）。
//
// 表名来自配置（SINK_MYSQL 的第四段），不拼接进裸 SQL——加引号既防注入，
// 也允许含保留字的表名（历史上 `system` 这个保留字就坑过一次）。
func quoteIdent(name string) string {
	trimmed := strings.TrimSpace(name)
	if trimmed == "" {
		return "`perf_sample`"
	}
	replacer := strings.NewReplacer("`", "", ";", "", " ", "")
	cleaned := replacer.Replace(trimmed)
	if cleaned == "" {
		return "`perf_sample`"
	}
	if _, err := strconv.ParseInt(cleaned, 10, 64); err == nil {
		return "`perf_sample`" // 纯数字不像表名，回落默认
	}
	return "`" + cleaned + "`"
}
