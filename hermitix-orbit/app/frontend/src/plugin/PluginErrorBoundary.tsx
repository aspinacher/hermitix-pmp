import { Component, type ErrorInfo, type ReactNode } from 'react'
import { Button, Result } from 'antd'

interface Props {
  /** 出错时展示的插件名 */
  label: string
  children: ReactNode
}

interface State {
  error?: Error
}

/**
 * 插件页面错误边界。
 *
 * <p>一个插件页面渲染崩溃**不能拖垮整个宿主**——所以每条插件路由都单独包一层，
 * 失败时只把这一块替换成提示，侧边栏与其它页面照常可用。</p>
 *
 * <p>**不显示 TID**：TID 只由后端生成，渲染崩溃发生在客户端、没有服务端请求，给不出真正可检索的
 * TID（自造一个只会误导）。出错详情（含 componentStack）打到控制台，供贴给开发排查。</p>
 */
export class PluginErrorBoundary extends Component<Props, State> {
  state: State = {}

  static getDerivedStateFromError(error: Error): State {
    return { error }
  }

  componentDidCatch(error: Error, info: ErrorInfo): void {
    console.error(`[plugin:${this.props.label}] 渲染失败`, error, info.componentStack)
  }

  render(): ReactNode {
    if (this.state.error) {
      return (
        <Result
          status="error"
          title={`「${this.props.label}」页面出错`}
          subTitle={
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              <span>{this.state.error.message}</span>
              <span style={{ fontSize: 12, opacity: 0.65 }}>详细信息见浏览器控制台（F12 → Console）</span>
            </div>
          }
          extra={
            <Button type="primary" onClick={() => this.setState({ error: undefined })}>
              重试
            </Button>
          }
        />
      )
    }
    return this.props.children
  }
}
