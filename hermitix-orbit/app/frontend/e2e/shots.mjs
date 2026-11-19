/**
 * 页面截图（布局优化的度量基础）。
 *
 * <p>**为什么单独一个模块**：`shell-smoke.mjs` 已 1292 行（既有技术债，本项不重构它）。
 * 截图逻辑独立成模块，shell-smoke 只在「打开一个页面」的钩子里调一次 {@link capture}。</p>
 *
 * <p><b>数据来源与菜单同源</b>：页面清单从 `GET /api/v1/plugins/frontends` 实时取，
 * 不另写一份列表——否则菜单一多、插件一加，截图清单立刻漂移。</p>
 *
 * <p>产物：</p>
 * <pre>
 * e2e-shots/latest/                每次覆盖（评审时的「当前态」）
 *   ├── 00-首页.png
 *   ├── 20-运维中心-编排.png         文件名 = 菜单路径，肉眼可定位
 *   └── manifest.json              每页 {file, path, title, viewport, tookMs, consoleErrors}
 * e2e-shots/history/&lt;时间戳&gt;/       每次归档一份（入库、可 git diff 看布局变化）
 * </pre>
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
/**
 * 从本文件位置向上找**仓库根**（含 `.git` 的目录）。
 *
 * <p>不用硬编码「往上几级」：前端从 `src/` 挪到 `app/backend/src/` 后多出一层，
 * 旧的四级写法就把产物落到了 `app/backend/e2e-shots/`——而 `.gitignore` 与文档都按
 * **仓库根** `e2e-shots/` 约定，于是产物既没被忽略、也找不到（只有翻 `git status` 才发现）。</p>
 */
function findRepoRoot(start) {
  let dir = start
  for (let i = 0; i < 12; i++) {
    if (fs.existsSync(path.join(dir, '.git')) || fs.existsSync(path.join(dir, 'docker-compose.yml'))) {
      return dir
    }
    const parent = path.dirname(dir)
    if (parent === dir) {
      break
    }
    dir = parent
  }
  return start
}
const REPO = findRepoRoot(HERE)
const SHOTS_DIR = path.join(REPO, 'e2e-shots')
const LATEST = path.join(SHOTS_DIR, 'latest')

/** 视口：桌面为主、窄屏次之。移动端不做（后台系统无此诉求，见设计文档）。 */
export const VIEWPORTS = {
  desktop: { width: 1440, height: 900 },
  narrow: { width: 1024, height: 700 },
}

/**
 * 截一张图并记入 manifest。
 *
 * @param page      playwright page
 * @param file      产物文件名（不含视口后缀）
 * @param meta      { path, title, viewport }
 * @param sink      截图记录池（调用方持有，最后统一写 manifest）
 */
export async function capture(page, file, meta, sink) {
  const started = Date.now()
  try {
    await page.screenshot({
      path: path.join(LATEST, file),
      fullPage: true,
    })
    sink.push({ file, ...meta, tookMs: Date.now() - started, ok: true })
  } catch (cause) {
    sink.push({ file, ...meta, tookMs: Date.now() - started, ok: false, error: String(cause).slice(0, 200) })
  }
}

/** 准备产物目录：latest 清空重建，history 建一个时间戳子目录并整体拷过去。 */
export function prepareShotDirs(keep = true) {
  fs.rmSync(LATEST, { recursive: true, force: true })
  fs.mkdirSync(LATEST, { recursive: true })
  if (!keep) {
    fs.rmSync(path.join(SHOTS_DIR, 'history'), { recursive: true, force: true })
  }
  return LATEST
}

/** 把本轮截图归档到 history/&lt;时间戳&gt;/，并写 latest/manifest.json。 */
export function archiveShots(records, { stamp = new Date().toISOString().slice(0, 16).replace(/[:]/g, '') } = {}) {
  fs.mkdirSync(LATEST, { recursive: true })
  const manifest = {
    stamp,
    total: records.length,
    failed: records.filter((r) => !r.ok).length,
    pages: records,
  }
  fs.writeFileSync(path.join(LATEST, 'manifest.json'), JSON.stringify(manifest, null, 2))

  const history = path.join(SHOTS_DIR, 'history', stamp)
  fs.mkdirSync(history, { recursive: true })
  fs.copyFileSync(path.join(LATEST, 'manifest.json'), path.join(history, 'manifest.json'))
  for (const record of records) {
    if (!record.ok) {
      continue
    }
    fs.copyFileSync(path.join(LATEST, record.file), path.join(history, record.file))
  }
  return { manifest, history }
}

/** 产物根与 latest 目录（供调用方拼路径 / 打印）。 */
export const shotsDir = SHOTS_DIR
export const latestDir = LATEST
