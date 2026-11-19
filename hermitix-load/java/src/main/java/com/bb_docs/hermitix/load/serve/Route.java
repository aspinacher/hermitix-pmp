package com.bb_docs.hermitix.load.serve;

/**
 * 服务端路由的异常与契约。
 *
 * <p>API 面对齐 Go 版 guiserve 的核心子集（桌面三页所需的）：
 * <pre>
 *   GET  /api/scenarios          场景列表（含新建文件的 scenarios/ 目录）
 *   GET  /api/scenario/raw       场景原文（编辑器要原文，不要重新序列化）
 *   GET  /api/script/get         脚本内容
 *   POST /api/script/check       脚本校验（保存前）
 *   POST /api/script/save        脚本保存
 *   POST /api/script/create      新建脚本
 *   POST /api/scenario/create    新建场景（连带同名脚本）
 *   POST /api/scenario/save      场景保存（scenario.Load 校验后原子 rename）
 *   POST /api/scenario/delete    删除场景
 *   POST /api/run/start          起一轮压测
 *   GET  /api/run/list           运行列表
 *   GET  /api/run/snapshot       当前快照（指标）
 *   POST /api/run/control        运行中控制（改时长/改 TPS）
 *   POST /api/run/stop           停止
 *   GET  /api/run/sla            SLA 判定结果
 *   GET  /api/run/sla            SLA 判定结果
 *   GET  /api/plugins            插件清单（dll/jar 双轨 + 被跳过记账）
 *
 * <p>错误约定：处理函数抛 {@link NotFound}/{@link BadRequest} 时
 * 对应 404/400；其它异常按 500。响应体统一 JSON，
 * 错误形态是 {"error":"..."}——桌面端按这个键判失败。
 */
public final class Route {

    private Route() {
    }

    /** 404。 */
    public static final class NotFound extends RuntimeException {
        public NotFound(String msg) {
            super(msg);
        }
    }

    /** 400：请求本身的问题（缺参数/格式错），不是服务端内部错误。 */
    public static final class BadRequest extends RuntimeException {
        public BadRequest(String msg) {
            super(msg);
        }
    }
}