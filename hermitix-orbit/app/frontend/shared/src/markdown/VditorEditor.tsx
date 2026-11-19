import { useEffect, useRef } from 'react'
import Vditor from 'vditor'
import 'vditor/dist/index.css'
import { uploadMarkdownFile } from './upload'

/** Vditor 编辑器（**所见即所得 IR 模式**）：贴图 / 拖拽文件自动上传并插入正文。 */
export interface VditorEditorProps {
  value?: string
  onChange?: (value: string) => void
  placeholder?: string
}

const IMAGE = /\.(png|jpe?g|gif|webp|bmp|svg)$/i

/**
 * 稳妥地销毁 Vditor：**吞掉异常**。
 *
 * <p>Vditor 的 `destroy()` 一上来就 `this.vditor.element.innerHTML = …`，内部状态若没建好就抛
 * `Cannot read properties of undefined`。而它的销毁时机由 React 卸载决定、初始化却是异步的，
 * 两边天然会撞。编辑器卸载时已经不要了，这里抛出去只会变成页面级报错噪音（用户看到的是
 * 一个带 TID 的报错提示，以为功能坏了），所以一律兜住。</p>
 */
function safeDestroy(vditor: Vditor): void {
  try {
    vditor.destroy()
  } catch (error) {
    console.warn('Vditor 销毁失败（可忽略）：', error)
  }
}

export default function VditorEditor({ value, onChange, placeholder }: VditorEditorProps) {
  const hostRef = useRef<HTMLDivElement>(null)
  const vditorRef = useRef<Vditor | null>(null)
  const onChangeRef = useRef(onChange)
  onChangeRef.current = onChange
  /** Vditor 的 `after` 是否已回调（内部状态建好）——只有它才保证 `destroy()` 安全可调 */
  const ready = useRef(false)
  /** 组件是否已卸载——Vditor 的初始化是**异步**的，卸载后它仍会跑完 */
  const unmounted = useRef(false)

  useEffect(() => {
    if (!hostRef.current) {
      return
    }
    const vditor = new Vditor(hostRef.current, {
      mode: 'ir',
      // **自托管 CDN**：Vditor 默认去 `https://unpkg.com/vditor@x` 拉 i18n / lute 等运行时资源。
      // 本平台内网交付，公网不可达——内网里这类请求通常是**挂起等超时**，编辑器初始化迟迟不完成，
      // 会把「初始化未完成时组件已卸载」的生命周期竞态放大成常态报错。改由本站 `/vditor` 供给
      // （资源由 vite 从 `node_modules/vditor/dist` 拷进产物，见 vite.config.ts 的 vditorAssets）。
      cdn: '/vditor',
      value: value ?? '',
      // placeholder 只在要给时才传：传 undefined 会覆盖 Vditor 的默认提示词（渲染成字面量 "undefined"）
      ...(placeholder ? { placeholder } : {}),
      cache: { enable: false },
      height: '100%',
      minHeight: 200,
      toolbarConfig: { pin: true },
      input: (text) => onChangeRef.current?.(text),
      // 初始化完成后再把实例交给 value 同步 effect（此前 getValue 尚不可用）；
      // 同时置 ready——cleanup 据此判断 destroy() 是否安全（见下方注释）
      after: () => {
        // **反向竞态**：卸载发生在初始化完成之前时，Vditor 的异步初始化照样会跑完并回调到这里。
        // 此刻宿主 DOM 已被 React 摘掉，再把实例挂进 ref（组件都没了）毫无意义，且后续任何一次
        // getValue / setValue 都会踩在残骸上。所以这里立刻销毁自己，并**不**置 ready。
        if (unmounted.current) {
          safeDestroy(vditor)
          return
        }
        vditorRef.current = vditor
        ready.current = true
      },
      upload: {
        // 任意格式都收：图片内联，其余按附件链接插入
        accept: 'image/*,.zip,.log,.txt,.md,.pdf,.har,.jar,.xml,.json',
        handler: (files: File[]) => {
          void (async () => {
            for (const file of files) {
              try {
                const url = await uploadMarkdownFile(file)
                // 上传是异步的，期间编辑器可能已被卸载/销毁——此时 insertValue 会踩空
                if (unmounted.current) {
                  return
                }
                const alt = file.name.replace(/[[\]]/g, '')
                vditor.insertValue(IMAGE.test(file.name) ? `\n![${alt}](${url})\n` : `\n[${alt}](${url})\n`)
              } catch (error) {
                console.error('Markdown 上传失败：', error)
              }
            }
          })()
          // 自己 insertValue，返回 null 告诉 Vditor 不必再处理
          return null
        },
      },
    })
    // 卸载：只在**初始化已完成**时销毁，且**吞掉销毁异常**。
    //
    // 为什么两条都要：`destroyOnHidden` 的弹窗一关，这个 cleanup 立刻跑；而 Vditor 的构造是
    // **异步**的（懒加载 + after 回调里才建好内部状态）。此时若卸载赶在初始化前面——典型场景是
    // 「开弹窗 → 手快关掉」或「切引擎导致重渲」——`vditor.destroy()` 里第一个语句
    // `this.vditor.element.innerHTML = …` 就会踩到还没建好的内部对象，抛
    // 「Cannot read properties of undefined (reading 'element')」。
    // 这条异常会冒到页面级（表现为一个带 TID 的报错提示），而编辑器反正已经不要了——
    // 所以：没初始化完就**什么都不做**（DOM 随容器一起被 React 摘掉，无需手动清），
    // 初始化完了就销毁，销毁再抛异常也兜住。
    return () => {
      unmounted.current = true
      vditorRef.current = null
      // 没初始化完就**什么都不做**：DOM 随容器一起被 React 摘掉，无需手动清；
      // 硬调 destroy() 反而会踩到还没建好的内部对象（见上）。
      // 初始化完了才销毁，且销毁本身也吞异常——编辑器反正已经不要了，
      // 让它的清理异常冒到页面级（变成一个带 TID 的报错提示）纯属噪音。
      if (ready.current) {
        safeDestroy(vditor)
      }
    }
  }, [])

  // 外部 value 变化（切换记录 / 表单回填）时同步；正在输入的内容不顶掉
  useEffect(() => {
    if (unmounted.current) {
      return
    }
    const vditor = vditorRef.current
    if (vditor && value !== undefined && vditor.getValue() !== value) {
      vditor.setValue(value ?? '')
    }
  }, [value])

  return <div ref={hostRef} className="hermitix-orbit-vditor" />
}
