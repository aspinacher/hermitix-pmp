import { useCallback, useState } from 'react'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import type { ThreadGroup } from './scenarioModel'

// **测试单元域**（S-217Ⓑ 前置拆分，S-210 口径：只搬家不改行为）：
// 单元清单（thread-groups 口，所有引擎通用）与手工增删改——由页面组件**无条件调用**。

export function useTestUnits({ http, base, setBusy }: {
  http: PluginPageProps['http']
  base: string
  setBusy: (v: boolean) => void
}) {
  const [groups, setGroups] = useState<ThreadGroup[]>([])

  /**
   * 刷新测试单元清单。
   *
   * <p>读的是 `thread-groups` 口——它对**所有引擎**都有（不只 JMX）：JMX 引擎的行由
   * 解析元件树带出来，非 JMX 引擎的行由 {@code POST thread-groups} 手工建。</p>
   */
  const reloadGroups = useCallback(async () => {
    const rows = await http.get<ThreadGroup[]>(`${base}/thread-groups`).catch(() => [] as ThreadGroup[])
    setGroups(rows ?? [])
  }, [http, base])

  /** 新增一个测试单元（名字自动带序号，省得用户自己想）。 */
  async function addTestUnit() {
    setBusy(true)
    try {
      await http.post(`${base}/thread-groups`, {
        name: `单元${groups.length + 1}`,
        numThreads: 1,
      })
      await reloadGroups()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  /** 改测试单元的字段（改名 / 改并发数等）。 */
  async function updateTestUnit(row: ThreadGroup, patch: Partial<ThreadGroup>) {
    setBusy(true)
    try {
      await http.post(`${base}/thread-groups`, { id: row.id, ...patch })
      await reloadGroups()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  /** 改测试单元的名字。 */
  async function renameTestUnit(row: ThreadGroup, name: string) {
    await updateTestUnit(row, { name })
  }

  /** 删掉一个测试单元。 */
  async function removeTestUnit(row: ThreadGroup) {
    setBusy(true)
    try {
      await http.post(`${base}/thread-groups`, { op: 'delete', id: row.id })
      await reloadGroups()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  return { groups, setGroups, reloadGroups, addTestUnit, updateTestUnit, renameTestUnit, removeTestUnit }
}
