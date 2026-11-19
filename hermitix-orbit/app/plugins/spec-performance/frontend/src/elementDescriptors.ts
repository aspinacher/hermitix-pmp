/**
 * **元件描述符表**（S-290 P0）：JMX 脚本查看器的各元件类型表单定义——**数据与渲染分离**。
 *
 * <p>**JMeter 出新插件元件 = 在 `DEFS` 里加一条 Def，`JmxElementPanel` 渲染组件零改动**；
 * 未登记的类型自动退回原始属性表（保底不丢功能）。</p>
 *
 * <p>字段按 JMeter 的 **属性名**绑定（`HTTPSampler.domain` …），值不存在时保存会**新建**
 * 该属性（后端 `JmxElements.apply` 是 upsert）。嵌套集合（`nested`）只读提示。</p>
 *
 * <p>P1（登记在册）：描述符从后端下发（sys_config 覆盖内置 JSON）——届时新插件**连发版都不用**。</p>
 */

/** JMX 属性（tag = stringProp / boolProp / intProp …） */
export interface JmxPropLike { tag: string; name: string; value?: string }

/** 元件地址里那份节点（与 PerfScenarioEditor 的 JmxNode 兼容的最小子集） */
export interface PanelNode {
  type: string
  name: string
  props?: JmxPropLike[]
  collections?: string[]
}

export interface Field {
  label: string
  /** JMeter 属性名（如 HTTPSampler.domain）——按它读写 props */
  prop: string
  tag: 'stringProp' | 'boolProp' | 'intProp'
  control: 'text' | 'number' | 'bool' | 'select' | 'textarea'
  options?: { value: string; label: string }[]
  width?: number
  hint?: string
}
export interface Section { title?: string; fields: Field[] }
export interface Def { sections: Section[]; /** 只读的嵌套集合属性名（JMeter 里是表格 / 树，这里提示只读） */ nested?: { label: string; prop: string }[] }

/** 顶部「注释」对所有元件通用（JMeter 存 `TestElement.comments`） */
export const COMMENTS: Field = { label: '注释', prop: 'TestElement.comments', tag: 'stringProp', control: 'text' }

export const HTTP_METHODS = ['GET', 'POST', 'PUT', 'DELETE', 'HEAD', 'OPTIONS', 'TRACE', 'PATCH']
  .map((value) => ({ value, label: value }))

/** 线程组「在取样器错误后要执行的动作」——值取 JMeter 的 on_sample_error 口径 */
export const ON_ERROR_OPTIONS = [
  { value: 'continue', label: '继续' },
  { value: 'startnextloop', label: '启动下一进程循环' },
  { value: 'stopthread', label: '停止线程' },
  { value: 'stoptest', label: '停止测试' },
  { value: 'stoptestnow', label: '立即停止测试' },
]

export const JSR223_LANGUAGES = ['groovy', 'javascript', 'jexl', 'beanshell', 'java']
  .map((value) => ({ value, label: value }))

function httpRequestDef(): Def {
  return {
    sections: [
      {
        title: 'Web 服务器',
        fields: [
          { label: '协议', prop: 'HTTPSampler.protocol', tag: 'stringProp', control: 'text', width: 220,
            hint: 'http / https（留空则取默认）' },
          { label: '服务器名称或 IP', prop: 'HTTPSampler.domain', tag: 'stringProp', control: 'text', width: 220 },
          { label: '端口号', prop: 'HTTPSampler.port', tag: 'stringProp', control: 'text', width: 220 },
        ],
      },
      {
        title: 'HTTP 请求',
        fields: [
          { label: '方法', prop: 'HTTPSampler.method', tag: 'stringProp', control: 'select',
            options: HTTP_METHODS, width: 120 },
          { label: '路径', prop: 'HTTPSampler.path', tag: 'stringProp', control: 'text', width: 320 },
          { label: '内容编码', prop: 'HTTPSampler.contentEncoding', tag: 'stringProp', control: 'text', width: 160 },
          { label: '自动重定向', prop: 'HTTPSampler.auto_redirects', tag: 'boolProp', control: 'bool' },
          { label: '跟随重定向', prop: 'HTTPSampler.follow_redirects', tag: 'boolProp', control: 'bool' },
          { label: 'Use KeepAlive', prop: 'HTTPSampler.use_keepalive', tag: 'boolProp', control: 'bool' },
          { label: '对 POST 使用 multipart / form-data',
            prop: 'HTTPSampler.DO_MULTIPART_POST', tag: 'boolProp', control: 'bool' },
          { label: '与浏览器兼容的头', prop: 'HTTPSampler.embedded_url_re', tag: 'stringProp', control: 'text',
            width: 220, hint: '填正则：请求内嵌资源时按它匹配 URL；留空即关闭' },
          { label: '连接超时（毫秒）', prop: 'HTTPSampler.connect_timeout', tag: 'stringProp', control: 'text', width: 160 },
          { label: '响应超时（毫秒）', prop: 'HTTPSampler.response_timeout', tag: 'stringProp', control: 'text', width: 160 },
        ],
      },
    ],
    nested: [{ label: '参数 / 消息体数据 / 文件上传', prop: 'HTTPsampler.Arguments' }],
  }
}

