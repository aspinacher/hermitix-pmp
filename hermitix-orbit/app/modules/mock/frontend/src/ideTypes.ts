import type { TreeDataNode } from 'antd'

/**
 * 挡板 IDE 的**共享类型与纯函数**（从 {@code MockScriptIde.tsx} 拆出，2026-11-09）。
 *
 * <p>为什么拆：这些是**独立于 React 组件**的东西（数据形状 / 文本转换 / 常量），
 * 与「界面怎么摆」是两件事。混在一个文件里两边都超行数上限（前端 500 行门禁）。</p>
 */

/** 一条交易（规则）。 */
export interface MockRuleRow {
  id: number; instanceId: number; name?: string; method: string; path: string
  respStatus: number; respHeaders?: string; respBody?: string; delayMs: number
  enabled: number; orderIndex: number; scriptMode?: number; scriptBody?: string
}

/** 虚拟文件：交易目录下的两个文件（声明 + 脚本）。 */
export interface VFile {
  key: string
  txnId: number
  txnName: string
  kind: 'meta' | 'script'
  label: string
  /** 文件归属层（S-182 P1，40 册 §六）：txn=交易级（缺省）/ instance=实例级（nginx.conf，挂实例不挂交易）。 */
  scope?: 'txn' | 'instance'

}

/**
 * IDE 右键菜单（S-179）：三种来源——交易节点 / 文件节点 / 空白处。
 * `x/y` 是**视口坐标**（`event.clientX/Y`），菜单用 `position: fixed` 落到该处。
 */
export type IdeContextMenu =
  | { x: number; y: number; kind: 'txn'; rule: MockRuleRow }
  | { x: number; y: number; kind: 'file'; file: VFile }
  | { x: number; y: number; kind: 'blank' }

/**
 * 树节点（S-172）：`TreeDataNode` + 我们自己的两样东西——
 * 交易节点带 `rule`，文件节点带 `file`。渲染时按这两者分流（见 `renderTreeNode`）。
 */
export type TxnTreeNode = TreeDataNode & { rule?: MockRuleRow; file?: VFile }

/**
 * 声明文件（transaction.yaml）的文本形态：打包进 zip 的前四行 + 平台侧两行（可编辑）。
 *
 * @param rule 交易规则
 * @param scriptFile **脚本文件名**（S-234 P3）——声明里的 `main:` 指向它。
 *   此前写死 `main.groovy`（那是 **disguiser 实现的约定**）；换实现（OpenResty + Lua ⇒
 *   `handler.lua`）时它得跟着变 ⇒ 现在由调用方从 `mock_runtime.files` 传入。
 */
export function metaText(rule: MockRuleRow, scriptFile = 'main.groovy'): string {
  return [
    '# 声明（前四行原样进交易组 zip 的 transaction.yaml）',
    `method: ${rule.method || 'ANY'}`,
    `path: ${rule.path || '/'}`,
    `main: ${scriptFile}`,
    'entry: execute',
    '',
    '# 平台侧字段（不进 zip；控制启用与匹配顺序）',
    `enabled: ${rule.enabled === 1 ? 'true' : 'false'}`,
    `order: ${rule.orderIndex ?? 0}`,
    '',
  ].join('\n')
}

/**
 * 解析声明文本 → 平台字段（只认这几个键；错误抛 IllegalState 语义的 Error 供上层提示）。
 */
export function parseMeta(text: string): { method?: string; path?: string; enabled?: boolean; order?: number } {
  const out: { method?: string; path?: string; enabled?: boolean; order?: number } = {}
  for (const raw of text.split('\n')) {
    const line = raw.trim()
    if (!line || line.startsWith('#')) continue
    const at = line.indexOf(':')
    if (at < 0) continue
    const key = line.slice(0, at).trim()
    const value = line.slice(at + 1).trim()
    if (key === 'method') out.method = value.toUpperCase()
    else if (key === 'path') out.path = value
    else if (key === 'enabled') out.enabled = value === 'true' || value === '1'
    else if (key === 'order') out.order = Number.parseInt(value, 10) || 0
  }
  if (!out.path) throw new Error('声明里 path 不能为空')
  return out
}

/** 新建交易时的脚本文本骨架。 */
export const SCRIPT_SKELETON = [
  'void execute(request, response) {',
  "    // request 里可取参数；response.status(码).body('响应体') 回包",
  "    response.status(200).body('{\"code\":0}')",
  '}',
  '',
].join('\n')

/**
 * **运行时线**的说明（工具条上「运行时」两个字的 ⓘ 悬停）。
 *
 * <p>原先四个按钮并排（部署·停止·下发·打包），看不出各自管什么。实际它们是**两条线**：
 * 这一组改**运行时**，下一组改**交易内容**——生命周期不同，故分开摆。</p>
 */
