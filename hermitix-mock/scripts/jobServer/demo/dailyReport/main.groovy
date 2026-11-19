// 定时任务示例：模拟日终批量触发
import com.bb_docs.hermitix.mock.server.job.JobRequestContext
import com.bb_docs.hermitix.mock.server.job.JobResponseContext

void execute(JobRequestContext request, JobResponseContext response) {
    response.setPayloadText('{"type":"daily-report","job":"dailyReport","firedAt":"' + new Date() + '"}')
}
