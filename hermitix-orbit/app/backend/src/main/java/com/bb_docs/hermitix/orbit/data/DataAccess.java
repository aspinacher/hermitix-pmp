package com.bb_docs.hermitix.orbit.data;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据访问的「顺手版」：在 {@link Database} 的**参数化 SQL** 之上，给出分页与增删改查的常用动作。
 *
 * <p>为什么要有它：插件的每个接口是一个脚本，若每个列表脚本都要手写
 * 「count 一段 + select 一段 + limit/offset」三件事，脚本就没法保持精简，
 * 「一个接口一个脚本」也会退化成样板复制。</p>
 *
 * <p><b>事务怎么工作</b>：`tx { ... }` 把连接**绑到当前线程**，闭包内再调 `ctx.db.*` 会复用同一条连接。
 * 这不是锦上添花——默认的 SQLite 连接池大小就是 1，若闭包内的调用各自去池里另取连接，
 * 就会自己把自己锁死（实测：请求 30 秒后超时）。因此脚本里写
 * `ctx.db.tx { ctx.db.insert(...); ctx.db.execute(...) }` 是**正确**用法，不必关心连接。</p>
 *
 * <p><b>持久化方式</b>：当前走参数化 SQL（`?` 占位，天然防注入）。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class DataAccess {

    /** 事务体：无参、返回结果。Groovy 侧 `ctx.db.tx { ... }` 的闭包会自动协变为它。 */
    @FunctionalInterface
    public interface TxBody<T> {
        T run() throws Exception;
    }

    private final Database database;

    /** 当前线程正在使用的事务连接；为 null 表示「不在事务里」。 */
    private final ThreadLocal<Connection> transactionConnection = new ThreadLocal<>();

    public DataAccess(Database database) {
        this.database = database;
    }

    /** 池宿主（ctx 静态工具类收敛到 mapper 时按需取 store 工厂；工厂单例缓存，取用无成本）。 */
    public Database database() {
        return database;
    }



    /** 查询多行。 */
    public List<Map<String, Object>> list(String sql) {
        return list(sql, List.of());
    }

    /** 查询多行。 */
    public List<Map<String, Object>> list(String sql, List<Object> params) {
        return onConnection(conn -> database.query(conn, sql, params));
    }

    /** 查询单行；无结果返回 null。 */
    public Map<String, Object> one(String sql) {
        return one(sql, List.of());
    }

    /** 查询单行；无结果返回 null。 */
    public Map<String, Object> one(String sql, List<Object> params) {
        return onConnection(conn -> database.queryOne(conn, sql, params));
    }

    /** 计数。 */
    public long count(String sql) {
        return count(sql, List.of());
    }

    /** 计数。 */
    public long count(String sql, List<Object> params) {
        return onConnection(conn -> database.count(conn, sql, params));
    }

    /** 插入并返回自增主键。 */
    public long insert(String sql) {
        return insert(sql, List.of());
    }

    /** 插入并返回自增主键。 */
    public long insert(String sql, List<Object> params) {
        return onConnection(conn -> database.insert(conn, sql, params));
    }

    /** 更新 / 删除（返回受影响行数）。 */
    public int execute(String sql) {
        return execute(sql, List.of());
    }

    /** 更新 / 删除（返回受影响行数）。 */
    public int execute(String sql, List<Object> params) {
        return onConnection(conn -> database.execute(conn, sql, params));
    }

    /**
     * 显式事务：闭包内抛错则整体回滚。
     *
     * <p>闭包**不需要**接收连接——期间本对象的其它方法自动复用同一条连接。
     * 已经处在事务中时（嵌套调用）直接并入外层，不会重复开启、也不会提前提交。</p>
     */
    public <T> T tx(TxBody<T> body) {
        if (transactionConnection.get() != null) {
            return unchecked(body);
        }
        return database.transaction(conn -> {
            transactionConnection.set(conn);
            try {
                return unchecked(body);
            } finally {
                transactionConnection.remove();
            }
        });
    }

    /**
     * 分页：一次给出 `{list, total, pageSize}`——脚本不必自己写两段 SQL。
     *
     * <p>`selectSql` 自己带 `where` / `order by`；这里只追加 `limit ? offset ?`（SQLite 与 MySQL 都认）。</p>
     */
    public Map<String, Object> page(String selectSql, String countSql, List<Object> params,
                                    int pageNum, int pageSize) {
        return onConnection(conn -> {
            List<Object> safeParams = params == null ? List.of() : params;
            long total = database.count(conn, countSql, safeParams);
            int offset = Math.max(0, (Math.max(1, pageNum) - 1) * pageSize);
            List<Object> pageParams = new ArrayList<>(safeParams);
            pageParams.add(pageSize);
            pageParams.add(offset);
            List<Map<String, Object>> rows =
                    database.query(conn, selectSql + " limit ? offset ?", pageParams);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("list", rows);
            result.put("total", total);
            result.put("pageSize", pageSize);
            return result;
        });
    }

    /** 有事务连接就用它，否则从池里借一条。 */
    private <T> T onConnection(Database.ConnectionCallback<T> body) {
        Connection bound = transactionConnection.get();
        if (bound == null) {
            return database.withConnection(body);
        }
        try {
            return body.apply(bound);
        } catch (RuntimeException | Error ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    /** 执行事务体并把受检异常包成运行时异常。 */
    private static <T> T unchecked(TxBody<T> body) {
        try {
            return body.run();
        } catch (RuntimeException | Error ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }
}