export const RUNTIME_LINE_HINT =
  '运行时：**启动**＝把这个挡板在目标机上拉起来（装上运行时包并跑起来）；'
  + '**停止**＝把它停掉。'
  + '**只有换了运行时包（jar）才需要这两个**——改了交易规则不用重启，用「生效到目标机」就行。'

/** **交易线**的说明（工具条上「交易」两个字的 ⓘ 悬停）。 */
export const TXN_LINE_HINT =
  '交易：**导出交易组**＝把规则生成为一个 zip（**只在本机生成**，可用于备份 / 人工投放）；'
  + '**生效到目标机**＝把它投到目标机，运行时 5s 内热加载生效——改了规则后用这个。'
/**
 * 新建 lua 交易时的**脚本文本骨架**（S-182 P1，40 册 §六）：声明式三板斧的 lua 对应——
 * status（ngx.status）/ body（ngx.say）/ delay（ngx.sleep，秒）。
 */
export const LUA_SKELETON = [
  '-- OpenResty 交易脚本（Lua）：对应声明式三板斧 status / body / delay',
  '-- 平台不执行脚本，只透传给 OpenResty（content_by_lua_file，文件名 = 交易名）',
  'ngx.status = 200                                   -- status：响应码',
  "ngx.header.content_type = 'application/json'",
  'ngx.say(\'{"code":0,"msg":"ok"}\')               -- body：响应体',
  '-- ngx.sleep(0.5)                                  -- delay：延时（秒；500ms 写 0.5）',
  '',
].join('\n')

/**
 * nginx.conf **首次打开的骨架预填**（S-182 P1，40 册 §六）：是**编辑器初始文本**不是平台生成配置——
 * 保存才算数，打包要求已保存（§四）。含 lua_package_path 与示例 location。
 */
export const NGINX_SKELETON = [
  '# nginx.conf（实例级，每实例一份）——首次打开的骨架预填，保存后才算数、打包要求已保存',
  'worker_processes  1;',
  'error_log  logs/error.log warn;',
  '',
  'events {',
  '    worker_connections  1024;',
  '}',
  '',
  'http {',
  '    # lua 脚本目录（容器内挂载点：/usr/local/openresty/nginx/lua，见运行时 param_defaults 的 luaDir）',
  "    lua_package_path  '/usr/local/openresty/nginx/lua/?.lua;;';",
  '',
  '    server {',
  '        listen  80;    # 容器内端口（宿主映射端口在实例表单）',
  '',
  '        # 示例：把一笔交易挂上来（lua 文件名 = 交易名，改了交易名记得同步）',
  '        location /api/demo {',
  '            content_by_lua_file  lua/交易demo.lua;',
  '        }',
  '    }',
  '}',
  '',
].join('\n')

/** 交易名 sanitize（与后端 MockTxnPackage.sanitize 同一白名单：字母数字下划线连字符与中日韩）。 */
function sanitizeTxnName(name: string): string {
  const text = name.replace(/[^\p{L}\p{N}_-]+/gu, '_')
  return text || 'txn'
}

/**
 * 渲染脚本文件名（S-182 P1，40 册 §3.1）：{txn} 占位符按交易名落——
 * **IDE 标签与打包落盘同一规则渲染**（所见即所发）。无占位符 = 每交易同名（disguiser 的 main.groovy），原样返回。
 */
export function scriptFileName(pattern: string, txnName: string): string {
  if (!pattern.includes('{txn}')) return pattern
  return pattern.replace(/\{txn\}/g, sanitizeTxnName(txnName))
}

/** Monaco 语言的展示名：nginx 用 ini 近似着色（Monaco 无 nginx 语言，如实标注，40 册 §六）。 */
export function languageLabel(language: string): string {
  return language === 'ini' ? 'ini（nginx 近似）' : language
}



/**
 * 保存载荷构建（S-98b W2 抽取）：虚拟文件文本 → 规则更新载荷。
 * script 文件 → scriptMode:1 + 全文；meta 文件 → parseMeta 解析回写声明字段。
 * saveActive 与 WorkbenchAdapter.writeFile 共用——「所见即所发」的单一实现。
 */
export function buildSavePayload(rule: MockRuleRow, kind: 'meta' | 'script', text: string): Record<string, unknown> {
  const payload: Record<string, unknown> = {
    name: rule.name, method: rule.method, path: rule.path,
    respStatus: rule.respStatus, respHeaders: rule.respHeaders,
    respBody: rule.respBody, delayMs: rule.delayMs,
    enabled: rule.enabled === 1, orderIndex: rule.orderIndex,
    scriptMode: rule.scriptMode ?? 0, scriptBody: rule.scriptBody ?? '',
  }
  if (kind === 'script') {
    payload.scriptMode = 1
    payload.scriptBody = text
  } else {
    Object.assign(payload, parseMeta(text))
    if (payload.enabled !== undefined) payload.enabled = Boolean(payload.enabled)
    if (payload.order !== undefined) payload.orderIndex = payload.order
    delete payload.order
  }
  return payload
}