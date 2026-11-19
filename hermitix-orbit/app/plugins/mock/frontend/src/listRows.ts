/**
 * **列表响应的取法**（S-225）——兼容两种形状。
 *
 * <p><b>为什么需要</b>：平台里**列表接口的形状不统一**——有的回裸数组（`data` 直接是行数组），
 * 有的回 `{list, total}`。挡板实例列表 S-225 起改成分页（`{list,total}`），
 * 而挡板**规则**列表仍是裸数组（一个实例的交易数有限，没加分页）。
 * 调用方若硬编码一种形状，换一个就崩（实测踩到：ClassCastException）。</p>
 *
 * <p><b>取法**：先看 {@code data} 是不是数组——是就当裸数组；不是就读
 * {@code data.list}。两种都认，取不到就回空数组（不抛）。</p>
 */
export interface PagedResponse<T> {
  list?: T[]
  total?: number
}

/**
 * 从列表响应里取出行数组（两种形状都认）。
 *
 * @param data 响应的 `data` 部分
 */
export function listRows<T>(data: unknown): T[] {
  if (Array.isArray(data)) {
    return data as T[]
  }
  if (data && typeof data === 'object') {
    const list = (data as PagedResponse<T>).list
    if (Array.isArray(list)) {
      return list
    }
  }
  return []
}

/**
 * 从列表响应里取总数（裸数组时取长度）。
 *
 * @param data 响应的 `data` 部分
 */
export function listTotal(data: unknown): number {
  if (Array.isArray(data)) {
    return data.length
  }
  if (data && typeof data === 'object') {
    const total = (data as PagedResponse<unknown>).total
    if (typeof total === 'number') {
      return total
    }
  }
  return 0
}
