// 首屏静态依赖图谱 → 实际要下载的 JS 字节数（S-167 验收口径）。
// 从 index.html 的 modulepreload + 主入口出发，沿**静态 import** 传递闭包；
// 动态 import()（懒加载 chunk）不算首屏——这正是「按需加载」的度量边界。
import { readFileSync, existsSync } from 'node:fs'
import { dirname, resolve, join, basename } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url))
const STATIC = resolve(HERE, '../../../target/frontend-dist')
const ASSETS = join(STATIC, 'assets')

const html = readFileSync(join(STATIC, 'index.html'), 'utf8')
// <link rel=modulepreload href=...> + <script src=...>
const preloads = [...html.matchAll(/href="\/assets\/([^"]+\.js)"/g)].map((m) => m[1])
const entries = [...html.matchAll(/src="\/assets\/([^"]+\.js)"/g)].map((m) => m[1])
const roots = [...new Set([...preloads, ...entries])]

const seen = new Map() // file -> bytes
const queue = [...roots]
while (queue.length) {
  const name = queue.shift()
  if (seen.has(name)) continue
  const path = join(ASSETS, name)
  if (!existsSync(path)) { seen.set(name, -1); continue }
  const src = readFileSync(path, 'utf8')
  seen.set(name, Buffer.byteLength(src))
  // **只取静态 import / export-from**：`import ... from './x.js'` 与 `export ... from`
  // 动态 `import(` 与 `?worker` 不进首屏
  const statics = [
    ...src.matchAll(/(?:^|[;{}])\s*(?:import|export)\s*(?:[^'"()]*?from\s*)?["']\.\/([^"']+\.js)["']/g),
  ].map((m) => m[1])
  for (const s of statics) if (!seen.has(s)) queue.push(s)
}

let total = 0
const rows = []
for (const [name, bytes] of seen) {
  if (bytes > 0) { total += bytes; rows.push([name, bytes]) }
}
rows.sort((a, b) => b[1] - a[1])
console.log(`首屏静态依赖：${rows.length} 个 chunk`)
for (const [n, b] of rows.slice(0, 12)) console.log(`  ${String(Math.round(b / 1024)).padStart(7)} KB  ${n}`)
console.log(`\n首屏 JS 合计：${(total / 1024 / 1024).toFixed(2)} MB（未 gzip）`)
const mono = rows.filter(([n]) => /CodeEditor|editor\.api|worker/i.test(n))
console.log(`其中 Monaco 相关：${mono.length} 个 / ${(mono.reduce((s, [, b]) => s + b, 0) / 1024 / 1024).toFixed(2)} MB`)
if (mono.length === 0) console.log('✓ Monaco 不在首屏链上')
