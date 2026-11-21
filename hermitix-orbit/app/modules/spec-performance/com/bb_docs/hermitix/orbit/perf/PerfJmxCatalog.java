package com.bb_docs.hermitix.orbit.perf;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JMeter 元件**目录**——「JMX 脚本编辑器」右键「添加 ▸ *类别* ▸ *元件*」的菜单来源。
 *
 * <p>照 **JMeter 客户端的菜单口径**建：十个类别（线程(用户) / 取样器 / 逻辑控制器 / 前置处理器 /
 * 后置处理器 / 断言 / 定时器 / 测试片段 / 配置元件 / 监听器），每个元件声明它**能挂在哪些父元件下**
 * （`parents`）——菜单按当前节点种类过滤，后端插元件前再校验一次。</p>
 *
 * <p>模板两种：常用元件给**带默认值的完整模板**（HTTP 请求 / 提取器 / 信息头管理器…，插进来就能用）；
 * 其余给**最小模板**（只有「类 + GUI 类 + 名称」，其余属性由 JMeter 用默认值）——避免手抄上百段 XML
 * 抄出错。插元件时 {@link ScriptElementOps} 会给它补一个空的子 `hashTree`（JMeter 里两者成对出现）。</p>
 */
final class PerfJmxCatalog {

    // ── 类别（直接用作菜单分组名） ──
    static final String C_THREAD = "线程(用户)";
    static final String C_SAMPLER = "取样器";
    static final String C_LOGIC = "逻辑控制器";
    static final String C_PRE = "前置处理器";
    static final String C_POST = "后置处理器";
    static final String C_ASSERT = "断言";
    static final String C_TIMER = "定时器";
    static final String C_FRAGMENT = "测试片段";
    static final String C_CONFIG = "配置元件";
    static final String C_LISTENER = "监听器";

    // ── 元件种类（父元件能挂什么，由它决定） ──
    static final String K_PLAN = "PLAN";
    static final String K_THREAD = "THREAD";
    static final String K_FRAGMENT = "FRAGMENT";
    static final String K_SAMPLER = "SAMPLER";
    static final String K_CONTROLLER = "CONTROLLER";
    static final String K_CONFIG = "CONFIG";
    static final String K_LISTENER = "LISTENER";
    static final String K_ASSERT = "ASSERT";
    static final String K_TIMER = "TIMER";
    static final String K_PRE = "PRE";
    static final String K_POST = "POST";

    /** 类别 → 种类（登记时顺便建立「元件类名 → 种类」的索引）。 */
    private static final Map<String, String> KIND_OF_CATEGORY = Map.of(
            C_THREAD, K_THREAD, C_SAMPLER, K_SAMPLER, C_LOGIC, K_CONTROLLER, C_PRE, K_PRE,
            C_POST, K_POST, C_ASSERT, K_ASSERT, C_TIMER, K_TIMER, C_FRAGMENT, K_FRAGMENT,
            C_CONFIG, K_CONFIG, C_LISTENER, K_LISTENER);

    /** 能挂**取样器 / 逻辑控制器 / 测试片段**的父（这三类都会「往下装东西」）。 */
    private static final List<String> P_TREE = List.of(K_THREAD, K_CONTROLLER, K_FRAGMENT);
    /** 能挂**取样器侧元件**（定时器 / 前后置 / 断言 / 配置元件 / 监听器）的父——加上取样器本身。 */
    private static final List<String> P_SAMPLE_SIDE = List.of(K_THREAD, K_CONTROLLER, K_FRAGMENT, K_SAMPLER);
    /** 测试计划下能挂什么（JMeter：线程(用户) / 配置元件 / 监听器 / 测试片段）。 */
    private static final List<String> P_PLAN = List.of(K_PLAN);
    /** 线程组：**只能挂在测试计划下**——线程组是顶层容器，**不嵌套线程组**（S-17）。 */
    private static final List<String> P_THREAD = List.of(K_PLAN);

    /** 一个目录项：类别、可挂的父种类、元件 XML 模板。 */
    record Item(String key, String label, String category, List<String> parents, String xml) {

        boolean under(String kind) {
            return parents.contains(kind);
        }
    }