/** 各元件类型的面板定义（照 JMeter 的排版与标签）——**新插件加一条即可** */
export const DEFS: Record<string, Def> = {
  // 测试计划
  TestPlan: {
    sections: [
      {
        fields: [
          { label: '独立运行每个线程组（例如在一个组运行结束后启动下一个）',
            prop: 'TestPlan.serialize_threadgroups', tag: 'boolProp', control: 'bool' },
          { label: '主线程结束后运行 tearDown 线程组',
            prop: 'TestPlan.tearDown_on_shutdown', tag: 'boolProp', control: 'bool' },
          { label: '函数测试模式', prop: 'TestPlan.functional_mode', tag: 'boolProp', control: 'bool' },
        ],
      },
      {
        title: '添加目录或 jar 包到 classPath',
        fields: [
          { label: '库', prop: 'TestPlan.user_define_classpath', tag: 'stringProp', control: 'text', width: 420,
            hint: '多个用分号 / 逗号分隔；仅影响本计划内元件的类加载' },
        ],
      },
    ],
    nested: [{ label: '用户定义的变量', prop: 'TestPlan.user_defined_variables' }],
  },

  // 线程组
  ThreadGroup: {
    sections: [
      {
        fields: [
          { label: '在取样器错误后要执行的动作', prop: 'ThreadGroup.on_sample_error', tag: 'stringProp',
            control: 'select', options: ON_ERROR_OPTIONS, width: 200 },
        ],
      },
      {
        title: '线程属性',
        fields: [
          { label: '线程数', prop: 'ThreadGroup.num_threads', tag: 'stringProp', control: 'number', width: 160 },
          { label: 'Ramp-Up 时间（秒）', prop: 'ThreadGroup.ramp_up', tag: 'stringProp', control: 'number', width: 160 },
          { label: '延迟创建线程直到需要', prop: 'ThreadGroup.delayedStart', tag: 'boolProp', control: 'bool' },
          { label: '调度器', prop: 'ThreadGroup.scheduler', tag: 'boolProp', control: 'bool' },
          { label: '持续时间（秒）', prop: 'ThreadGroup.duration', tag: 'stringProp', control: 'text', width: 160 },
          { label: '启动延迟（秒）', prop: 'ThreadGroup.delay', tag: 'stringProp', control: 'text', width: 160 },
          { label: 'Same user on each iteration',
            prop: 'ThreadGroup.same_user_on_next_iteration', tag: 'boolProp', control: 'bool' },
        ],
      },
    ],
    nested: [{ label: '循环次数 / 永远', prop: 'ThreadGroup.main_controller' }],
  },

  // HTTP 请求
  HTTPSamplerProxy: httpRequestDef(),
  HTTPSampler: httpRequestDef(),

  // JSR223 Sampler
  JSR223Sampler: {
    sections: [
      {
        fields: [
          { label: '语言', prop: 'scriptLanguage', tag: 'stringProp', control: 'select',
            options: JSR223_LANGUAGES, width: 260 },
          { label: '参数', prop: 'parameters', tag: 'stringProp', control: 'text', width: 420 },
          { label: '脚本文件（覆盖脚本）', prop: 'filename', tag: 'stringProp', control: 'text', width: 420 },
          { label: '缓存编译脚本', prop: 'cacheKey', tag: 'boolProp', control: 'bool' },
          { label: '脚本', prop: 'script', tag: 'stringProp', control: 'textarea',
            hint: '如果有可用的缓存，脚本将被缓存编译' },
        ],
      },
    ],
  },

  // Java 请求（仓库自带的冒烟脚本用它）
  JavaSampler: {
    sections: [
      {
        fields: [
          { label: '类名称', prop: 'JavaSampler.classname', tag: 'stringProp', control: 'text', width: 420 },
        ],
      },
    ],
    nested: [{ label: '参数', prop: 'JavaSampler.Arguments' }],
  },
}

/** 按元素类型查面板定义；未知类型返回 null（面板走兜底原始属性表） */
export function defOf(type: string): Def | null {
  return DEFS[type] ?? null
}
