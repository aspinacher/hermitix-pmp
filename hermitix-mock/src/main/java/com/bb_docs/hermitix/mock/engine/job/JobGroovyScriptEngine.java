package com.bb_docs.hermitix.mock.server.engine.job;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.Group;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Map;

/**
 * Job 专用 Groovy 脚本引擎。
 * transaction.yaml 的 schedule 节定义调度（三选一）：
 * <ul>
 *   <li>{@code cron}: "0 0/5 * * * ?" —— 6 字段（秒 分 时 日 月 周），支持星号 问号 区间 步进 列表</li>
 *   <li>{@code fixedRate}: 30 —— 固定频率秒（上次开始到下次开始）</li>
 *   <li>{@code fixedDelay}: 60 —— 固定间隔秒（上次结束到下次开始）</li>
 * </ul>
 * 可选 {@code enabled: false} 注册但暂停调度。
 */
public class JobGroovyScriptEngine extends AbstractGroovyScriptEngine {

    private static final Logger log = LoggerFactory.getLogger(JobGroovyScriptEngine.class);

    public JobGroovyScriptEngine(String scriptRootDir) {
        super(scriptRootDir);
    }

    @Override
    protected java.util.Set<String> allowedConfigKeys() {
        return plus(java.util.Set.of("schedule", "enabled"));   // JOB 独有键 + 通用键（M10）
    }

    @Override
    protected Transaction createTransaction(Group group, String txName, Path transactionDir,
                                            String mainFile, String entry, Integer cmdId,
                                            String routeKey, Integer port, Map<String, Object> config) {
        Object scheduleNode = config.get("schedule");
        if (!(scheduleNode instanceof Map)) {
            log.warn("无效 Job 交易配置（缺少 schedule 节）: {}/{}", group.name, txName);
            return null;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> schedule = (Map<String, Object>) scheduleNode;
        return new JobTransaction(group, txName, transactionDir, mainFile, entry,
            parseSchedule(schedule));
    }

    /** 调度定义。 */
    public record Schedule(String cron, Long fixedRateSeconds, Long fixedDelaySeconds, boolean enabled) {
        /** 展示描述。 */
        public String describe() {
            if (cron != null) {
                return "cron[" + cron + "]";
            }
            if (fixedRateSeconds != null) {
                return "fixedRate " + fixedRateSeconds + "s";
            }
            return fixedDelaySeconds != null ? "fixedDelay " + fixedDelaySeconds + "s" : "none";
        }

        public boolean valid() {
            return cron != null || fixedRateSeconds != null || fixedDelaySeconds != null;
        }
    }

    private static Schedule parseSchedule(Map<String, Object> schedule) {
        String cron = schedule.get("cron") != null ? String.valueOf(schedule.get("cron")).trim() : null;
        Long fixedRate = schedule.get("fixedRate") != null && !String.valueOf(schedule.get("fixedRate")).isBlank()
            ? Long.parseLong(String.valueOf(schedule.get("fixedRate"))) : null;
        Long fixedDelay = schedule.get("fixedDelay") != null && !String.valueOf(schedule.get("fixedDelay")).isBlank()
            ? Long.parseLong(String.valueOf(schedule.get("fixedDelay"))) : null;
        boolean enabled = !Boolean.FALSE.equals(schedule.get("enabled"));
        return new Schedule(cron, fixedRate, fixedDelay, enabled);
    }

    @Override
    protected boolean isRouteConflict(Transaction existing, Transaction newTx) {
        // 定时任务以交易名为唯一键（同名覆盖），无路由冲突概念
        return false;
    }

    @Override
    protected String describeRoute(Transaction tx) {
        return ((JobTransaction) tx).schedule.describe();
    }

    /** Job 专用交易：schedule 调度定义。 */
    public static class JobTransaction extends Transaction {
        final Schedule schedule;

        JobTransaction(Group group, String name, Path transactionDir, String mainFile,
                       String entryMethod, Schedule schedule) {
            super(group, name, transactionDir, mainFile, entryMethod, null, null, null, null, null);
            this.schedule = schedule;
        }

        public Schedule getSchedule() {
            return schedule;
        }
    }
}