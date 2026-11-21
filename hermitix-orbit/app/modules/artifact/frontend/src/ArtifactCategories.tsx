import { Badge, Button, Space, Typography } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import type { ArtifactCategory } from './ArtifactCategoryModal'

/**
 * **制品库的分类栏**（S-224）——左栏，制品的**第一层切分**。
 *
 * <p><b>为什么是左栏而不是下拉</b>：分类是制品的天然第一层切分，且
 * 「**新增分类**」与「看某类有哪些包」是同一页里最常见的一组动作——
 * 下拉方案（此前）里分类连个管理位都没有，分类一多下拉就长。</p>
 *
 * <p>每项带**制品计数**——不点进去就知道哪一类东西多。</p>
 */
export default function ArtifactCategories({
  categories, counts, selected, onSelect, onManage,
}: {
  /** 分类清单。 */
  categories: ArtifactCategory[]
  /** 分类 code → 制品数。 */
  counts: Record<string, number>
  /** 当前选中的分类 code（空 = 全部）。 */
  selected: string
  /** 选中某个分类。 */
  onSelect: (code: string) => void
  /** 打开「管理分类」。 */
  onManage: () => void
}) {
  const total = Object.values(counts).reduce((sum, n) => sum + n, 0)

  return (
    <div
      data-artifact-categories="1"
      style={{ width: 190, flexShrink: 0, padding: '8px 8px 8px 0' }}
    >
      <div style={{
        display: 'flex', alignItems: 'center', justifyContent: 'space-between',
        padding: '0 8px 6px',
      }}>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>分类</Typography.Text>
        <Button size="small" type="text" icon={<PlusOutlined />} onClick={onManage}
          aria-label="管理分类">管理</Button>
      </div>

      {/* 全部 */}
      <div
        role="button"
        tabIndex={0}
        onClick={() => onSelect('')}
        onKeyDown={(event) => { if (event.key === 'Enter') onSelect('') }}
        style={{
          display: 'flex', alignItems: 'center', justifyContent: 'space-between',
          padding: '6px 8px', borderRadius: 6, cursor: 'pointer', fontSize: 13,
          background: selected === '' ? 'rgba(22,119,255,0.12)' : 'transparent',
          fontWeight: selected === '' ? 600 : 400,
        }}
      >
        <span>全部</span>
        <Badge count={total} showZero color="#8c8c8c" />
      </div>

      {/* 各分类 */}
      {categories.map((category) => {
        const active = selected === category.code
        const count = counts[category.code] ?? 0
        return (
          <div
            key={category.id}
            role="button"
            tabIndex={0}
            onClick={() => onSelect(category.code)}
            onKeyDown={(event) => { if (event.key === 'Enter') onSelect(category.code) }}
            title={category.description}
            style={{
              display: 'flex', alignItems: 'center', justifyContent: 'space-between',
              padding: '6px 8px', borderRadius: 6, cursor: 'pointer', fontSize: 13,
              background: active ? 'rgba(22,119,255,0.12)' : 'transparent',
              fontWeight: active ? 600 : 400,
            }}
          >
            <Space size={4}>
              <span>{category.name}</span>
              {category.builtin === 1 && (
                <Typography.Text type="secondary" style={{ fontSize: 11 }}>内置</Typography.Text>
              )}
            </Space>
            <Badge count={count} showZero color="#8c8c8c" />
          </div>
        )
      })}
    </div>
  )
}
