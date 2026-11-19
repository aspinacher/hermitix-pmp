declare module 'virtual:hermitix-orbit-plugin-manifest' {
  /** 插件 → 路由 key 清单（由 vite.config.ts 的 pluginManifest 生成；chunk 字段构建后回填，供 P2 打包） */
  const manifest: Record<string, { keys: string[]; chunk?: string }>
  export default manifest
}
