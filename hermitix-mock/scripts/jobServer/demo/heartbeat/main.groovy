// 定时任务示例：模拟心跳推送
// request.getHeader("job") 任务名；request.getAttribute("fireCount") 触发序号
import com.bb_docs.hermitix.mock.server.job.JobRequestContext
import com.bb_docs.hermitix.mock.server.job.JobResponseContext

void execute(JobRequestContext request, JobResponseContext response) {
    int count = request.getAttribute("fireCount")
    response.setPayloadText('{"type":"heartbeat","seq":' + count + ',"ts":' + System.currentTimeMillis() + '}')
}
