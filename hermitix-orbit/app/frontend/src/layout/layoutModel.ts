import type { LayoutCatalogItem, LayoutItem, LayoutPayload } from '../api/types'
import { collectKeys } from './layoutEditor'
import { LEFT_GROUPS } from './menuModel'

/**
 * **布局方案的解析与解析后的模型**（S-58）。
 *
 * <p>外壳与布局设计器**共用这一套解析**（09 §二「画布用与线上同一套渲染器」）——
 * 设计器里看到的排布，就是线上生效的排布。</p>
 *
 * <p><b>容错口径</b>（09 §七.2）：方案里引用了已删除 / 未安装的菜单 → <b>跳过该条</b>并告警，
 * 不整体崩。编排里引用到无权菜单的条目同样跳过（编排≠授权）。</p>
 */

/** 解析后的条目：路径与图标都已从 catalog 补齐，可直接渲染 */
export interface ResolvedItem {
  key: string
  label: string
  icon?: string
  /** 目标路径（菜单项才有） */
  path?: string
  /** 类型节点绑定的工作类型（点它切工作空间第三维） */
  type?: string
  /** 宿主内置元素（工作空间切换器 / 搜索），不是菜单 */
  builtin?: boolean
  children?: ResolvedItem[]
}

/** 解析后的一组（左侧栏分组） */
export interface ResolvedGroup {
  title: string
  items: ResolvedItem[]
}

/** 解析后的完整布局：外壳直接按它渲染 */
export interface ResolvedLayout {
  /** 形态：sider-only（双栏）/ top+sider（类型工作台）/ top+portal / … */
  kind: string
  /** 首页形态：dashboard（仪表盘）/ portal（门户卡片） */
  home?: string
  /** 顶栏条目 */
  top: ResolvedItem[]
  /** 左栏 */
  sider: {
    width: number
    collapsible: boolean
    /** 初始是否收起（用户本机没选过折叠态时生效） */
    defaultCollapsed: boolean
    tree: boolean
    groups: ResolvedGroup[]
  }
  /** ⌘K 命令面板 */
  command: boolean
  /** IDE 式标签页 */
  tabs: boolean
  /** 界面密度：comfortable（默认）/ compact（更紧凑的菜单行高） */
  density: string
  /** 折叠左栏时，鼠标悬停临时展开 */
  hoverPeek: boolean
  /** 工作空间切换器形态（S-45）：compact（折叠按钮+悬停展开，默认）/ inline（三下拉常驻顶栏） */
  workspaceSwitcher: string
  /** 首日引导（S-46）：full-menu（全量左栏，默认）/ guided（首日只亮核心组——由左栏 items 的 visible 承担，键留档） */
  firstDayGuide: string
  /** 分栏视图（**预留**：外壳暂未实现） */
  splitView: boolean
  /** 品牌位置：true＝顶栏（默认）/ false＝左栏顶部 */
  brandInHeader: boolean
}

/** 解析告警（设计器页可展示「跳过了哪些条目」——不静默丢东西） */
export interface ResolveWarning {
  key: string
  reason: string
}

/** 解析结果：布局 + 告警 */
export interface ResolveResult {
  layout: ResolvedLayout
  warnings: ResolveWarning[]
}