    /** key → 目录项（LinkedHashMap 保序：菜单里按登记顺序显示）。 */
    private static final Map<String, Item> ITEMS = new LinkedHashMap<>();
    /** 元件类名（XML 根标签）→ 种类，供 {@link #kindOf} 判定「这个节点下能挂什么」。 */
    private static final Map<String, String> KIND_BY_CLASS = new LinkedHashMap<>();

    static {
        // ── 线程(用户) ──
        put("thread-group", "线程组", C_THREAD, P_THREAD, """
                <ThreadGroup guiclass="ThreadGroupGui" testclass="ThreadGroup" testname="线程组" enabled="true">
                  <stringProp name="ThreadGroup.on_sample_error">continue</stringProp>
                  <elementProp name="ThreadGroup.main_controller" elementType="LoopController" guiclass="LoopControlPanel" testclass="LoopController" testname="循环控制器" enabled="true">
                    <boolProp name="LoopController.continue_forever">false</boolProp>
                    <stringProp name="LoopController.loops">1</stringProp>
                  </elementProp>
                  <stringProp name="ThreadGroup.num_threads">1</stringProp>
                  <stringProp name="ThreadGroup.ramp_time">1</stringProp>
                  <boolProp name="ThreadGroup.scheduler">false</boolProp>
                  <stringProp name="ThreadGroup.duration"></stringProp>
                  <stringProp name="ThreadGroup.delay"></stringProp>
                </ThreadGroup>
                """);
        minimal("setup-thread", "setUp 线程组", C_THREAD, P_PLAN, "SetupThreadGroup", "ThreadGroupGui");
        minimal("teardown-thread", "tearDown 线程组", C_THREAD, P_PLAN, "PostThreadGroup", "ThreadGroupGui");
        minimal("open-model-thread", "开放模型线程组", C_THREAD, P_PLAN, "OpenModelThreadGroup", "TestBeanGUI");

        // ── 取样器 ──
        put("http", "HTTP 请求", C_SAMPLER, P_TREE, """
                <HTTPSamplerProxy guiclass="HttpTestSampleGui" testclass="HTTPSamplerProxy" testname="HTTP 请求" enabled="true">
                  <elementProp name="HTTPsampler.Arguments" elementType="Arguments" guiclass="HTTPArgumentsPanel" testclass="Arguments" testname="用户定义的变量" enabled="true">
                    <collectionProp name="Arguments.arguments"/>
                  </elementProp>
                  <stringProp name="HTTPSampler.domain"></stringProp>
                  <stringProp name="HTTPSampler.port"></stringProp>
                  <stringProp name="HTTPSampler.protocol"></stringProp>
                  <stringProp name="HTTPSampler.contentEncoding"></stringProp>
                  <stringProp name="HTTPSampler.path"></stringProp>
                  <stringProp name="HTTPSampler.method">GET</stringProp>
                  <boolProp name="HTTPSampler.follow_redirects">true</boolProp>
                  <boolProp name="HTTPSampler.auto_redirects">false</boolProp>
                  <boolProp name="HTTPSampler.use_keepalive">true</boolProp>
                  <boolProp name="HTTPSampler.DO_MULTIPART_POST">false</boolProp>
                  <stringProp name="HTTPSampler.connect_timeout"></stringProp>
                  <stringProp name="HTTPSampler.response_timeout"></stringProp>
                </HTTPSamplerProxy>
                """);
        put("jsr223-sampler", "JSR223 取样器", C_SAMPLER, P_TREE, """
                <JSR223Sampler guiclass="TestBeanGUI" testclass="JSR223Sampler" testname="JSR223 取样器" enabled="true">
                  <stringProp name="cacheKey">true</stringProp>
                  <stringProp name="filename"></stringProp>
                  <stringProp name="parameters"></stringProp>
                  <stringProp name="script"></stringProp>
                  <stringProp name="scriptLanguage">groovy</stringProp>
                </JSR223Sampler>
                """);
        put("debug-sampler", "调试取样器", C_SAMPLER, P_TREE, """
                <DebugSampler guiclass="TestBeanGUI" testclass="DebugSampler" testname="调试取样器" enabled="true">
                  <boolProp name="displayJMeterProperties">false</boolProp>
                  <boolProp name="displayJMeterVariables">true</boolProp>
                  <boolProp name="displaySystemProperties">false</boolProp>
                </DebugSampler>
                """);
        minimal("test-action", "测试活动", C_SAMPLER, P_TREE, "TestAction", "TestActionGui");
        minimal("beanshell-sampler", "BeanShell 取样器", C_SAMPLER, P_TREE, "BeanShellSampler", "BeanShellSamplerGui");
        minimal("ftp-request", "FTP 请求", C_SAMPLER, P_TREE, "FTPSampler", "FTPSamplerGui");
        minimal("jdbc-request", "JDBC 请求", C_SAMPLER, P_TREE, "JDBCSampler", "JDBCSamplerGui");
        minimal("java-request", "Java 请求", C_SAMPLER, P_TREE, "JavaSampler", "JavaTestSamplerGui");
        minimal("junit-request", "JUnit 请求", C_SAMPLER, P_TREE, "JUnitSampler", "JUnitTestSamplerGui");
        minimal("os-process-sampler", "操作系统进程取样器", C_SAMPLER, P_TREE, "OSProcessSampler", "TestBeanGUI");
        minimal("tcp-sampler", "TCP 取样器", C_SAMPLER, P_TREE, "TCPSampler", "TCPSamplerGui");
        minimal("smtp-sampler", "SMTP 取样器", C_SAMPLER, P_TREE, "SMTPSampler", "SmtpSamplerGui");
        minimal("mail-reader-sampler", "邮件阅读者", C_SAMPLER, P_TREE, "MailReaderSampler", "MailReaderSamplerGui");

        // ── 逻辑控制器 ──
        put("transaction", "事务控制器", C_LOGIC, P_TREE, """
                <TransactionController guiclass="TransactionControllerGui" testclass="TransactionController" testname="事务控制器" enabled="true">
                  <boolProp name="TransactionController.includeTimers">false</boolProp>
                  <boolProp name="TransactionController.parent">false</boolProp>
                </TransactionController>
                """);
        put("loop", "循环控制器", C_LOGIC, P_TREE, """
                <LoopController guiclass="LoopControlPanel" testclass="LoopController" testname="循环控制器" enabled="true">
                  <boolProp name="LoopController.continue_forever">false</boolProp>
                  <stringProp name="LoopController.loops">1</stringProp>
                </LoopController>
                """);
        put("if", "如果 (If) 控制器", C_LOGIC, P_TREE, """
                <IfController guiclass="IfControllerPanel" testclass="IfController" testname="如果 (If) 控制器" enabled="true">
                  <stringProp name="IfController.condition">${__jexl3(true)}</stringProp>
                  <boolProp name="IfController.evaluateAll">false</boolProp>
                  <boolProp name="IfController.useExpression">true</boolProp>
                </IfController>
                """);
        put("while", "While 控制器", C_LOGIC, P_TREE, """
                <WhileController guiclass="WhileControllerGui" testclass="WhileController" testname="While 控制器" enabled="true">
                  <stringProp name="WhileController.condition"></stringProp>
                </WhileController>
                """);
        put("once-only", "仅一次控制器", C_LOGIC, P_TREE, """
                <OnceOnlyController guiclass="OnceOnlyControllerGui" testclass="OnceOnlyController" testname="仅一次控制器" enabled="true"/>
                """);
        put("simple", "简单控制器", C_LOGIC, P_TREE, """
                <GenericController guiclass="LogicControllerGui" testclass="GenericController" testname="简单控制器" enabled="true"/>
                """);
        minimal("foreach", "ForEach 控制器", C_LOGIC, P_TREE, "ForeachController", "ForEachControllerGui");
        minimal("include", "Include 控制器", C_LOGIC, P_TREE, "IncludeController", "IncludeControllerGui");
        minimal("runtime", "Runtime 控制器", C_LOGIC, P_TREE, "RuntimeController", "RuntimeControllerGui");
        minimal("critical-section", "临界部分控制器", C_LOGIC, P_TREE, "CriticalSectionController", "CriticalSectionControllerGui");
        minimal("interleave", "交替控制器", C_LOGIC, P_TREE, "InterleaveControl", "InterleaveControlGui");
        minimal("recording", "录制控制器", C_LOGIC, P_TREE, "RecordingController", "RecordingControllerGui");
        minimal("random", "随机控制器", C_LOGIC, P_TREE, "RandomController", "RandomControllerGui");
        minimal("random-order", "随机顺序控制器", C_LOGIC, P_TREE, "RandomOrderController", "RandomOrderControllerGui");
        minimal("throughput", "吞吐量控制器", C_LOGIC, P_TREE, "ThroughputController", "ThroughputControllerGui");
        minimal("switch", "Switch 控制器", C_LOGIC, P_TREE, "SwitchController", "SwitchControllerGui");
        minimal("module", "模块控制器", C_LOGIC, P_TREE, "ModuleController", "ModuleControllerGui");

        // ── 前置处理器 ──
        minimal("jsr223-pre", "JSR223 PreProcessor", C_PRE, P_SAMPLE_SIDE, "JSR223PreProcessor", "TestBeanGUI");
        minimal("user-parameters", "用户参数", C_PRE, P_SAMPLE_SIDE, "UserParameters", "UserParametersGui");
        minimal("html-link-parser", "HTML 链接解析器", C_PRE, P_SAMPLE_SIDE, "HTMLLinkParser", "HTMLLinkParserGui");
        minimal("url-rewriting", "HTTP URL 重写修饰符", C_PRE, P_SAMPLE_SIDE, "URLRewritingModifier", "URLRewritingModifierGui");
        minimal("jdbc-pre", "JDBC PreProcessor", C_PRE, P_SAMPLE_SIDE, "JDBCPreProcessor", "JDBCPreProcessorGui");
        minimal("sample-timeout", "取样器超时", C_PRE, P_SAMPLE_SIDE, "SampleTimeout", "TestBeanGUI");
        minimal("regex-user-parameters", "正则表达式用户参数", C_PRE, P_SAMPLE_SIDE, "RegExUserParameters", "RegExUserParametersGui");
        minimal("beanshell-pre", "BeanShell PreProcessor", C_PRE, P_SAMPLE_SIDE, "BeanShellPreProcessor", "TestBeanGUI");

        // ── 后置处理器 ──
        put("json-extractor", "JSON 提取器", C_POST, P_SAMPLE_SIDE, """
                <JSONPostProcessor guiclass="JSONPostProcessorGui" testclass="JSONPostProcessor" testname="JSON 提取器" enabled="true">
                  <stringProp name="JSONPostProcessor.referenceNames">token</stringProp>
                  <stringProp name="JSONPostProcessor.jsonPathExprs">$.data.token</stringProp>
                  <stringProp name="JSONPostProcessor.match_numbers">1</stringProp>
                  <stringProp name="JSONPostProcessor.defaultValues">NOT_FOUND</stringProp>
                </JSONPostProcessor>
                """);
        put("regex-extractor", "正则表达式提取器", C_POST, P_SAMPLE_SIDE, """
                <RegexExtractor guiclass="RegexExtractorGui" testclass="RegexExtractor" testname="正则表达式提取器" enabled="true">
                  <stringProp name="RegexExtractor.useHeaders">false</stringProp>
                  <stringProp name="RegexExtractor.refname">result</stringProp>
                  <stringProp name="RegexExtractor.regex">(.*)</stringProp>
                  <stringProp name="RegexExtractor.template">$1$</stringProp>
                  <stringProp name="RegexExtractor.match_number">1</stringProp>
                  <stringProp name="RegexExtractor.default">NOT_FOUND</stringProp>
                </RegexExtractor>
                """);
        put("boundary-extractor", "边界提取器", C_POST, P_SAMPLE_SIDE, """
                <BoundaryExtractor guiclass="BoundaryExtractorGui" testclass="BoundaryExtractor" testname="边界提取器" enabled="true">
                  <stringProp name="BoundaryExtractor.useHeaders">false</stringProp>
                  <stringProp name="BoundaryExtractor.refname">result</stringProp>
                  <stringProp name="BoundaryExtractor.lboundary"></stringProp>
                  <stringProp name="BoundaryExtractor.rboundary"></stringProp>
                  <stringProp name="BoundaryExtractor.match_number">1</stringProp>
                  <stringProp name="BoundaryExtractor.default">NOT_FOUND</stringProp>
                </BoundaryExtractor>
                """);
        minimal("xpath-extractor", "XPath 提取器", C_POST, P_SAMPLE_SIDE, "XPathExtractor", "XPathExtractorGui");
        minimal("xpath2-extractor", "XPath2 提取器", C_POST, P_SAMPLE_SIDE, "XPath2Extractor", "TestBeanGUI");
        minimal("jsr223-post", "JSR223 PostProcessor", C_POST, P_SAMPLE_SIDE, "JSR223PostProcessor", "TestBeanGUI");
        minimal("debug-post", "Debug PostProcessor", C_POST, P_SAMPLE_SIDE, "DebugPostProcessor", "TestBeanGUI");
        minimal("jdbc-post", "JDBC PostProcessor", C_POST, P_SAMPLE_SIDE, "JDBCPostProcessor", "JDBCPostProcessorGui");
        minimal("result-status", "结果状态处理器", C_POST, P_SAMPLE_SIDE, "ResultStatusActionHandler", "ResultStatusActionHandlerGui");
        minimal("beanshell-post", "BeanShell PostProcessor", C_POST, P_SAMPLE_SIDE, "BeanShellPostProcessor", "TestBeanGUI");

        // ── 断言 ──
        put("response-assert", "响应断言", C_ASSERT, P_SAMPLE_SIDE, """
                <ResponseAssertion guiclass="AssertionGui" testclass="ResponseAssertion" testname="响应断言" enabled="true">
                  <collectionProp name="Asserion.test_strings">
                    <stringProp name="49586">200</stringProp>
                  </collectionProp>
                  <stringProp name="Assertion.custom_message"></stringProp>
                  <stringProp name="Assertion.test_field">Assertion.response_code</stringProp>
                  <boolProp name="Assertion.assume_success">false</boolProp>
                  <intProp name="Assertion.work_type">8</intProp>
                </ResponseAssertion>
                """);
        put("duration-assert", "断言持续时间", C_ASSERT, P_SAMPLE_SIDE, """
                <DurationAssertion guiclass="DurationAssertionGui" testclass="DurationAssertion" testname="断言持续时间" enabled="true">
                  <stringProp name="DurationAssertion.duration">1000</stringProp>
                </DurationAssertion>
                """);
        minimal("json-assert", "JSON 断言", C_ASSERT, P_SAMPLE_SIDE, "JSONPathAssertion", "TestBeanGUI");
        minimal("size-assert", "大小断言", C_ASSERT, P_SAMPLE_SIDE, "SizeAssertion", "SizeAssertionGui");
        minimal("jsr223-assert", "JSR223 Assertion", C_ASSERT, P_SAMPLE_SIDE, "JSR223Assertion", "TestBeanGUI");
        minimal("html-assert", "HTML 断言", C_ASSERT, P_SAMPLE_SIDE, "HTMLAssertion", "TestBeanGUI");
        minimal("md5hex-assert", "MD5Hex 断言", C_ASSERT, P_SAMPLE_SIDE, "MD5HexAssertion", "MD5HexAssertionGUI");
        minimal("xml-assert", "XML 断言", C_ASSERT, P_SAMPLE_SIDE, "XMLAssertion", "XMLAssertionGui");
        minimal("xpath-assert", "XPath 断言", C_ASSERT, P_SAMPLE_SIDE, "XPathAssertion", "TestBeanGUI");
        minimal("beanshell-assert", "BeanShell 断言", C_ASSERT, P_SAMPLE_SIDE, "BeanShellAssertion", "TestBeanGUI");

        // ── 定时器 ──
        put("constant-timer", "固定定时器", C_TIMER, P_SAMPLE_SIDE, """
                <ConstantTimer guiclass="ConstantTimerGui" testclass="ConstantTimer" testname="固定定时器" enabled="true">
                  <stringProp name="ConstantTimer.delay">300</stringProp>
                </ConstantTimer>
                """);
        put("constant-throughput-timer", "固定吞吐量定时器", C_TIMER, P_SAMPLE_SIDE, """
                <ConstantThroughputTimer guiclass="TestBeanGUI" testclass="ConstantThroughputTimer" testname="固定吞吐量定时器" enabled="true">
                  <intProp name="calcMode">1</intProp>
                  <doubleProp><name>throughput</name><value>60.0</value><savedValue>0.0</savedValue></doubleProp>
                </ConstantThroughputTimer>
                """);
        put("synchronizing-timer", "同步定时器", C_TIMER, P_SAMPLE_SIDE, """
                <SyncTimer guiclass="TestBeanGUI" testclass="SyncTimer" testname="同步定时器" enabled="true">
                  <intProp name="groupSize">0</intProp>
                  <intProp name="timeoutInMs">0</intProp>
                </SyncTimer>
                """);
        minimal("uniform-random-timer", "统一随机定时器", C_TIMER, P_SAMPLE_SIDE, "UniformRandomTimer", "UniformRandomTimerGui");
        minimal("gaussian-random-timer", "高斯随机定时器", C_TIMER, P_SAMPLE_SIDE, "GaussianRandomTimer", "GaussianRandomTimerGui");
        minimal("poisson-random-timer", "泊松随机定时器", C_TIMER, P_SAMPLE_SIDE, "PoissonRandomTimer", "PoissonRandomTimerGui");
        minimal("jsr223-timer", "JSR223 Timer", C_TIMER, P_SAMPLE_SIDE, "JSR223Timer", "TestBeanGUI");
        minimal("beanshell-timer", "BeanShell Timer", C_TIMER, P_SAMPLE_SIDE, "BeanShellTimer", "TestBeanGUI");

        // ── 测试片段 ──
        minimal("test-fragment", "测试片段", C_FRAGMENT, P_SAMPLE_SIDE, "TestFragmentController", "TestFragmentControllerGui");

        // ── 配置元件 ──
        put("user-defined-variables", "用户定义的变量", C_CONFIG, P_SAMPLE_SIDE, """
                <Arguments guiclass="ArgumentsPanel" testclass="Arguments" testname="用户定义的变量" enabled="true">
                  <collectionProp name="Arguments.arguments"/>
                </Arguments>
                """);
        put("csv-data-set", "CSV 数据文件设置", C_CONFIG, P_SAMPLE_SIDE, """
                <CSVDataSet guiclass="TestBeanGUI" testclass="CSVDataSet" testname="CSV 数据文件设置" enabled="true">
                  <stringProp name="filename"></stringProp>
                  <stringProp name="fileEncoding"></stringProp>
                  <stringProp name="variableNames"></stringProp>
                  <boolProp name="ignoreFirstLine">false</boolProp>
                  <stringProp name="delimiter">,</stringProp>
                  <boolProp name="quotedData">false</boolProp>
                  <boolProp name="recycle">true</boolProp>
                  <boolProp name="stopThread">false</boolProp>
                  <stringProp name="shareMode">shareMode.all</stringProp>
                </CSVDataSet>
                """);
        put("http-header-manager", "HTTP 信息头管理器", C_CONFIG, P_SAMPLE_SIDE, """
                <HeaderManager guiclass="HeaderPanel" testclass="HeaderManager" testname="HTTP 信息头管理器" enabled="true">
                  <collectionProp name="HeaderManager.headers"/>
                </HeaderManager>
                """);
        put("http-defaults", "HTTP 请求默认值", C_CONFIG, P_SAMPLE_SIDE, """
                <ConfigTestElement guiclass="HttpDefaultsGui" testclass="ConfigTestElement" testname="HTTP 请求默认值" enabled="true">
                  <elementProp name="HTTPsampler.Arguments" elementType="Arguments" guiclass="HTTPArgumentsPanel" testclass="Arguments" testname="用户定义的变量" enabled="true">
                    <collectionProp name="Arguments.arguments"/>
                  </elementProp>
                  <stringProp name="HTTPSampler.domain"></stringProp>
                  <stringProp name="HTTPSampler.port"></stringProp>
                  <stringProp name="HTTPSampler.protocol"></stringProp>
                  <stringProp name="HTTPSampler.contentEncoding"></stringProp>
                  <stringProp name="HTTPSampler.path"></stringProp>
                  <stringProp name="HTTPSampler.connect_timeout"></stringProp>
                  <stringProp name="HTTPSampler.response_timeout"></stringProp>
                </ConfigTestElement>
                """);
        put("counter", "计数器", C_CONFIG, P_SAMPLE_SIDE, """
                <CounterConfig guiclass="CounterConfigGui" testclass="CounterConfig" testname="计数器" enabled="true">
                  <stringProp name="CounterConfig.start">1</stringProp>
                  <stringProp name="CounterConfig.end"></stringProp>
                  <stringProp name="CounterConfig.incr">1</stringProp>
                  <stringProp name="CounterConfig.name">counter</stringProp>
                  <stringProp name="CounterConfig.format"></stringProp>
                  <boolProp name="CounterConfig.per_user">true</boolProp>
                  <boolProp name="CounterConfig.reset_on_tg_iteration">true</boolProp>
                </CounterConfig>
                """);
        minimal("http-cookie-manager", "HTTP Cookie 管理器", C_CONFIG, P_SAMPLE_SIDE, "CookieManager", "CookiePanel");
        minimal("http-cache-manager", "HTTP 缓存管理器", C_CONFIG, P_SAMPLE_SIDE, "CacheManager", "CacheManagerGui");
        minimal("http-auth-manager", "HTTP 授权管理器", C_CONFIG, P_SAMPLE_SIDE, "HTTPAuthorizationManager", "AuthPanel");
        minimal("dns-cache-manager", "DNS 缓存管理器", C_CONFIG, P_SAMPLE_SIDE, "DNSCacheManager", "TestBeanGUI");
        minimal("jdbc-config", "JDBC Connection Configuration", C_CONFIG, P_SAMPLE_SIDE,
                "JDBCConnectionConfiguration", "TestBeanGUI");
        minimal("java-defaults", "Java 默认请求", C_CONFIG, P_SAMPLE_SIDE, "JavaConfig", "JavaConfigGui");
        minimal("keystore-config", "Keystore Configuration", C_CONFIG, P_SAMPLE_SIDE, "KeystoreConfig", "TestBeanGUI");
        minimal("random-variable", "Random Variable", C_CONFIG, P_SAMPLE_SIDE, "RandomVariableConfig", "TestBeanGUI");
        minimal("ftp-defaults", "FTP 默认请求", C_CONFIG, P_SAMPLE_SIDE, "FTPConfigTestElement", "FtpConfigGui");
        minimal("tcp-config", "TCP 取样器配置", C_CONFIG, P_SAMPLE_SIDE, "TCPConfig", "TCPConfigGui");

        // ── 监听器 ──
        put("view-results-tree", "查看结果树", C_LISTENER, P_SAMPLE_SIDE, """
                <ResultCollector guiclass="ViewResultsFullVisualizer" testclass="ResultCollector" testname="查看结果树" enabled="true">
                  <boolProp name="ResultCollector.error_logging">false</boolProp>
                  <stringProp name="filename"></stringProp>
                </ResultCollector>
                """);
        put("aggregate-report", "聚合报告", C_LISTENER, P_SAMPLE_SIDE, """
                <ResultCollector guiclass="StatVisualizer" testclass="ResultCollector" testname="聚合报告" enabled="true">
                  <boolProp name="ResultCollector.error_logging">false</boolProp>
                  <stringProp name="filename"></stringProp>
                </ResultCollector>
                """);
        put("backend-listener", "后端监听器", C_LISTENER, P_SAMPLE_SIDE, """
                <BackendListener guiclass="TestBeanGUI" testclass="BackendListener" testname="后端监听器" enabled="true">
                  <stringProp name="classname">org.apache.jmeter.visualizers.backend.influxdb.InfluxdbBackendListenerClient</stringProp>
                  <collectionProp name="arguments"/>
                </BackendListener>
                """);
        minimal("summary-report", "汇总报告", C_LISTENER, P_SAMPLE_SIDE, "ResultCollector", "SummaryReport");
        minimal("response-time-graph", "响应时间图", C_LISTENER, P_SAMPLE_SIDE, "ResultCollector", "RespTimeGraphVisualizer");
        minimal("aggregate-graph", "汇总图", C_LISTENER, P_SAMPLE_SIDE, "ResultCollector", "StatGraphVisualizer");
        minimal("graph-results", "图形结果", C_LISTENER, P_SAMPLE_SIDE, "ResultCollector", "GraphVisualizer");
        minimal("assertion-results", "断言结果", C_LISTENER, P_SAMPLE_SIDE, "ResultCollector", "AssertionVisualizer");
        minimal("table-view", "用表格查看结果", C_LISTENER, P_SAMPLE_SIDE, "ResultCollector", "TableVisualizer");
        minimal("simple-data-writer", "简单数据写入器", C_LISTENER, P_SAMPLE_SIDE, "ResultCollector", "SimpleDataWriter");
        minimal("save-responses-to-file", "保存响应到文件", C_LISTENER, P_SAMPLE_SIDE, "ResultCollector", "SaveResponsesToFile");
        minimal("jsr223-listener", "JSR223 Listener", C_LISTENER, P_SAMPLE_SIDE, "JSR223Listener", "TestBeanGUI");
        minimal("beanshell-listener", "BeanShell Listener", C_LISTENER, P_SAMPLE_SIDE, "BeanShellListener", "TestBeanGUI");
    }

