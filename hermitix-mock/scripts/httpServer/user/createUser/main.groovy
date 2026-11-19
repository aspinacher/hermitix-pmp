// 主逻辑：创建用户 —— 演示如何使用全局公共脚本（_common/shared/）
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext
// 全局公共工具类（放在 _common/shared/，自动加入类路径，可直接 import）
import common.CommonHelper
import common.DateUtils

void execute(HttpRequestContext request, HttpResponseContext response) {
    if (request.getAttribute("validationFailed")) {
        return
    }

    def body = request.getBody()
    def json = new groovy.json.JsonSlurper().parseText(body)

    // 使用全局公共工具做参数校验
    CommonHelper.requireNonBlank(json, "name", "email")

    String name = json.name
    String email = json.email

    // 模拟创建用户，使用全局公共工具生成 ID 与时间
    def newUser = [
        id: CommonHelper.genId("user"),
        name: name,
        email: email,
        status: "active",
        createdAt: DateUtils.now()
    ]

    request.setAttribute("newUser", newUser)

    // 返回创建结果（也可用 CommonHelper.toJson 序列化）
    response.json([
        code: 0,
        message: "ok",
        data: newUser
    ])
}