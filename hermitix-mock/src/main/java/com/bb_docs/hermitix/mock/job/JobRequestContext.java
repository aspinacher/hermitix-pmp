package com.bb_docs.hermitix.mock.server.job;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 定时任务请求上下文：调度触发时构造，供 Groovy 脚本使用。
 *
 * <p>脚本常用 API：getHeader("job") 任务名、getHeader("fireTime") 本次触发时间、
 * getAttribute("fireCount") 触发序号；payload 为空（无外部输入）。
 * 任务的对外动作（HTTP 调用 / MQ 发送 / 写文件）由脚本自身实现。
 */
public class JobRequestContext extends AbstractRequestContext {

    private final Map<String, List<String>> headers;

    public JobRequestContext(String jobName, String scheduleDesc, int fireCount, long fireTime) {
        // 无外部输入：载荷为空；客户端标识为调度器；时间戳即本次触发时间
        super(new byte[0], "scheduler", fireTime);
        Map<String, List<String>> h = new LinkedHashMap<>();
        h.put("job", List.of(jobName));
        h.put("schedule", List.of(scheduleDesc));
        h.put("fireTime", List.of(String.valueOf(fireTime)));
        this.headers = Collections.unmodifiableMap(h);
        setAttribute("fireCount", fireCount);
    }

    @Override
    public Map<String, List<String>> getHeaders() {
        return headers;
    }

    @Override
    public String getProtocol() {
        return "job";
    }
}
