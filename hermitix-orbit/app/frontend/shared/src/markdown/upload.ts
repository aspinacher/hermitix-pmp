/**
 * Markdown 图片 / 任意格式附件的**上传口**。
 *
 * <p>编辑器在插件页里复用，拿不到宿主的 `http` 客户端——故由宿主启动时通过
 * {@link setMarkdownUploader} 注入一个「文件 → 可访问 URL」的函数（走内核
 * `POST /api/v1/me/uploads`，返回匿名可读的 `/api/v1/public/files/{token}`）；编辑器在**粘贴 / 拖拽**
 * 文件时调用它，把 URL 插进正文。</p>
 */
export type MarkdownUploader = (file: File) => Promise<string>

let uploader: MarkdownUploader | null = null

/** 由宿主注入上传器（传 null 清除）。 */
export function setMarkdownUploader(fn: MarkdownUploader | null): void {
  uploader = fn
}

/** 上传一个文件，返回可访问 URL。未配置上传器时抛错（编辑器会提示无法上传）。 */
export async function uploadMarkdownFile(file: File): Promise<string> {
  if (!uploader) {
    throw new Error('未配置 Markdown 上传器')
  }
  return uploader(file)
}

/** 是否已配置上传器。 */
export function hasMarkdownUploader(): boolean {
  return uploader !== null
}
