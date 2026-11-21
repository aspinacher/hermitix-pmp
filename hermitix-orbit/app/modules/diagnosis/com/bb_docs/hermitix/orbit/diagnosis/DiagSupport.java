package com.bb_docs.hermitix.orbit.diagnosis;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Arrays;
import java.util.List;

/** 问题分析的公共小工具：字符串归一化 + **内置规则库**的首次种入。 */
final class DiagSupport {

    private DiagSupport() {
    }

    /** 取字符串（空串按缺失处理，返回 null）。 */
    static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }

    /** 分析案是否存在且属于当前项目 × 工作类型（线索 / 分析等按案操作前先校验）。 */
    static boolean caseExists(ScriptContext ctx, long caseId) {
        return ctx.db.one(ctx.sql("diagnosis.support.caseExists"),
                Arrays.asList(caseId, ctx.requireProjectId(), ctx.requireWorkType())) != null;
    }

    /**
     * 规则表为空时种入**内置规则库**（平台级）：覆盖 AWR / 火焰图 / 常见性能问题的排查方向。
     * 幂等——只在一条规则都没有时执行；管理员改过 / 删过之后不会再被覆盖。
     */
    static void ensureRules(ScriptContext ctx) {
        Object count = ctx.db.one(ctx.sql("diagnosis.support.ruleCount")).get("n");
        if (count instanceof Number && ((Number) count).intValue() > 0) {
            return;
        }
        int order = 0;
        for (String[] rule : BUILT_IN) {
            ctx.db.insert(ctx.sql("diagnosis.support.ruleInsert"),
                    Arrays.asList(rule[0], rule[1], rule[2], rule[3], order++));
        }
    }

    /** 内置规则：`{scope, name, keywords, advice}`。关键词逗号分隔，任一命中即触发。 */
    private static final List<String[]> BUILT_IN = List.of(
        new String[]{"DB", "数据库 CPU / DB Time 高",
            "db time,DB CPU,cpu time,数据库cpu",
            "看 **AWR「Top SQL by CPU」** 找出最耗 CPU 的语句；\n"
            + "- 检查执行计划（`EXPLAIN`）是否走了索引、是否有隐式转换 / 函数使索引失效；\n"
            + "- 关注**硬解析**（绑定变量缺失）；\n"
            + "- 若 CPU 高但负载不高，排查并行度 / 排序 / 哈希过大。"},
        new String[]{"DB", "全表扫描 / 慢 SQL",
            "table access full,full table scan,全表扫描,慢sql,full scan",
            "定位慢 SQL 并**补索引 / 改写**：\n"
            + "- AWR「SQL ordered by Elapsed Time」+ `EXPLAIN` 确认是否全表扫描；\n"
            + "- 为过滤 / 连接列建合适索引，注意**最左前缀**与选择性；\n"
            + "- 大结果集分页改用游标 / 延迟关联。"},
        new String[]{"DB", "硬解析 / 解析过多",
            "hard parse,硬解析,parse count,解析次数",
            "减少解析开销：\n"
            + "- 应用侧**使用绑定变量**（避免字面量拼接）；\n"
            + "- 检查 `shared_pool` 是否过小导致游标被换出；\n"
            + "- 关注 AWR「Instance Activity」的 parse 次数变化。"},
        new String[]{"DB", "锁 / 等待事件（enq / library cache / buffer busy）",
            "enq:,library cache lock,buffer busy waits,row lock,tx lock,锁等待,阻塞会话",
            "查阻塞链：\n"
            + "- 查 `v$lock` / `v$session` 找**阻塞源会话**与持锁对象；\n"
            + "- 长事务 / 忘记提交是常见根因，缩短事务、按主键顺序更新降低死锁概率；\n"
            + "- `library cache lock` 多为 DDL 与并发执行冲突。"},
        new String[]{"DB", "日志同步 / redo 写盘",
            "log file sync,log file parallel write,日志同步",
            "提交相关的 I/O 等待：\n"
            + "- 看 redo / 日志盘 I/O（`iostat`），移到低延迟存储；\n"
            + "- **减少提交次数**（批量提交 / 合并事务）；\n"
            + "- 确认 `commit_write` 配置。"},
        new String[]{"DB", "物理读 / DB IO 瓶颈",
            "db file sequential read,db file scattered read,物理读,disk read",
            "I/O 瓶颈排查：\n"
            + "- 提高**缓冲命中率**（增大 buffer cache / 优化 SQL 减少扫描）；\n"
            + "- 看存储 IOPS / 队列深度是否打满；\n"
            + "- 全表扫描引起的 scattered read 优先补索引。"},
        new String[]{"JVM", "Full GC / 频繁 GC",
            "full gc,gc pause,stop the world,stw,gc次数,gc时间",
            "从 GC 切入：\n"
            + "- 看 GC 日志的**停顿时间与频率**，确认是堆过小还是对象分配过快；\n"
            + "- 内存泄漏 → 取 **heap dump** 分析大对象引用链；\n"
            + "- 调整堆 / 分代大小、选择合适的 GC 器（G1 / ZGC）。"},
        new String[]{"JVM", "火焰图热点 / CPU 饱和",
            "火焰图,flame graph,flame,热点方法,self time,自耗时",
            "按火焰图定位热点：\n"
            + "- **自底向上**看占比最高的栈帧（`self time`），那是真正吃 CPU 的方法；\n"
            + "- 宽而平的栈帧 = 大量短调用（循环 / 序列化）；窄而深的 = 长调用链；\n"
            + "- 结合 `perf` / async-profiler 的 CPU 与锁火焰图对比。"},
        new String[]{"JVM", "线程阻塞 / 死锁",
            "blocked,deadlock,死锁,线程阻塞,jstack,timed_waiting",
            "取证线程状态：\n"
            + "- `jstack` / `jcmd Thread.print` 连续取 2–3 次，找长期 BLOCKED / 栈顶不变的线程；\n"
            + "- 定位**持锁方**与竞争资源；\n"
            + "- 缩小临界区、避免嵌套锁、统一加锁顺序。"},
        new String[]{"APP", "响应时间升高",
            "响应时间,rt 升高,latency,延迟,p95,p99",
            "分段定位：\n"
            + "- 看 **P95 / P99** 而非均值，判断是否长尾；\n"
            + "- 逐层打点（网关 / 应用 / RPC / DB），找**耗时突增的那一段**；\n"
            + "- 结合下游依赖的超时与重试是否放大延迟。"},
        new String[]{"APP", "错误率 / 失败率升高",
            "错误率,error rate,失败率,5xx,超时,error",
            "看错误明细：\n"
            + "- 按**错误类型 / 状态码**聚合，定位是自身 bug 还是下游依赖；\n"
            + "- 检查近期发布 / 配置变更；\n"
            + "- 超时类错误看超时阈值与下游 RT。"},
        new String[]{"APP", "连接池耗尽",
            "连接池,connection pool,hikaricp,pool exhausted,获取连接超时",
            "连接池排查：\n"
            + "- 确认**连接泄漏**（未归还 / 未关闭）；\n"
            + "- 池大小 vs 并发量；慢 SQL 会长期占用连接，先治慢查询；\n"
            + "- 看等待获取连接的线程数是否持续 > 0。"},
        new String[]{"APP", "TPS / 吞吐下降",
            "tps,吞吐,throughput,qps 下降",
            "定位瓶颈：\n"
            + "- 看并发是否上升但 TPS 不变 → 某资源已饱和（CPU / IO / DB / 锁）；\n"
            + "- 逐层看耗时分布，找**最先到顶**的资源；\n"
            + "- 对照压测报告的趋势图看拐点。"},
        new String[]{"JVM", "内存溢出 / OOM",
            "outofmemory,oom,内存溢出,堆溢出,java heap space",
            "取内存现场：\n"
            + "- `-XX:+HeapDumpOnOutOfMemoryError` 拿 **heap dump**，用 MAT 看**支配树 / Leak Suspects**；\n"
            + "- 常见为大集合 / 缓存无上限 / ThreadLocal 未清理；\n"
            + "- 确认是**泄漏**（老年代持续涨）还是**容量不足**。"}
    );
}
