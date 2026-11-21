import { Suspense, lazy, useMemo } from 'react'
import { Input, Spin, Typography } from 'antd'
import type { DocEditorProps } from '../docTypes'

/**
 * 问卷调查编辑器：左边写问卷定义（survey-core 的 JSON：`{ title, elements: [...] }`），
 * 右边是实时预览（用 survey-react-ui 渲染成可填写的问卷）。只读时只显示问卷。
 *
 * <p>survey 的两个包都不小，**按需加载**（只在打开「问卷调查」类文档时才下载这块 chunk）。</p>
 */
const FALLBACK = { elements: [{ type: 'text', name: 'q1', title: '第一题' }] }

const SurveyPreview = lazy(async () => {
  const [{ Model }, { Survey }] = await Promise.all([
    import('survey-core'),
    import('survey-react-ui'),
    import('survey-core/survey-core.min.css'),
  ])
  function Preview({ value }: { value: string }) {
    const model = useMemo(() => {
      try {
        return new Model(JSON.parse(value || '') || FALLBACK)
      } catch {
        return new Model(FALLBACK)
      }
    }, [value])
    return <Survey model={model} />
  }
  return { default: Preview }
})

export default function SurveyEditor({ value, onChange, readOnly }: DocEditorProps) {
  const preview = (
    <Suspense fallback={<Spin style={{ display: 'block', marginTop: 40 }} />}>
      <SurveyPreview value={value} />
    </Suspense>
  )
  if (readOnly) {
    return preview
  }
  return (
    <div style={{ display: 'flex', gap: 12, height: '100%', minHeight: 0 }}>
      <div style={{ width: '46%', display: 'flex', flexDirection: 'column' }}>
        <Typography.Text type="secondary" style={{ fontSize: 12, marginBottom: 6 }}>
          问卷定义（survey JSON）：题目、题型、选项都写在这里
        </Typography.Text>
        <Input.TextArea
          value={value}
          onChange={(event) => onChange(event.target.value)}
          spellCheck={false}
          style={{ flex: 1, fontFamily: 'monospace', fontSize: 13, resize: 'none' }}
        />
      </div>
      <div style={{ flex: 1, overflow: 'auto', border: '1px solid #f0f0f0', borderRadius: 8, padding: 12 }}>
        {preview}
      </div>
    </div>
  )
}
