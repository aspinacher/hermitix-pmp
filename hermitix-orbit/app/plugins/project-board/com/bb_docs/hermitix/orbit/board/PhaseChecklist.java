package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **过程清单**（PMP 过程的引导层载体，T-8 P1）——列表（幂等种子）+ 手工勾选。
 *
 * <p><b>这是「降低人员能力要求」的核心**：新人点进项目就看到一份按阶段分组的清单，
 * 每项写着「这个阶段大概要做什么」，且完成态**自动判定**——不需要人记住流程，
 * 也不需要人手动点「我做了」（手动点只用于「评审会开过了」这类无数据痕迹的过程）。</p>
 *
 * <p>自动判定怎么做的：每项可声明 {@code stats_sql}（本插件 SQL 目录里的一个 count key），
 * 列表时逐项执行，{@code count > 0} 即算已完成。判定失败（SQL key 失效等）按「未完成」
 * 处理并带出 {@code statError}——不让清单因为一项坏掉整体打不开。</p>
 *
 * <p>**为什么只覆盖 project-board 自己的域**：插件间不共享表（铁律）。跨插件域
 * （用例 / 缺陷 / 文档）要有统一定位能力后才能进清单，故默认种子只列本插件的域。</p>
 */
public class PhaseChecklist implements ApiHandler {

    /**
     * 默认清单：{phase, title, hint, statsKey(空=手工勾)}。
     *
     * 只列**平台真承载得动**的过程，不虚设——列一堆做不到的项只会让人不再看清单。
     */
    private static final List<Object[]> DEFAULTS = List.of(
            new Object[]{"启动", "把项目信息补全", "项目名称、描述、可见性——后续所有数据都按项目隔离", "project-board.checklist.stat.lane"},
            new Object[]{"启动", "开一次启动会", "确认目标、范围、干系人；开完手工勾掉", null},
            new Object[]{"启动", "识别干系人", "谁关心这个项目、各自期望什么", null},

            new Object[]{"规划", "建迭代 / 里程碑", "把工作切进时间盒，里程碑卡住关键节点", "project-board.checklist.stat.milestone"},
            new Object[]{"规划", "搭好看板阶段", "阶段即工作流；默认四段可按需改名", "project-board.checklist.stat.lane"},
            new Object[]{"规划", "安排日程", "把评审、联调、上线窗口落进日历", "project-board.checklist.stat.schedule"},
            new Object[]{"规划", "贴一版便签", "把零散线索先铺开，再归纳成阶段与卡片", "project-board.checklist.stat.note"},

            new Object[]{"执行", "建第一批卡片", "把规划落成可执行的工作项", "project-board.checklist.stat.todo"},
            new Object[]{"执行", "让卡片流动起来", "拖拽即状态流转；版本号防并发覆盖", "project-board.checklist.stat.todo"},
            new Object[]{"执行", "记工时", "完成后补一条工时，趋势才有依据", "project-board.checklist.stat.todo"},

            new Object[]{"收尾", "复盘并沉淀", "踩坑与经验落到知识库，下个少走弯路", "project-board.checklist.stat.todo"},
            new Object[]{"收尾", "验收并归档", "核对交付物、归档卡片、关闭项目", null}
    );

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("PUT".equals(method)) {
            return flip(ctx, projectId);
        }
        return list(ctx, projectId);
    }

    private Object list(ScriptContext ctx, long projectId) {
        if (count(ctx, projectId) == 0) {
            seed(ctx, projectId);
        }
        String workType = ctx.requireWorkType();
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.checklist.listByProject"), Arrays.asList(projectId));
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            out.add(decorate(ctx, projectId, workType, row));
        }
        return ctx.ok(out);
    }

    /**
     * 给一条清单项补上「是否已完成」。
     *
     * <p>自动判定优先：声明了 {@code stats_sql} 的以统计结果为准（手工勾选不作为结论，
     * 否则会出现「勾过但数据被清空」的假完成）。没声明的才看 {@code done_manual}。</p>
     *
     * <p>统计口径带 {@code work_type}：清单服务的对象是**工作空间**（项目 × 类型），
     * 换个工作类型就换个工作空间，那边建了 lane 不算这边「已做」。</p>
     */
    private Map<String, Object> decorate(ScriptContext ctx, long projectId, String workType,
                                         Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>(row);
        String statsKey = row.get("statsKey") == null ? null : row.get("statsKey").toString();
        boolean done;
        if (statsKey != null && !statsKey.isEmpty()) {
            Map<String, Object> stat = statOf(ctx, statsKey, projectId, workType);
            if (stat == null) {
                // key 失效：不阻断整份清单，标成未完成并说明原因
                out.put("statError", "统计口径缺失：" + statsKey);
                done = false;
            } else {
                done = ((Number) stat.get("c")).intValue() > 0;
            }
        } else {
            done = Integer.valueOf(1).equals(row.get("doneManual"))
                    || Boolean.TRUE.equals(row.get("doneManual"));
        }
        out.put("done", done);
        return out;
    }

    /**
     * 跑一条统计口径。
     *
     * <p>两道闸门：key 必须属于本段登记的 {@code project-board.checklist.stat.*}（清单是数据，
     * 不设防就等于任何已登记的 SQL key 都能被当统计跑）；未登记的 key 按「口径缺失」返回
     * null——不让一条坏项把整份清单打不开。</p>
     */
    private Map<String, Object> statOf(ScriptContext ctx, String key, long projectId, String workType) {
        if (!key.startsWith("project-board.checklist.stat.")) {
            return null;
        }
        try {
            return ctx.db.one(ctx.sql(key), Arrays.asList(projectId, workType));
        } catch (RuntimeException notRegistered) {
            return null;
        }
    }

    private Object flip(ScriptContext ctx, long projectId) {
        Map<String, Object> body = ctx.request.body();
        long id = ctx.pathId();
        boolean done = Boolean.TRUE.equals(body.get("done"));
        // 已声明自动统计的项不允许手点——否则「勾过但没数据」会误导人
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.checklist.listByProject"), Arrays.asList(projectId));
        for (Map<String, Object> candidate : rows) {
            if (((Number) candidate.get("id")).longValue() == id) {
                if (candidate.get("statsKey") != null
                        && !candidate.get("statsKey").toString().isEmpty()) {
                    return ctx.error(1001, "该项由数据自动判定，无需手工勾选");
                }
                break;
            }
        }
        ctx.db.execute(ctx.sql("project-board.checklist.flipManual"),
                Arrays.asList(done ? 1 : 0, ctx.now(), id, projectId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("done", done);
        return ctx.ok(result);
    }

    private void seed(ScriptContext ctx, long projectId) {
        int order = 0;
        String now = ctx.now();
        for (Object[] item : DEFAULTS) {
            ctx.db.execute(ctx.sql("project-board.checklist.seedDefaults"), Arrays.asList(
                    projectId, item[0], item[1], item[2], order++, item[3], 0, now, now));
        }
    }

    private int count(ScriptContext ctx, long projectId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("project-board.checklist.countByProject"),
                Arrays.asList(projectId));
        return row == null ? 0 : ((Number) row.get("c")).intValue();
    }
}
