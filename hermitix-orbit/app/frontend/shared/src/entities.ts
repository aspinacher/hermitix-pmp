import type { EntityDef } from './blocks/EntityListBlock'

/**
 * **实体注册表**（S-232 P4）——「通用块」的另一半。
 *
 * <p><b>实体 = 一个可复用的数据对象</b>（制品、挡板实例、缺陷、用例…）。
 * 注册表把「实体名」映射到「**取数路径 + 默认列**」——于是页面配置只需说
 * 「这个版面摆一个 {@code artifact} 实体列表、显示这几列」，**不用写代码、不碰数据访问**。</p>
 *
 * <p><b>为什么注册表在宿主侧</b>：取数路径与列是**数据契约**，而配置引用的是**实体名**——
 * 实体名稳定（改路径不影响配置），配置里不出现裸 URL（不因路径调整而全量重配）。
 * 这与「SQL key 一处定义」是同一条纪律。</p>
 *
 * <p><b>插件怎么加实体</b>：在插件清单里声明块时给 {@code entity: 'xxx'}，
 * 并把该实体的定义登记到这里（或后续改为由插件清单的 {@code entities[]} 段下发）。
 * <b>当前是宿主集中登记</b>——插件侧下发实体定义是 P4 的后续（需要后端一并下发）。</p>
 */

/** 实体注册表（实体名 → 定义）。 */
export const ENTITIES: Record<string, EntityDef> = {
  artifact: {
    name: 'artifact',
    label: '制品',
    path: '/api/v1/artifacts',
    columns: [
      { title: '名称', field: 'name', minWidth: 200 },
      { title: '分类', field: 'category', width: 120, type: 'tag' },
      { title: '版本', field: 'version', width: 120 },
      { title: '大小', field: 'sizeBytes', width: 110, type: 'number' },
      { title: '说明', field: 'description', minWidth: 160 },
      { title: '上传人', field: 'uploader', width: 110 },
    ],
  },
}

/** 取实体定义；取不到返回 null（调用方给明确提示，不白屏）。 */
export function entityDef(name: string): EntityDef | null {
  return ENTITIES[name] ?? null
}
