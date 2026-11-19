package com.bb_docs.hermitix.load.scriptrt;

import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.Transaction;

import java.util.Map;

/**
 * 一个虚拟用户的上下文。
 *
 * <p><b>每个虚拟用户一份实例</b>——参数游标、关联缓存都不能跨用户共享：
 * 共享的话同一份参数化数据会被多个用户取到同一条
 * （Go 侧 internal/agent/tdm_e2e_test.go 有专门用例守着）。
 */
public final class UserContext implements Context {

    private final Runtime runtime;
    private final int userId;
    private int iteration;

    public UserContext(Runtime runtime, int userId, int iteration) {
        this.runtime = runtime;
        this.userId = userId;
        this.iteration = iteration;
    }

    @Override
    public int id() {
        return userId;
    }

    @Override
    public int iteration() {
        return iteration;
    }

    /** 切换到下一轮迭代。 */
    public void setIteration(int it) {
        this.iteration = it;
    }

    @Override
    public String param(String name) {
        return runtime.param(name);
    }

    @Override
    public void prefetch(String name, int count) {
        runtime.prefetch(name, count);
    }

    @Override
    public void set(String key, Object value) {
        runtime.set(key, value);
    }

    @Override
    public Object get(String key) {
        return runtime.get(key);
    }

    @Override
    public Map<String, Object> all() {
        return runtime.all();
    }
}
