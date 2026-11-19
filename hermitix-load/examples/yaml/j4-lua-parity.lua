-- J4 可比性验收：与 examples/yaml/j4-lua-parity.yaml 做同样的三步请求
-- 事务名、步骤名故意与 YAML 版一致，这样报表里两行能直接对照。
--
-- 目标接口用 /fixed（mockserver 的确定性接口）而非 /order：
-- Python http.server 的 keep-alive 与 Go 客户端组合下会偶发 501
-- （见 internal/agent/e2e_test.go 的注释），那是夹具问题而非方言差异，
-- 混进来会让本验收的结论失去意义。
local BASE = "http://127.0.0.1:18080"

function init(api, ctx)
    api.http("探活", {method = "GET", url = BASE .. "/fixed"})
end

function action(api, ctx, iter)
    local tx = api.transaction("查询订单")

    local login = api.http("登录", {method = "POST", url = BASE .. "/login",
        headers = {["Content-Type"] = "application/json"},
        body = string.format('{"user":"u-%d"}', ctx:id())})
    api.correlation("token", [["token": "=>"]], login.body)

    api.http("查询", {method = "GET",
        url = BASE .. "/fixed?id=O1",
        headers = {["X-Token"] = tostring(ctx:get("token"))}})

    api.transaction_end(tx)
    api.think(20)
end

function end_(api, ctx)
    api.http("收尾", {method = "GET", url = BASE .. "/fixed"})
end
