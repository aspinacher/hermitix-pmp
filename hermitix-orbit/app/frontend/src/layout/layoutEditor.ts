import type { LayoutGroup, LayoutItem, LayoutPayload } from '../api/types'

/**
 * **编排内容的纯操作**（布局设计器用）。
 *
 * <p>为什么独立成文件：编排的增删改移是**一串不可变的树操作**，混在页面组件里会让页面
 * 变成「操作 + 渲染」两件事挤在一起——改一处逻辑要在几百行 JSX 里找。
 * 这里给出**纯函数**（入参 → 新对象，不改原对象），页面只负责调它们并重渲染。</p>
 *
 * <p>所有操作都遵守一条规矩：**复制数组与对象，不就地改**。否则 React 的
 * {@code setState} 会因引用相同而不重渲染——改了却「界面没变」，是最难查的那类问题。</p>
 */

/** 深拷贝一个分组列表（改它之前先拷，避免就地改到旧状态）。 */
export function cloneGroups(groups: LayoutGroup[] | undefined): LayoutGroup[] {
  return (groups ?? []).map((group) => ({
    title: group.title,
    items: (group.items ?? []).map((item) => ({ ...item, children: item.children ? [...item.children] : undefined })),
  }))
}

/** 把分组列表装回编排内容（其余字段原样保留）。 */
export function withGroups(payload: LayoutPayload, groups: LayoutGroup[]): LayoutPayload {
  return {
    ...payload,
    regions: { ...payload.regions, sider: { ...(payload.regions?.sider ?? {}), groups } },
  }
}

/** 顶栏条目列表。 */
export function topItems(payload: LayoutPayload): LayoutItem[] {
  return payload.regions?.top?.items ?? []
}

/** 把顶栏条目装回编排内容。 */
export function withTopItems(payload: LayoutPayload, items: LayoutItem[]): LayoutPayload {
  return {
    ...payload,
    regions: { ...payload.regions, top: { ...(payload.regions?.top ?? {}), items } },
  }
}

/** 加一个分组（标题可改）。 */
export function addGroup(payload: LayoutPayload, title: string): LayoutPayload {
  const groups = cloneGroups(payload.regions?.sider?.groups)
  groups.push({ title, items: [] })
  return withGroups(payload, groups)
}

/** 删一个分组。 */
export function removeGroup(payload: LayoutPayload, groupIndex: number): LayoutPayload {
  const groups = cloneGroups(payload.regions?.sider?.groups)
  groups.splice(groupIndex, 1)
  return withGroups(payload, groups)
}

/** 改分组标题。 */
export function renameGroup(payload: LayoutPayload, groupIndex: number, title: string): LayoutPayload {
  const groups = cloneGroups(payload.regions?.sider?.groups)
  if (!groups[groupIndex]) {
    return payload
  }
  groups[groupIndex] = { ...groups[groupIndex], title }
  return withGroups(payload, groups)
}

/**
 * 把一个条目加到分组末尾。
 *
 * <p>重复检查：同一个 key 已在编排里就不再加——「可用菜单」清单按未编排项过滤，
 * 但用户可能先加到 A 组、再加到 B 组，那就会出现**两处同名入口**。</p>
 */
export function addItem(payload: LayoutPayload, groupIndex: number, item: LayoutItem): LayoutPayload {
  const groups = cloneGroups(payload.regions?.sider?.groups)
  const group = groups[groupIndex]
  if (!group) {
    return payload
  }
  if (collectKeys(payload).has(item.key)) {
    return payload
  }
  group.items = [...(group.items ?? []), { ...item, order: (group.items?.length ?? 0) * 10 + 10 }]
  return withGroups(payload, groups)
}

/** 删条目（连同其子项）。 */
export function removeItem(payload: LayoutPayload, groupIndex: number, itemIndex: number): LayoutPayload {
  const groups = cloneGroups(payload.regions?.sider?.groups)
  const group = groups[groupIndex]
  if (!group) {
    return payload
  }
  const items = [...(group.items ?? [])]
  items.splice(itemIndex, 1)
  group.items = items
  return withGroups(payload, groups)
}

