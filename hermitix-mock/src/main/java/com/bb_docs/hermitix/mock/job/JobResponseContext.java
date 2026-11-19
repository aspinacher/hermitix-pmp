package com.bb_docs.hermitix.mock.server.job;

import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;

/**
 * 定时任务响应上下文：脚本写入执行结果，调度器记录日志
 * （任务无外部应答方；结果供观测）。
 */
public class JobResponseContext extends AbstractResponseContext {

    public JobResponseContext setStatusCode(int statusCode) {
        setStatusCodeValue(statusCode);
        return this;
    }
}
