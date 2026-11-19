import { Alert, Card, Space, Tabs } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import EntityListBlock, { type EntityListSpec } from '../blocks/EntityListBlock'
import { entityDef } from '../entities'

/**
 * **页面渲染器**（S-232 P4/P5）：读页面配置 → 按版面摆块。
 *
 * <p><b>配置决定结构，代码决定内容</b>——这是本项的核心口径（与 S-58 的「布局＝数据」同一条线，
 * 只是从**外壳**向**页内**延伸）。</p>
 *
 * <p><b>通用版面**（Layout Templates）**：可复用的版面骨架，
 * 页内布局不必每页各写一遍：</p>
 * <ul>
 *   <li>{@code single} —— 单栏（一个块占满）；</li>
 *   <li>{@code split} —— 左右分栏（可调宽）；</li>
 *   <li>{@code master-detail} —— 主从三段（列表 / 列表 / 详情）；</li>
 *   <li>{@code tabs} —— 页签；</li>
 *   <li>{@code list} —— 工具条 + 表格（最常用）。</li>
 * </ul>
 *
 * <p><b>块缺失时的行为</b>：给**明确提示**（「块 X 未随本次构建打包」），**不白屏**——
 * 与页面路由缺失时的处理同一条纪律。</p>
 */

/** 一个块在版面里的摆放。 */
export interface BlockSlot {
  /** 槽位名（版面内的位置，如 'master' / 'detail' / 'tabs'） */
  slot?: string
  /** 块 key（引用插件清单里声明的块） */
  block: string
  /** 块自己的配置（如实体名与列） */
  props?: Record<string, unknown>
  /** 页签标题（tabs 版面用） */
  title?: string
}

/** 页面版面配置。 */
export interface PageLayout {
  /** 版面类型 */
  type?: 'single' | 'split' | 'master-detail' | 'tabs' | 'list'
  /** 摆的块 */
  blocks: BlockSlot[]
  /** 分栏宽度（split / master-detail 用） */
  split?: number
}

/** 一页的配置（后端下发 / 存库）。 */
export interface PageSpec {
  /** 路由路径（哪一页） */
  route: string
  /** 页面标题 */
  title?: string
  /** 版面 */
  layout: PageLayout
}

/**
 * 渲染一页：按版面把块摆出来。
 *
 * @param spec 页面配置
 * @param props 注入给块的页面能力（http / 权限等）
 */
export default function PageRenderer({
  spec, http, user,
}: {
  spec: PageSpec
  http: PluginPageProps['http']
  user?: PluginPageProps['user']
}) {
  const layout = spec.layout ?? { blocks: [] }
  const blocks = layout.blocks ?? []

  if (blocks.length === 0) {
    return (
      <Card size="small">
        <Alert type="info" showIcon message="这个页面还没有配置版面"
          description="页面由配置组装——给这一页配上「摆哪些块、怎么摆」即可。" />
      </Card>
    )
  }

  const renderBlock = (slot: BlockSlot, key: string) => {
    // **块的形态**：目前只落地「实体列表」这一种通用块；
    // 其余（表单 / 详情 / 图表 / 树…）在 P4 后续补。
    const props = slot.props ?? {}
    if (props.entity) {
      const def = entityDef(String(props.entity))
      if (!def) {
        return (
          <Alert key={key} type="warning" showIcon
            message={`实体「${props.entity}」未登记`}
            description="该实体不在宿主的实体注册表里——页面配置引用的实体名要有对应定义。" />
        )
      }
      const listSpec: EntityListSpec = {
        entity: def.name,
        path: def.path,
        columns: (props.columns as EntityListSpec['columns']) ?? def.columns,
        filters: props.filters as Record<string, string> | undefined,
        title: (props.title as string | undefined) ?? def.label ?? def.name,
        searchable: props.searchable as boolean | undefined,
      }
      return <EntityListBlock key={key} spec={listSpec} http={http} user={user} />
    }
    return (
      <Alert key={key} type="warning" showIcon
        message={`块「${slot.block}」暂不支持`}
        description="目前只落地了「实体列表」这一种通用块；其余形态在后续期补齐。" />
    )
  }

  if (layout.type === 'tabs') {
    const items = blocks.map((slot, index) => ({
      key: slot.slot ?? String(index),
      label: slot.title ?? slot.block,
      children: renderBlock(slot, slot.slot ?? String(index)),
    }))
    return <Tabs items={items} />
  }

  if (layout.type === 'split' || layout.type === 'master-detail') {
    const master = blocks.filter((slot) => slot.slot === 'master')
    const detail = blocks.filter((slot) => slot.slot !== 'master')
    return (
      <Space orientation="vertical" size={12} style={{ display: 'flex', width: '100%' }}>
        <div style={{ display: 'flex', gap: 12, alignItems: 'flex-start', width: '100%' }}>
          <div style={{ flex: layout.split ?? 1, minWidth: 0 }}>
            {master.map((slot, i) => renderBlock(slot, slot.slot ?? String(i)))}
          </div>
          <div style={{ flex: 1, minWidth: 0 }}>
            {detail.map((slot, i) => renderBlock(slot, slot.slot ?? String(i)))}
          </div>
        </div>
      </Space>
    )
  }

  // single / list：竖排（list 版面是「工具条 + 表格」，目前与 single 同形）
  return (
    <Space orientation="vertical" size={12} style={{ display: 'flex', width: '100%' }}>
      {blocks.map((slot, index) => renderBlock(slot, slot.slot ?? String(index)))}
    </Space>
  )
}

/** 页面配置的标题（没配就用路由路径）。 */
export function pageTitle(spec: PageSpec): string {
  return spec.title ?? spec.route
}

/** 页面配置里的块数量（诊断用）。 */
export function blockCount(spec: PageSpec): number {
  return spec.layout?.blocks?.length ?? 0
}

/** 页面配置里引用了哪些块（诊断用）。 */
export function referencedBlocks(spec: PageSpec): string[] {
  return (spec.layout?.blocks ?? []).map((slot) => slot.block)
}

/** 版面类型的中文名（诊断 / 设计器用）。 */
export function layoutLabel(type: string | undefined): string {
  switch (type) {
    case 'single': return '单栏'
    case 'split': return '左右分栏'
    case 'master-detail': return '主从三段'
    case 'tabs': return '页签'
    case 'list': return '列表'
    default: return '单栏（默认）'
  }
}
