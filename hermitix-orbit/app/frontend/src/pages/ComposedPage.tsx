import { useMemo } from 'react'
import { Card, Typography } from 'antd'
import { PageRenderer, type PageSpec } from '@hermitix-orbit/plugin-ui'
import { http } from '../api/http'

/**
 * **页面组装示例页**（S-232 P4）——证明「配置 → 版面 → 块」这条链**真的通**。
 *
 * <p><b>它是什么</b>：一个**完全由配置描述**的页面——这一页里**没有一行版面相关的代码**，
 * 只有「读配置 → 交给渲染器」。</p>
 *
 * <p><b>为什么要有它</b>：块模型最难的不是写渲染器，而是**证明配置真的能组装出页面**。
 * 有了这个页面，后面每个域都能照着它把「整页组件」换成「配置 + 块」。</p>
 *
 * <p><b>页面的配置从哪来</b>：本例把配置写在代码里当**示例**（真实形态是存库、由设计器编辑）。
 * 换掉它只需要换配置来源——渲染器不变。</p>
 *
 * <p><b>为什么用裸 {@code http}</b>：宿主自己的页面不经 {@code PluginPage} 注入
 * （那是给插件页面的），直接用宿主访问器即可（同 {@code Topology} 等页）。</p>
 */
export default function ComposedPage() {
  // 示例配置：换成后端下发的页面配置即可（形状一样）
  const spec = useMemo<PageSpec>(() => ({
    route: '/composed',
    title: '组装示例',
    layout: {
      type: 'split',
      split: 2,
      blocks: [
        {
          slot: 'master',
          block: 'entity.artifact.list',
          props: {
            entity: 'artifact',
            title: '制品（实体列表块）',
            columns: [
              { title: '名称', field: 'name', minWidth: 180 },
              { title: '分类', field: 'category', width: 110, type: 'tag' },
              { title: '版本', field: 'version', width: 110 },
              { title: '大小', field: 'sizeBytes', width: 100, type: 'number' },
            ],
          },
        },
        {
          slot: 'detail',
          block: 'entity.artifact.list',
          props: {
            entity: 'artifact',
            title: '同一实体的另一种列（同一实体、不同列 ⇒ 配置差异）',
            columns: [
              { title: '上传人', field: 'uploader', width: 120 },
              { title: '说明', field: 'description', minWidth: 200 },
            ],
            searchable: false,
          },
        },
      ],
    },
  }), [])

  return (
    <Card size="small" title="页面组装示例" styles={{ body: { paddingTop: 12 } }}>
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        这一页的版面完全由配置描述：左边「实体列表」块、右边「同实体不同列」的块。
        配置换成后端下发后，渲染器不用改。
      </Typography.Paragraph>
      <PageRenderer spec={spec} http={http} />
    </Card>
  )
}
