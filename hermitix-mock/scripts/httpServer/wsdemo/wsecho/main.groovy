// WebSocket 交易示例：每条文本消息执行一次，回显并带会话计数
void execute(request, response) {
    def msg = request.getPayloadText()
    def n = request.session.get("count") ?: "0"
    request.session.put("count", String.valueOf(Integer.parseInt(n) + 1))
    response.setPayloadText("echo:" + msg + ":" + n)
}
