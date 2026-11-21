import { Typography } from 'antd'
import type { ReactNode } from 'react'

/** 属性行的小标签：**控件上方一行小字**（S-146：别把控件裸堆进标题栏）。 */
export function FieldLabel({ children, hint }: { children: ReactNode; hint?: string }) {
  return (
    <Typography.Text type="secondary" title={hint}
      style={{ fontSize: 12, display: 'block', marginBottom: 2 }}>
      {children}
    </Typography.Text>
  )
}
