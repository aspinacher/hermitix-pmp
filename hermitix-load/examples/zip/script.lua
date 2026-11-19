-- 脚本 zip 包示例：打 mockserver 的 /health
-- 三段式语义与 examples/lua/order.lua 相同，这里保持最小。
-- ctx:param("baseUrl") 走本地 .dat 通道（包根下的 data/baseUrl.dat）。

function init(api, ctx)
    -- 无 init 逻辑：nil 即跳过（引擎按缺省处理）
end

function action(api, ctx, iteration)
    local base = ctx:param("baseUrl")
    if base == nil or base == "" then
        base = "http://127.0.0.1:18080"
    end
    local tx = api.transaction("健康检查")
    local res = api.http("健康检查", {
        method = "GET",
        url = base .. "/health",
    })
    api.transaction_end(tx)
    api.check("状态码200", res.status == 200)
end

function end_(api, ctx)
    -- 无收尾逻辑
end