    private PerfJmxCatalog() {
    }

    /** 登记一个**带完整模板**的元件。 */
    private static void put(String key, String label, String category, List<String> parents, String xml) {
        register(key, label, category, parents, rootTag(xml), xml);
    }

    /** 登记一个**最小模板**的元件：只有「类 + GUI 类 + 名称」，其余属性交给 JMeter 默认值。 */
    private static void minimal(String key, String label, String category, List<String> parents,
                                String testClass, String guiClass) {
        register(key, label, category, parents, testClass,
                "<" + testClass + " guiclass=\"" + guiClass + "\" testclass=\"" + testClass
                        + "\" testname=\"" + label + "\" enabled=\"true\"/>");
    }

    private static void register(String key, String label, String category, List<String> parents,
                                 String testClass, String xml) {
        ITEMS.put(key, new Item(key, label, category, parents, xml));
        KIND_BY_CLASS.put(testClass, KIND_OF_CATEGORY.get(category));
    }

    /** XML 模板的根标签（= JMeter 的元件类名）。 */
    private static String rootTag(String xml) {
        String trimmed = xml.trim();
        int end = trimmed.indexOf(' ');
        return end < 0 ? trimmed.replaceAll("[<>]", "") : trimmed.substring(1, end);
    }

    /**
     * 元件类名 → **种类**（决定右键菜单里能挂什么）。测试计划不在目录里（它不能「被添加」），单独认。
     * 认不出的返回 null——前端据此**不显示「添加」子菜单**（宁可少给，也不给错）。
     */
    static String kindOf(String testClass) {
        if (testClass == null) {
            return null;
        }
        if ("TestPlan".equals(testClass)) {
            return K_PLAN;
        }
        return KIND_BY_CLASS.get(testClass);
    }

