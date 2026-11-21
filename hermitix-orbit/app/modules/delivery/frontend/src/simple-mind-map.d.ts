/**
 * `simple-mind-map` 没有自带类型声明，这里给最小声明（只声明我们用到的部分）。
 * 该库是纯 JS 的思维导图实现，用 `new MindMap({el, data})` 初始化、监听 `data_change` 拿最新数据。
 */
declare module 'simple-mind-map' {
  export interface MindMapOptions {
    el: HTMLElement
    data?: unknown
    readonly?: boolean
    theme?: string
    [key: string]: unknown
  }
  export default class MindMap {
    constructor(options: MindMapOptions)
    on(event: string, handler: (...args: unknown[]) => void): void
    getData(withConfig?: boolean): unknown
    setData(data: unknown): void
    destroy(): void
  }
}

declare module 'simple-mind-map/dist/simpleMindMap.esm.css'
