/**
 * 分页接口的**取全**辅助。
 *
 * <p><b>为什么需要</b>：服务端把每页 `pageSize` **硬钳到 100**（见 `ScriptContext.getPageSize`）。
 * 任何「一次取全」的写法若只发 `pageSize: 200 / 500`，实际只拿到 **100 行**，且毫无提示——
 * 多出来的**静默丢失**（选人下拉少选项、甘特图少工作包，界面看不出差错）。凡需全量的场合一律
 * 经此**逐页取**，别再用一个大 `pageSize` 假装「全部」。</p>
 *
 * <p>容错：接口回 `{list,total}` 或裸数组都认；某页返回空即停（防 `total` 与实际不符时打转），
 * 另设页数上限兜底。</p>
 */

/** 服务端每页上限（对齐 `ScriptContext.getPageSize` 的 cap）。改那里要同步这里。 */
export const SERVER_PAGE_MAX = 100

/** 取全的页数上限：100 页 × 100 条 = 10000 行，够任一选项 / 甘特场景，且防死循环。 */
const MAX_PAGES = 100

/** `http.get` 的最小契约——只用到 get，避免依赖宿主内部实现。 */
interface PagedHttp {
  get<R>(url: string, params?: Record<string, unknown>): Promise<R>
}

type Paged<T> = { list?: T[]; total?: number } | T[]

/**
 * 逐页取满：按 {@link SERVER_PAGE_MAX} 翻页，直到收齐 `total`（或某页为空 / 触到页数上限）。
 *
 * @param http   页面拿到的 http 访问器
 * @param url    分页接口地址
 * @param params 除 `pageNum` / `pageSize` 外的查询参数
 */
export async function fetchAll<T>(
  http: PagedHttp,
  url: string,
  params: Record<string, unknown> = {},
): Promise<T[]> {
  const rows: T[] = []
  for (let pageNum = 1; pageNum <= MAX_PAGES; pageNum++) {
    const page = await http.get<Paged<T>>(url, { ...params, pageNum, pageSize: SERVER_PAGE_MAX })
    const list = Array.isArray(page) ? page : (page?.list ?? [])
    rows.push(...list)
    const total = Array.isArray(page) ? list.length : (page?.total ?? list.length)
    if (list.length === 0 || rows.length >= total) {
      break
    }
  }
  return rows
}
