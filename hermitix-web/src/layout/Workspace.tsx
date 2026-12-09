/**
 * Workspace.tsx —— 工作台布局自定义组件（FR-M30）。
 *
 * 交互契约（与 product/design-docs/page-layout-spec.md「布局自定义」节一致）：
 *   - 编辑态：面板标题条拖动换位（按格步进，实时预览落点，松手提交）；
 *     右下角手柄缩放；键盘替代操作（方向键移动，Shift+方向键缩放）。
 *   - 工具条：保存布局／恢复上次保存／重置默认布局；未保存更改有徽标。
 *   - 断点：按当前视口实算，布局按断点分图存放，互不覆盖。
 *   - 持久化失败、存储不可用：页面内显式提示，不假装成功。
 */

import { useCallback, useRef, useState } from 'react';
import type { CSSProperties, KeyboardEvent as ReactKeyboardEvent, PointerEvent as ReactPointerEvent } from 'react';
import { Alert, Badge, Button, Space, Tag } from 'antd';
import { GRID_GAP, ROW_HEIGHT } from './layout.config';
import { metricsFor, placementRect, pointerDeltaToCells, type GridRect } from './layout.geometry';
import { movePanel, resizePanel, type PanelDefinition } from './layout.model';
import type { LayoutStorage } from './layout.storage';
import { useWorkspaceLayout, type MediaQueryListLike, type PanelPlacementLike } from './useWorkspaceLayout';
import { WORKSPACE_PANELS } from './workspacePanels';
import './workspace.css';

export interface WorkspaceProps {
  panels?: readonly PanelDefinition[];
  storage?: LayoutStorage;
  matchMedia?: (query: string) => MediaQueryListLike;
}

type DragMode = 'move' | 'resize';

interface DragState {
  panelId: string;
  mode: DragMode;
  startX: number;
  startY: number;
  origin: PanelPlacementLike;
  preview: PanelPlacementLike;
}

