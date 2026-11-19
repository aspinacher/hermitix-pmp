package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * `.jmx` 线程组解析：**按标签含 `ThreadGroup`** 匹配——标准线程组与并发线程组都要认出。
 *
 * <p>JMeter 里 `ConcurrencyThreadGroup`（并发线程组插件）的属性名与标准线程组不同，
 * 取不到数值就留空，由「压力配置」手工填；关键是**它得出现在「场景列表」里**。</p>
 */
class ParseJmxTests {

    private static final String JMX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2">
              <hashTree>
                <TestPlan testname="冒烟压测"/>
                <hashTree>
                  <ThreadGroup testname="标准组">
                    <stringProp name="ThreadGroup.num_threads">20</stringProp>
                  </ThreadGroup>
                  <hashTree/>
                  <ConcurrencyThreadGroup testname="并发组"/>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    @Test
    void parsesStandardAndConcurrencyThreadGroups() throws Exception {
        List<Map<String, Object>> groups = ParseJmx.parseGroups(JMX);

        assertEquals(2, groups.size(), "标准线程组与并发线程组都要解析出来");
        assertEquals("标准组", groups.get(0).get("name"));
        assertEquals("ThreadGroup", groups.get(0).get("type"));
        assertEquals(20, groups.get(0).get("numThreads"));
        assertEquals("并发组", groups.get(1).get("name"));
        assertEquals("ConcurrencyThreadGroup", groups.get(1).get("type"));
        assertNull(groups.get(1).get("numThreads"), "并发线程组的属性名不同，数值留空待手填");
    }
}