/** 解析编排 JSON 字符串；坏了就当空编排（壳不至于崩）。 */
export function parsePayload(payload: string | undefined | null): LayoutPayload {
  if (!payload) {
    return {}
  }
  try {
    const parsed = JSON.parse(payload) as LayoutPayload
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch {
    return {}
  }
}

/**
 * 解析编排：按 catalog 补齐路径与图标，跳过**不存在或无权**的条目。
 *
 * @param payload    编排内容（已解析）
 * @param catalog    可编排的菜单清单（后端已按权限过滤）
 * @param workType   当前工作类型（「当前类型」宏组按它展开；缺省时展开为空）
 */
export function resolveLayout(payload: LayoutPayload, catalog: LayoutCatalogItem[], workType?: string | null): ResolveResult {
  const warnings: ResolveWarning[] = []
  const byKey = new Map(catalog.map((item) => [item.key, item]))

  /**
   * 「当前类型」宏组（S-80）：展开为**归属当前工作类型**的页面集——
   * 依据是 catalog 项的 `workTypes`（插件清单声明），不由前端写死。
   * 类型不再在左栏摆 8 个节点（那是与右上角切换器重复的第二入口）。
   *
   * <p>编排里**已摆**的 key 不进宏展开（如在「测试支撑」组里的「测试记录」）——
   * 否则同一入口在宏组与固定组各出现一次，左栏出现重复项。</p>
   */
  // T-10b：「当前类型」的**四段映射**（用例 → 计划 → 执行 → 结果，全类型同构；01 三方案 §A）。
  // 段的归属按 catalog key 判：计划含 plan、执行=executor、结果=report，其余归「用例」；
  // 看板不入四段（同构骨架之外），排在段后。段内保持 catalog order。
  const segmentOf = (key: string): number => {
    if (/(^|[:.])plan/.test(key)) return 2
    if (key === 'executor' || /execut/.test(key)) return 3
    if (key === 'report') return 4
    if (/board/.test(key)) return 5
    return 1
  }
  const SEGMENT_LABELS: Record<number, string> = { 1: '用例', 2: '计划', 3: '执行', 4: '结果' }
  const itemsOfCurrentType = (): ResolvedItem[] => {
    if (!workType) {
      return []
    }
    const already = collectKeys(payload)
    const entries = catalog
      .filter((entry) => (entry.workTypes ?? []).includes(workType)
        && entry.path && !entry.path.includes(':') && !already.has(entry.key))
      .sort((a, b) => (a.order ?? 999) - (b.order ?? 999))
    const toItem = (entry: LayoutCatalogItem): ResolvedItem => ({
      key: entry.key,
      label: entry.label,
      icon: entry.icon,
      path: entry.path,
      type: workType,
    })
    // 单页类型（chaos / precise / replay 这类）：无段可言，直接单页（「无则单页」）
    if (entries.length <= 1) {
      return entries.map(toItem)
    }
    // 多页类型：按四段归并（「有则分段」）——段内只有一页时**不套子菜单**，直接给页面项
    //（避免「计划」段下只有一个「测试计划」还要展开一层）；段序固定 用例→计划→执行→结果，看板殿后
    const bySegment = new Map<number, LayoutCatalogItem[]>()
    for (const entry of entries) {
      const seg = segmentOf(entry.key)
      if (!bySegment.has(seg)) bySegment.set(seg, [])
      bySegment.get(seg)!.push(entry)
    }
    const result: ResolvedItem[] = []
    for (const seg of [...bySegment.keys()].sort((a, b) => a - b)) {
      const items = (bySegment.get(seg) ?? []).map(toItem)
      const label = SEGMENT_LABELS[seg]
      if (label && items.length >= 2) {
        result.push({ key: 'seg:' + seg, label, children: items })
      } else {
        result.push(...items)
      }
    }
    return result
  }

  const resolveItems = (items: LayoutItem[] | undefined): ResolvedItem[] => {
    const result: ResolvedItem[] = []
    ;(items ?? []).forEach((item) => {
      if (!item || !item.key) {
        return
      }
      if (item.hidden) {
        return
      }
      // 「只在某些工作类型下出现」（S-141）：顶栏的类型页面组随右上角切换器显隐；
      // 未选工作类型（workType 为空）时这类条目**不出现**——避免在「无工作空间」时露出一半菜单
      if (item.workTypes && item.workTypes.length > 0
        && !(workType && item.workTypes.includes(workType))) {
        return
      }
      const children = resolveItems(item.children)
      // 「当前类型」宏（S-80）：**先于** type:xxx 分支判定（它同样以 type: 开头）——
      // 编排里放一个宏节点，渲染时展开为当前工作类型的页面集（随右上角切换器联动）
      if (item.key === 'type:current') {
        result.push(...itemsOfCurrentType())
        return
      }
      // 宿主内置元素（工作空间切换器 / 搜索）：不查 catalog
      if (item.builtin) {
        result.push({
          key: item.key,
          label: item.label ?? item.key,
          icon: item.icon,
          builtin: true,
        })
        return
      }
      const entry = byKey.get(item.key)
      // 类型节点（type:xxx）：不是菜单，但在 catalog 里有登记（宿主入口资源文件），
      // 故仍可从 catalog 补齐文案 / 图标 / **落点路径**（切类型后进入该类型的首个页面）
      if (item.key.startsWith('type:')) {
        if (children.length === 0 && !item.type) {
          return
        }
        result.push({
          key: item.key,
          label: item.label ?? entry?.label ?? item.key.slice('type:'.length),
          icon: item.icon ?? entry?.icon,
          path: item.target ?? entry?.path,
          type: item.type ?? item.key.slice('type:'.length),
          // 子项**继承父类型**：类型树里的「用例 / 场景 / 脚本」都是该类型的入口，
          // 点它要切到该工作类型。不继承的话点子项只跳页不切类型 →
          // 页面按上一个类型取数据，看到的是空列表。
          children: children.length > 0
            ? children.map((child) => ({ ...child, type: child.type ?? item.type ?? item.key.slice('type:'.length) }))
            : undefined,
        })
        return
      }
      if (!entry) {
        // 引用了平台上不存在的入口（插件被卸载 / 菜单被删）——跳过并告警（09 §七.2）
        warnings.push({ key: item.key, reason: '平台上没有这个入口（插件未安装或菜单已移除）' })
        return
      }
      result.push({
        key: item.key,
        label: item.label ?? entry.label,
        icon: item.icon ?? entry.icon,
        path: item.target ?? entry.path,
        children: children.length > 0 ? children : undefined,
      })
    })
    return result
  }

  const regions = payload.regions ?? {}
  const layout: ResolvedLayout = {
    kind: payload.kind ?? 'top+sider',
    home: payload.home,
    top: resolveItems(regions.top?.items),
    sider: {
      width: regions.sider?.width ?? 220,
      collapsible: regions.sider?.collapsible ?? true,
      defaultCollapsed: regions.sider?.defaultCollapsed ?? false,
      tree: regions.sider?.tree ?? false,
      groups: (regions.sider?.groups ?? []).map((group) => ({
        title: group.title,
        items: resolveItems(group.items),
      })).filter((group) => group.items.length > 0),
    },
    command: regions.command?.enabled ?? true,
    tabs: regions.tabs?.enabled ?? false,
    // 交互与主题：外壳据此渲染（此前解析器丢弃了它们——设计器里调了「没反应」的根因）
    density: payload.interactions?.density ?? 'comfortable',
    hoverPeek: payload.interactions?.hoverPeek ?? false,
    splitView: payload.interactions?.splitView ?? false,
    workspaceSwitcher: payload.interactions?.workspaceSwitcher ?? 'compact',
    firstDayGuide: payload.interactions?.firstDayGuide ?? 'full-menu',
    brandInHeader: payload.theme?.brandInHeader ?? true,
  }
  return { layout, warnings }
}

/**
 * 在解析后的布局里**递归**找一个条目（按 key）。
 *
 * <p>为什么要递归：左栏可以是**树**（方案 4 的类型▸分段），条目在嵌套的 children 里。
 * 只查顶层会漏掉树里的条目——点它就没反应。</p>
 */
export function findItem(items: ResolvedItem[], key: string): ResolvedItem | undefined {
  for (const item of items) {
    if (item.key === key) {
      return item
    }
    if (item.children) {
      const hit = findItem(item.children, key)
      if (hit) {
        return hit
      }
    }
  }
  return undefined
}

/**
 * **清单驱动的默认编排**（现状行为）：没有方案时的回落档（09 §七.3）。
 *
 * <p>由既有的常量（{@link LEFT_GROUPS}）转成同一套编排形状——
 * 这样外壳只有**一条渲染路径**，不必为「有没有方案」写两套。</p>
 */
export function legacyPayload(): LayoutPayload {
  return {
    kind: 'top+sider',
    regions: {
      top: {
        // 顶栏不再摆 8 个工作类型（S-80 二轮·用户裁决：与右上角「工作类型」下拉重复——
        // 类型只在右上角切换，顶栏只留「概览」直达首页）
        items: [{ key: '/', label: '概览', order: 10 }],
      },
      sider: {
        width: 188,
        collapsible: true,
        groups: [
          // 「当前类型」＝宏组：展开为当前工作类型的页面集（S-80——类型只由右上角切换器呈现，
          // 左栏不再摆 8 类型树；这里的条目随右上角的当前类型联动）
          { title: '当前类型', items: [{ key: 'type:current', label: '当前类型', order: 0 }] },
          ...LEFT_GROUPS.map((group) => ({
            title: group.title,
            items: group.keys.map((spec, index) => ({
              key: spec.key,
              label: spec.label,
              order: (index + 1) * 10,
            })),
          })),
          { title: '平台管理', items: [{ key: 'settings', label: '系统设置', order: 10 }] },
        ],
      },
      command: { enabled: true },
      tabs: { enabled: false },
    },
    interactions: { density: 'comfortable' },
  }
}
