-- hermitix-load Lua 脚本示例：TDM 集中取数版
--
-- 与 order.lua 做同一件事，差别**只在取数那一行**：
--
--   order.lua              ctx:param("orderId")          → 本地 .dat 通道
--   order-tdm.lua（本文件） ctx:param("tdm.orderId")     → 测试数据管理引擎
--
-- 为什么要拆成两个文件而不是一个文件读两个名字：
-- 取数的通道由**名字的前缀**决定（见 internal/params 的 CutPrefix），
-- 带 tdm. 才走 TDM。所以"同一个脚本换场景切数据源"做不到——
-- 脚本读的那个字符串本身就是通道选择。共用一份的话，
-- 必有一个场景静默走错通道（这正是原来的坑，见下）。
--
-- 历史坑：本目录原先是 order.lua + scenario-tdm.yaml 组合，
-- 而后者声明的数据集叫 tdm.orderDataSet，脚本读的是 orderId——
-- 名字对不上，于是它每次都从本地 .dat 取数，
-- **而报表与日志一切正常**。看着像 TDM 接入成功，实则一天都没连过。
-- 拆开后两个名字都是同一个基名 orderId，一处前缀之差即是两条通道。
--
-- 跑法：
--   python tools/mockserver.py
--   hermitix-load run examples/lua/scenario-tdm.yaml
--
-- 注意：TDM 引擎（tdm.internal:9090）不在本机，所以要看到真实取数
-- 得自己起一个符合 pkg/tdm 协议的测试替身；否则 Init 会因取不到数而失败
-- ——那正是 onUnavailable: strict 的语义（TDM 挂了就让压测失败）。

local BASE = "http://127.0.0.1:18080"

function init(api, ctx)
    local res = api.http("探活", { method = "GET", url = BASE .. "/health" })
    if res.status ~= 200 then
        error("服务不可用，状态码 " .. tostring(res.status))
    end
end

function action(api, ctx, i)
    api:think(50)

    -- 带 tdm. 前缀 → 走 TDM 通道。取值策略由 TDM 侧管理，
    -- hermitix-load 不管 sequential/random/unique。
    --
    -- 第二返回值是错误信息，必须查：ctx:param 取不到数时返回 nil 而不是
    -- 抛错，不查就会把一个 nil 拼进 URL 发出去（"…?id=nil"），
    -- 而服务端会当正常请求收下——压测数据全脏还看不出问题。
    local orderId, perr = ctx:param("tdm.orderId")
    if orderId == nil or orderId == "" then
        error("TDM 取数失败: " .. tostring(perr))
    end

    local tx = api.transaction("查询订单")
    local res = api.http("查询订单", {
        method = "GET",
        url = BASE .. "/order?id=" .. tostring(orderId),
    })
    api.transaction_end(tx)

    api.check("状态码200", res.status == 200, "实得 " .. tostring(res.status))
end

function end_(api, ctx)
    api.http("收尾探活", { method = "GET", url = BASE .. "/health" })
end
