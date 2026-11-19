import { Typography } from 'antd'
import { useNavigate } from 'react-router-dom'
import type { Branding } from '../api/types'

/**
 * **品牌区**（点击回首页）——位置由方案 `theme.brandInHeader` 决定：顶栏（缺省）或左栏顶部。
 *
 * <p>从 {@code AppLayout} 拆出（2026-11-09）：品牌区是**一个独立的小件**，
 * 与外壳的其余部分（菜单解析、标签页、密度样式）无关，混在一起会让两边都超行数上限。</p>
 */
export default function BrandMark({ branding }: { branding: Branding }) {
  const navigate = useNavigate()
  return (
    <div
      onClick={() => navigate('/')}
      title="返回首页"
      style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 600, flexShrink: 0, cursor: 'pointer' }}
    >
      {branding.logo && (
        <img src={branding.logo} alt="logo" style={{ height: 26, maxWidth: 42, objectFit: 'contain' }} />
      )}
      <Typography.Text style={{ fontSize: 15 }}>{branding.name}</Typography.Text>
    </div>
  )
}
