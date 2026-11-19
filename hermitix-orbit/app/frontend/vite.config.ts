import { createReadStream, cpSync, existsSync, readdirSync, statSync } from 'node:fs'
import { readFileSync } from 'node:fs'
import { extname, join } from 'node:path'
import { fileURLToPath, URL } from 'node:url'
import { defineConfig, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'

/** 仓库根（`app/frontend` → 上溯两级）。插件前端源码就在它的 `app/plugins/` 下。 */
const repoRoot = fileURLToPath(new URL('../..', import.meta.url))

/** 前端工程根（本目录） */
const frontendRoot = fileURLToPath(new URL('.', import.meta.url))

/**
 * 把 **Vditor 的运行时资源自托管**（`node_modules/vditor/dist` → 站内 `/vditor/dist`）。
 *
 * <p><b>为什么必须自托管</b>：Vditor 默认 `cdn: 'https://unpkg.com/vditor@<version>'`，打开编辑器时
 * 会去公网拉 `dist/js/i18n/zh_CN.js` 等资源。本平台是**内网交付**的，公网不可达——而且内网里这类
 * 请求通常是**挂起等超时**而不是立刻失败，于是编辑器初始化迟迟不完成。这会把一个本来只有几十毫秒的
 * 生命周期竞态（初始化未完成时组件已卸载）放大成常态报错，用户在**每个长文本框**上都会遇到。</p>
 *
 * <p>资源本来就在 `node_modules/vditor/dist` 里（npm 装包时已带齐），只要改由本站供给即可，
 * 不额外增加依赖、也不改变编辑器行为。</p>
 */
function vditorAssets(): Plugin {
  const src = join(frontendRoot, 'node_modules/vditor/dist')
  /**
   * **不拷**的重量级「预览增强」引擎（图表 / 公式）。
   *
   * <p>它们只在文档里真的出现对应代码块时才被按需拉取，加起来约 18M（光 mathjax 就 6.5M、
   * mermaid 3.5M）——每份构建产物都背着它们不划算。编辑器本体必需的那几样
   * （lute 引擎 / i18n / 图标 / highlight.js，约 5M）照拷。</p>
   *
   * <p>代价：内网里预览这类代码块会退化成普通代码块（拉不到增强引擎）。若哪天有文档重度使用
   * mermaid / 公式，把对应名字从这里删掉即可。</p>
   */
  const SKIP = new Set(['mathjax', 'mermaid', 'graphviz', 'katex', 'echarts', 'markmap',
    'flowchart.js', 'plantuml', 'wavedrom', 'abcjs', 'smiles-drawer'])
  const TYPES: Record<string, string> = {
    '.js': 'application/javascript; charset=utf-8',
    '.mjs': 'application/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.json': 'application/json; charset=utf-8',
    '.svg': 'image/svg+xml',
    '.png': 'image/png',
    '.gif': 'image/gif',
    '.woff': 'font/woff',
    '.woff2': 'font/woff2',
  }
  return {
    name: 'hermitix-orbit:vditor-assets',
    // 构建：写进前端产物目录 `target/frontend-dist/`（S-232 P1 分离部署：出 Java 源码树、不入库、不进 jar；deploy 经 WEB_DIR 卷挂给后端，或由前端静态服务独立托管）
    writeBundle() {
      cpSync(src, join(frontendRoot, '../../target/frontend-dist/vditor/dist'), {
        recursive: true,
        filter: (source) => !SKIP.has(source.split(/[\\/]/).pop() ?? ''),
      })
    },
    // 开发：直接从 node_modules 供，避免往 public/ 里塞第三方源码
    configureServer(server) {
      server.middlewares.use((req, res, next) => {
        if (!req.url?.startsWith('/vditor/dist/')) {
          return next()
        }
        const file = join(frontendRoot, 'node_modules/vditor', decodeURIComponent(req.url.slice('/vditor/'.length)))
        if (!existsSync(file) || !statSync(file).isFile()) {
          return next()
        }
        res.setHeader('Content-Type', TYPES[extname(file).toLowerCase()] ?? 'application/octet-stream')
        createReadStream(file).pipe(res)
      })
    },
  }
}

/** 本工程的运行时依赖（与 package.json 始终一致） */
const packageJson = JSON.parse(readFileSync(fileURLToPath(new URL('./package.json', import.meta.url)), 'utf-8'))
const dependencies: string[] = Object.keys(packageJson.dependencies ?? {})

/**
 * 把宿主声明的每个运行时依赖，别名到宿主自己的 `node_modules` 下。
 *
 * <p>插件前端源码在 `app/plugins/` 下，向上找不到宿主的 `node_modules`；把它们显式指到宿主这一份，
 * 既是「**一份 React / antd 实例**」（跨实例的 hooks 与 Context 会直接报错），也正是「一份依赖」的落地。
 * 由 `package.json` 推导而非手写，避免以后加了依赖却忘了同步这里。</p>
 */
const dependencyAlias = Object.fromEntries(
  dependencies.map((name) => [name, fileURLToPath(new URL(`./node_modules/${name}`, import.meta.url))]),
)

/**
 * 前端构建配置——**只有一个** Vite 工程。
 *
 * <p>宿主（Shell）与全部插件页面共用这份配置：插件页面的源码仍一插件一目录地放在
 * `app/plugins/<id>/frontend/src/`，由宿主在编译期收集（见 `src/plugin/registry.ts`），
 * 因此不再有 Module Federation、也没有每插件一套 npm 工程。</p>
 *
 * <p>产物落到 `target/frontend-dist/`（<b>不入库</b>，S-232 P1 分离部署）：后端容器经 compose 卷
 * （`WEB_DIR`）挂载托管，或由 nginx / CDN 独立托管（SPA 回退 + `/config.js`）。</p>
 */
/**
 * 插件页面清单（S-232 P1 / T-18 P1）：构建期解析每个插件 pages.ts 声明的路由 key（与 Go 门禁同款
 * 正则），经虚拟模块交给宿主注册表做「key → 插件 chunk」的运行期解析；writeBundle 时把各插件
 * pages.ts chunk 的产物文件名回填，产出 `plugins/manifest.json`——P2「随 jar 分发」的打包契约。
 *
 * <p>注意：`PLUGIN_GLOB_PREFIX` 必须与 registry.ts 里 import.meta.glob 的字面模式前缀一致
 * （Vite 要求 glob 用字面量，两处无法共享常量，改路径时必须同步）。</p>
 */
const PLUGIN_GLOB_PREFIX = '../../../../app/plugins/'  // 与 registry.ts 的 glob 前缀同一件事（src/plugin 下四级）

function pluginManifest(): Plugin {
  // 注意：**不要**在清单里存 glob 形态的相对路径——Vite 对 glob key 的规范化（真实相对路径，
  // 上溯级数与字面 pattern 不同）曾让「按 path 全等取 loader」全部落空（S-259）。运行期一律
  // 按 pluginId 从 loader key 里正则提取（见 registry.ts）。
  const manifest: Record<string, { keys: string[]; chunk?: string }> = {}
  const pluginsDir = join(repoRoot, 'app', 'plugins')
  const routeKeyRE = /['"]([A-Za-z0-9_.\-]+)['"]\s*:/g
  for (const id of existsSync(pluginsDir) ? readdirSync(pluginsDir) : []) {
    const pagesPath = join(pluginsDir, id, 'frontend', 'src', 'pages.ts')
    if (!existsSync(pagesPath)) {
      continue
    }
    const keys: string[] = []
    for (const line of readFileSync(pagesPath, 'utf8').split(/\r?\n/)) {
      const code = line.slice(0, line.indexOf('//') >= 0 ? line.indexOf('//') : undefined)
      for (const m of code.matchAll(routeKeyRE)) {
        keys.push(m[1])
      }
    }
    manifest[id] = { keys }
  }
  return {
    name: 'hermitix-orbit:plugin-manifest',
    resolveId(id) {
      return id === 'virtual:hermitix-orbit-plugin-manifest' ? '\0virtual:hermitix-orbit-plugin-manifest' : null
    },
    load(id) {
      if (id === '\0virtual:hermitix-orbit-plugin-manifest') {
        return 'export default ' + JSON.stringify(manifest)
      }
      return null
    },
    generateBundle(_options, bundle) {
      for (const file of Object.values(bundle as Record<string, { type?: string; facadeModuleId?: string }>).values?.() ?? Object.values(bundle as Record<string, { type?: string; facadeModuleId?: string }>)) {
        if (file.type !== 'chunk' || !file.facadeModuleId) {
          continue
        }
        const m = file.facadeModuleId.replace(/\\/g, '/').match(/app\/plugins\/([^/]+)\/frontend\/src\/pages\.ts$/)
        if (m && manifest[m[1]]) {
          manifest[m[1]].chunk = Object.keys(bundle).find((f) => bundle[f] === file) ?? ''
        }
      }
      this.emitFile({ type: 'asset', fileName: 'plugins/manifest.json', source: JSON.stringify(manifest, null, 2) })
    },
  }
}

export default defineConfig({
  base: '/',
  plugins: [react(), vditorAssets(), pluginManifest()],
  resolve: {
    alias: {
      // 契约包（类型 + 共享 UI 组件 DataTable），走别名解析即可（不必在 npm 上做相对路径依赖）
      '@hermitix-orbit/plugin-ui': fileURLToPath(new URL('./shared/src/index.ts', import.meta.url)),
      ...dependencyAlias,
    },
  },
  server: {
    port: 5173,
    // 开发态直连后端，避免 CORS 配置
    proxy: {
      '/api': { target: 'http://localhost:8080', changeOrigin: true },
    },
    fs: {
      // 插件前端源码在 Vite root（本目录）之外，开发态需显式放行仓库根
      allow: [repoRoot],
    },
  },
  build: {
    outDir: '../../target/frontend-dist',
    // 产物目录在工程根之外，须显式允许清空，否则每次构建都残留上一次的哈希文件
    emptyOutDir: true,
    target: 'esnext',
    rollupOptions: {
      output: {
        entryFileNames: 'assets/[name]-[hash].js',
        chunkFileNames: 'assets/[name]-[hash].js',
        assetFileNames: 'assets/[name]-[hash][extname]',
      },
    },
  },
})