export default function Workspace({ panels = WORKSPACE_PANELS, storage, matchMedia }: WorkspaceProps) {
  const api = useWorkspaceLayout(panels, { storage, matchMedia });
  const gridRef = useRef<HTMLDivElement | null>(null);
  const dragRef = useRef<DragState | null>(null);
  const [preview, setPreview] = useState<PanelPlacementLike | null>(null);

  const gridRect = useCallback((): GridRect | null => {
    const el = gridRef.current;
    if (!el) {
      return null;
    }
    const r = el.getBoundingClientRect();
    return { left: r.left, top: r.top, width: r.width, height: r.height };
  }, []);

  const handleMove = useCallback(
    (event: globalThis.PointerEvent) => {
      const state = dragRef.current;
      if (!state) {
        return;
      }
      const rect = gridRect();
      if (!rect) {
        return;
      }
      const metrics = metricsFor(api.columns);
      const delta = pointerDeltaToCells(event.clientX - state.startX, event.clientY - state.startY, rect, metrics);
      if (!delta) {
        return;
      }
      if (state.mode === 'move') {
        const cell = { x: state.origin.x + delta.dCol, y: state.origin.y + delta.dRow };
        const next = movePanel(api.activeLayout, panels, api.breakpoint, state.panelId, cell);
        const moved = next.find((p) => p.panelId === state.panelId);
        if (moved) {
          state.preview = moved;
          setPreview(moved);
        }
      } else {
        const size = { w: state.origin.w + delta.dCol, h: state.origin.h + delta.dRow };
        const next = resizePanel(api.activeLayout, panels, api.breakpoint, state.panelId, size);
        const sized = next.find((p) => p.panelId === state.panelId);
        if (sized) {
          state.preview = sized;
          setPreview(sized);
        }
      }
    },
    [api.activeLayout, api.breakpoint, api.columns, gridRect, panels],
  );

  const handleUp = useCallback(() => {
    const state = dragRef.current;
    dragRef.current = null;
    setPreview(null);
    window.removeEventListener('pointermove', handleMove);
    window.removeEventListener('pointerup', handleUp);
    window.removeEventListener('pointercancel', handleUp);
    if (!state) {
      return;
    }
    const p = state.preview;
    const changed =
      p.x !== state.origin.x ||
      p.y !== state.origin.y ||
      (state.mode === 'resize' && (p.w !== state.origin.w || p.h !== state.origin.h));
    if (!changed) {
      return;
    }
    if (state.mode === 'move') {
      api.move(state.panelId, { x: p.x, y: p.y });
    } else {
      api.resize(state.panelId, { w: p.w, h: p.h });
    }
  }, [api, handleMove]);

  const startDrag = useCallback(
    (event: ReactPointerEvent<HTMLElement>, panel: PanelPlacementLike, mode: DragMode) => {
      if (!api.editing || event.button !== 0) {
        return;
      }
      const rect = gridRect();
      if (!rect) {
        return;
      }
      const state: DragState = {
        panelId: panel.panelId,
        mode,
        startX: event.clientX,
        startY: event.clientY,
        origin: panel,
        preview: panel,
      };
      dragRef.current = state;
      setPreview(panel);
      // setPointerCapture 在部分环境（jsdom/旧浏览器）缺失，能力探测后调用
      const target = event.currentTarget;
      if (typeof target.setPointerCapture === 'function' && event.pointerId !== undefined) {
        try {
          target.setPointerCapture(event.pointerId);
        } catch {
          // 捕获失败不影响 window 级监听回退
        }
      }
      window.addEventListener('pointermove', handleMove);
      window.addEventListener('pointerup', handleUp);
      window.addEventListener('pointercancel', handleUp);
    },
    [api.editing, gridRect, handleMove, handleUp],
  );

  const handlePanelKey = useCallback(
    (event: ReactKeyboardEvent<HTMLElement>, panel: PanelPlacementLike) => {
      if (!api.editing) {
        return;
      }
      const step: Record<string, [number, number]> = {
        ArrowLeft: [-1, 0],
        ArrowRight: [1, 0],
        ArrowUp: [0, -1],
        ArrowDown: [0, 1],
      };
      const delta = step[event.key];
      if (!delta) {
        return;
      }
      event.preventDefault();
      if (event.shiftKey) {
        // Shift+方向键：左右调宽、上下调高（minW/minH 由模型钳制）
        const [dx, dy] = delta;
        api.resize(panel.panelId, { w: panel.w + dx, h: panel.h + dy });
      } else {
        api.move(panel.panelId, { x: panel.x + delta[0], y: panel.y + delta[1] });
      }
    },
    [api],
  );

  const previewRect = preview ? placementRect(preview, gridRect() ?? { left: 0, top: 0, width: 0, height: 0 }, metricsFor(api.columns)) : null;

  return (
    <section className="ws" aria-label="工作台布局自定义">
      <Space wrap size={[8, 8]} className="ws-toolbar">
        <Tag color="blue">
          断点 {api.breakpoint} · {api.columns} 列
        </Tag>
        {api.editing ? (
          <Button size="small" onClick={api.stopEdit} data-testid="ws-stop">
            完成
          </Button>
        ) : (
          <Button size="small" type="primary" onClick={api.startEdit} data-testid="ws-edit">
            编辑布局
          </Button>
        )}
        {api.editing && (
          <>
            <Button size="small" type="primary" disabled={!api.isDirty} onClick={api.save} data-testid="ws-save">
              保存布局
            </Button>
            <Button size="small" disabled={!api.isDirty} onClick={api.restore} data-testid="ws-restore">
              恢复上次保存
            </Button>
            <Button size="small" onClick={api.resetDefault} data-testid="ws-reset">
              重置默认布局
            </Button>
            {api.isDirty && (
              <Badge status="warning" text="有未保存更改" data-testid="ws-dirty" />
            )}
          </>
        )}
      </Space>

      {api.error && (
        <Alert
          type="error"
          showIcon
          closable
          className="ws-error"
          title="布局偏好未持久化"
          description={api.error}
          onClose={api.clearError}
        />
      )}

      <div
        ref={gridRef}
        className={api.editing ? 'ws-grid ws-editing' : 'ws-grid'}
        data-testid="ws-grid"
        role="group"
        aria-label="工作台面板"
        style={
          {
            '--ws-cols': api.columns,
            '--ws-row': `${ROW_HEIGHT}px`,
            '--ws-gap': `${GRID_GAP}px`,
          } as CSSProperties
        }
      >
        {api.placements.map((panel) => {
          const def = panels.find((d) => d.id === panel.panelId);
          if (!def) {
            return null;
          }
          return (
            <section
              key={panel.panelId}
              className="ws-panel"
              data-testid={`ws-panel-${panel.panelId}`}
              aria-label={def.title}
              style={{
                gridColumn: `${panel.x + 1} / span ${panel.w}`,
                gridRow: `${panel.y + 1} / span ${panel.h}`,
              }}
            >
              <header
                className="ws-panel-head"
                tabIndex={api.editing ? 0 : undefined}
                role={api.editing ? 'button' : undefined}
                aria-label={api.editing ? `拖动或方向键移动面板：${def.title}` : undefined}
                onPointerDown={(event) => startDrag(event, panel, 'move')}
                onKeyDown={(event) => handlePanelKey(event, panel)}
              >
                <span className="ws-panel-title">{def.title}</span>
                {api.editing && (
                  <span className="ws-drag-hint" aria-hidden="true">
                    ⠿ 拖动
                  </span>
                )}
              </header>
              <div className="ws-panel-body">
                {def.render ? def.render() : <p className="ws-panel-ph">{def.placeholder}</p>}
                <p className="ws-panel-coord" data-testid={`ws-coord-${panel.panelId}`}>
                  网格 ({panel.x}, {panel.y}) · {panel.w}×{panel.h}
                </p>
              </div>
              {api.editing && (
                <span
                  className="ws-resize-handle"
                  data-testid={`ws-resize-${panel.panelId}`}
                  role="button"
                  aria-label={`缩放面板：${def.title}`}
                  onPointerDown={(event) => startDrag(event, panel, 'resize')}
                />
              )}
            </section>
          );
        })}

        {preview && previewRect && (
          <div
            className="ws-drag-preview"
            data-testid="ws-preview"
            style={{
              left: previewRect.left,
              top: previewRect.top,
              width: previewRect.width,
              height: previewRect.height,
            }}
          />
        )}
      </div>
      <p className="ws-note">
        布局按断点分别记录并本地持久化（FR-M30）：保存后刷新或换设备断点均按各自布局恢复；
        损坏或版本不符的偏好数据自动回落默认布局。后端用户偏好接口就绪后同源同步（依赖 BASE-02）。
      </p>
    </section>
  );
}