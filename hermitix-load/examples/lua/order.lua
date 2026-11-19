-- hermitix-load Lua 脚本示例：订单查询压测
--
-- 三段式语义（与 LoadRunner 对齐，见 docs/02-脚本模型.md）：
--   init   每个虚拟用户启动前执行一次；失败则该用户判 init_failed，不进迭代
--   action 按迭代模式循环执行，是压测主体
--   end    每个虚拟用户结束后执行一次，无论 Action 成败
--
-- 说明：ctx:param("orderId") 走本地 .dat 通道；
-- 标识以 tdm. 开头则走测试数据管理引擎通道（docs/02 §6。

local BASE = "http://127.0.0.1:18080"

-- 每个虚拟用户启动前执行一次：探活 + 登录拿会话
function init(api, ctx)
    local res = api.http("探活", {
        method = "GET",
        url = BASE .. "/health",
    })
    if res.status ~= 200 then
        error("服务不可用，状态码 " .. tostring(res.status))
    end

    local login = api.http("登录", {
        method = "POST",
        url = BASE .. "/login",
        headers = {["Content-Type"] = "application/json"},
        body = '{"user":"' .. tostring(ctx:id()) .. '"}',
    })
    if login.status ~= 200 then
        error("登录失败，状态码 " .. tostring(login.status))
    end
end

-- 每轮迭代执行
function action(api, ctx)
    -- 思考时间：模拟用户操作间隙。在组装池上执行，不占用发送池。
    -- 注意用点号调用：冒号 api:think(50) 会把 api 自身塞成第一个参数，
    -- 50 被丢弃、toint()=0，思考时间静默失效（本示例实测踩过）。
    api.think(50)

    local orderId = ctx:param("orderId")

    -- 事务：只计网络段耗时（引擎自身组装开销单独上报为 composeMs，
    -- 不混入 RT——压测引擎要的首要数据是 SUT 响应时间）
    local tx = api.transaction("查询订单")
    local res = api.http("查询订单", {
        method = "GET",
        url = BASE .. "/order?id=" .. tostring(orderId),
    })
    api.transaction_end(tx)

    -- 检查点：独立于事务失败，单独统计通过率
    api.check("状态码为200", res.status == 200, "实际=" .. tostring(res.status))
    api.check("响应含orderId", string.find(res.body, "orderId") ~= nil)

    -- 关联：从响应里提取动态值写入上下文，供后续迭代使用。
    --
    -- 规则三种写法：
    --   left=>right   边界提取，=> 是分隔符
    --   re:正则        提取第一个捕获组
    --   不含分隔符     把整个响应体当值（省事的脚本用）
    --
    -- 分隔符必须是 => 而不是逗号：边界本身常含逗号（JSON 的 "sid":"
    -- 后面就跟逗号），用逗号分隔等于阉割表达力。
    --
    -- 边界里既有单引号又有双引号，所以用 .. 拼而不是写成一个字面量
    --（Lua 的引号不能嵌套，'=>' 也不是 Lua 运算符）。
    --
    -- 边界必须与响应逐字一致：mockserver 返回带空格的 JSON
    -- （{"orderId": "O..."}），冒号后少写空格就会报"关联未命中左边界"
    -- （与 examples/yaml/login-query.yaml 对 token 边界的提醒同一条纪律）。
    local left  = [["orderId": "]]
    local right = [["]]
    api.correlation("lastOrderId", left .. "=>" .. right, res.body)
end

-- 每个虚拟用户结束后执行一次
function end_(api, ctx)
    api.http("登出", {
        method = "GET",
        url = BASE .. "/logout",
    })
end