    /** 目录项（缺省返回 null）。 */
    static Item get(String key) {
        return key == null ? null : ITEMS.get(key);
    }

    /** 元件模板的根元素（已 import 进给定文档）。 */
    static Element element(Document doc, String key) throws Exception {
        Item item = get(key);
        if (item == null) {
            return null;
        }
        Document template = Jmx.parse("<hashTree>" + item.xml() + "</hashTree>");
        Element root = template.getDocumentElement();
        for (Element child : Jmx.childElements(root)) {
            return (Element) doc.importNode(child, true);
        }
        return null;
    }

    /** 给前端的目录清单：`[{key, label, category, parents}]`（保序；前端按类别成子菜单、按父种类过滤）。 */
    static List<Map<String, Object>> listing() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Item item : ITEMS.values()) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("key", item.key());
            node.put("label", item.label());
            node.put("category", item.category());
            node.put("parents", item.parents());
            list.add(node);
        }
        return list;
    }

    /** 元素是否有子 `hashTree`（判断要不要补一个）。 */
    static Element siblingTree(Element element) {
        Node next = element.getNextSibling();
        while (next != null && next.getNodeType() != Node.ELEMENT_NODE) {
            next = next.getNextSibling();
        }
        return next != null && "hashTree".equals(next.getNodeName()) ? (Element) next : null;
    }
}
