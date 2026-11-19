-- hermitix-load 插件示例脚本：配合 plugins/echo.dll 使用
--
-- 跑法见 examples/plugin/README.md。
--
-- 关键点：**非 HTTP 驱动要用 api.send()，不是 api.http()**。
-- api.http() 只带得了 HttpRequest（method/url/headers/body），
-- 而 TCP 帧、WebSocket 消息这类自定义报文它表达不了——
-- 引擎会因此返回一个明确的"请改用 api.send"错误。
--
-- api.send(step, msg) 接受 Lua 表（转成 map）或字符串（原样透传），
-- 报文形态由驱动自己解释。

function init(api, ctx)
    -- init 段也可以走插件驱动。echo 不需要连接。
    api.send("插件握手", {hello = "world"})
end

function action(api, ctx, i)
    api:think(50)

    -- 一次真实交互。step 名进报表；第二个参数由驱动解释。
    local res = api.send("插件交互", {
        kind = "query",
        id = i,
    })

    -- 检查点：echo 会回一个合法 Result（status 200 / body "ok"）。
    api.check("驱动返回 200", res.status == 200,
        "实际 status=" .. tostring(res.status))

    -- api.log 的第一个参数是格式串。用 %s 最稳——
    -- 写 %d 却传字符串会得到 "%!d(string=...)" 并抛错。
    api.log("第 %s 轮：status=%s body=%s", tostring(i),
        tostring(res.status), tostring(res.body))
end

function end_(api, ctx)
    api.send("插件收尾", {bye = true})
end