/** 改条目的一个字段（文案 / 图标 / 顺序 / 显隐 / 目标路径）。 */
export function patchItem(
  payload: LayoutPayload,
  groupIndex: number,
  itemIndex: number,
  patch: Partial<LayoutItem>,
): LayoutPayload {
  const groups = cloneGroups(payload.regions?.sider?.groups)
  const group = groups[groupIndex]
  if (!group) {
    return payload
  }
  const items = [...(group.items ?? [])]
  const current = items[itemIndex]
  if (!current) {
    return payload
  }
  items[itemIndex] = { ...current, ...patch }
  group.items = items
  return withGroups(payload, groups)
}

/** 条目在分组内上下移。 */
export function moveItem(payload: LayoutPayload, groupIndex: number, itemIndex: number, delta: number): LayoutPayload {
  const groups = cloneGroups(payload.regions?.sider?.groups)
  const group = groups[groupIndex]
  if (!group) {
    return payload
  }
  const items = [...(group.items ?? [])]
  const target = itemIndex + delta
  if (target < 0 || target >= items.length) {
    return payload
  }
  const [moved] = items.splice(itemIndex, 1)
  items.splice(target, 0, moved)
  group.items = items
  return withGroups(payload, groups)
}

/**
 * 把条目**跨分组移动**（编排的核心动作：归位）。
 *
 * <p>同一分组内调用它等价于「移位」——故移动端与设计器页用同一套操作，不写两套。</p>
 */
export function moveItemToGroup(
  payload: LayoutPayload,
  fromGroup: number,
  itemIndex: number,
  toGroup: number,
  toIndex?: number,
): LayoutPayload {
  const groups = cloneGroups(payload.regions?.sider?.groups)
  const source = groups[fromGroup]
  const target = groups[toGroup]
  if (!source || !target) {
    return payload
  }
  const sourceItems = [...(source.items ?? [])]
  const [moved] = sourceItems.splice(itemIndex, 1)
  if (!moved) {
    return payload
  }
  source.items = sourceItems
  const targetItems = [...(target.items ?? [])]
  const insertAt = toIndex === undefined ? targetItems.length
    : Math.max(0, Math.min(toIndex, targetItems.length))
  targetItems.splice(insertAt, 0, moved)
  target.items = targetItems
  return withGroups(payload, groups)
}

/** 加一个顶栏条目。 */
export function addTopItem(payload: LayoutPayload, item: LayoutItem): LayoutPayload {
  const items = [...topItems(payload)]
  if (items.some((entry) => entry.key === item.key)) {
    return payload
  }
  items.push({ ...item, order: items.length * 10 + 10 })
  return withTopItems(payload, items)
}

/** 删一个顶栏条目。 */
export function removeTopItem(payload: LayoutPayload, index: number): LayoutPayload {
  const items = [...topItems(payload)]
  items.splice(index, 1)
  return withTopItems(payload, items)
}

/** 顶栏条目上下移。 */
export function moveTopItem(payload: LayoutPayload, index: number, delta: number): LayoutPayload {
  const items = [...topItems(payload)]
  const target = index + delta
  if (target < 0 || target >= items.length) {
    return payload
  }
  const [moved] = items.splice(index, 1)
  items.splice(target, 0, moved)
  return withTopItems(payload, items)
}

/** 改一个顶栏条目的字段。 */
export function patchTopItem(payload: LayoutPayload, index: number, patch: Partial<LayoutItem>): LayoutPayload {
  const items = [...topItems(payload)]
  const current = items[index]
  if (!current) {
    return payload
  }
  items[index] = { ...current, ...patch }
  return withTopItems(payload, items)
}

/** 编排里已用到的全部 key（含嵌套子项）。 */
export function collectKeys(payload: LayoutPayload): Set<string> {
  const keys = new Set<string>()
  const walk = (items: LayoutItem[] | undefined) => {
    ;(items ?? []).forEach((item) => {
      keys.add(item.key)
      walk(item.children)
    })
  }
  walk(topItems(payload))
  ;(payload.regions?.sider?.groups ?? []).forEach((group) => walk(group.items))
  return keys
}
