import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import Workspace from './Workspace';
import { createLayoutStorage, type KeyValueStorage } from './layout.storage';
import { mediaQueryFor, type BreakpointKey } from './layout.config';

const STORAGE_KEY = 'hermitix.workspace.layout';

function memKv(): KeyValueStorage & { dump(): Map<string, string> } {
  const map = new Map<string, string>();
  return {
    dump: () => map,
    getItem: (key) => map.get(key) ?? null,
    setItem: (key, value) => {
      map.set(key, value);
    },
    removeItem: (key) => {
      map.delete(key);
    },
  };
}

function fixedMatcher(active: BreakpointKey) {
  return (q: string) => ({
    matches: q === mediaQueryFor({ key: active, minWidth: active === 'lg' ? 1440 : active === 'md' ? 1024 : active === 'sm' ? 768 : 0, columns: 12 }),
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
  });
}

/** jsdom 无布局：为栅格容器注入固定矩形，使拖拽换算可预测（400px 宽，xs 4 列） */
function stubGridRect(width = 400) {
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(
    () =>
      ({
        left: 0,
        top: 0,
        width,
        height: 600,
        right: width,
        bottom: 600,
        x: 0,
        y: 0,
        toJSON: () => ({}),
      }) as DOMRect,
  );
}

afterEach(() => {
  vi.restoreAllMocks();
});

function renderWorkspace(active: BreakpointKey = 'xs') {
  const kv = memKv();
  const result = render(
    <Workspace storage={createLayoutStorage(kv)} matchMedia={fixedMatcher(active)} />,
  );
  return { kv, ...result };
}

describe('Workspace 组件（FR-M30 交互契约）', () => {
  it('默认渲染全部登记面板，非编辑态无编辑控件', () => {
    renderWorkspace('lg');
    for (const id of ['my-todo', 'plan-progress', 'recent-release', 'defect-trend', 'ops-alerts']) {
      expect(screen.getByTestId(`ws-panel-${id}`)).toBeInTheDocument();
    }
    expect(screen.queryByTestId('ws-edit')).toBeInTheDocument();
    expect(screen.queryByTestId('ws-save')).not.toBeInTheDocument();
    expect(screen.getByTestId('ws-coord-my-todo').textContent).toMatch(/^网格 \(0, 0\) · 3×2$/);
  });

  it('编辑态出现工具条与拖拽提示；完成态收回', () => {
    renderWorkspace('lg');
    fireEvent.click(screen.getByTestId('ws-edit'));
    expect(screen.getByTestId('ws-save')).toBeInTheDocument();
    expect(screen.getByTestId('ws-restore')).toBeInTheDocument();
    expect(screen.getByTestId('ws-reset')).toBeInTheDocument();
    expect(screen.getByTestId('ws-save')).toBeDisabled(); // 无脏改动
    fireEvent.click(screen.getByTestId('ws-stop'));
    expect(screen.queryByTestId('ws-save')).not.toBeInTheDocument();
  });

  it('键盘替代操作：方向键移动、Shift+方向键缩放，保存后落库', () => {
    const { kv } = renderWorkspace('xs');
    fireEvent.click(screen.getByTestId('ws-edit'));
    const head = screen.getByRole('button', { name: /拖动或方向键移动面板：我的待办/ });
    fireEvent.keyDown(head, { key: 'ArrowRight' });
    expect(screen.getByTestId('ws-coord-my-todo').textContent).toMatch(/^网格 \(1, 0\)/);
    expect(screen.getByTestId('ws-dirty')).toBeInTheDocument();
    fireEvent.keyDown(head, { key: 'ArrowDown', shiftKey: true });
    expect(screen.getByTestId('ws-coord-my-todo').textContent).toMatch(/3×3$/);
    fireEvent.click(screen.getByTestId('ws-save'));
    expect(kv.dump().has(STORAGE_KEY)).toBe(true);
    expect(screen.queryByTestId('ws-dirty')).not.toBeInTheDocument();
  });

  it('非编辑态键盘操作被拒绝', () => {
    renderWorkspace('xs');
    // 非编辑态 header 不挂 role=button，直接以面板容器派发键盘事件
    const panel = screen.getByTestId('ws-panel-my-todo');
    fireEvent.keyDown(panel, { key: 'ArrowRight' });
    expect(screen.getByTestId('ws-coord-my-todo').textContent).toMatch(/^网格 \(0, 0\)/);
  });

  it('拖拽换位：pointer 序列按格步进移动并松手提交', () => {
    const { kv } = renderWorkspace('xs');
    stubGridRect(400); // xs 4 列：cellW=91，stepX=103
    fireEvent.click(screen.getByTestId('ws-edit'));
    const head = screen.getByRole('button', { name: /拖动或方向键移动面板：我的待办/ });
    fireEvent.pointerDown(head, { clientX: 10, clientY: 10, button: 0, pointerId: 1 });
    fireEvent.pointerMove(window, { clientX: 113, clientY: 10, pointerId: 1 });
    expect(screen.getByTestId('ws-preview')).toBeInTheDocument();
    fireEvent.pointerUp(window, { clientX: 113, clientY: 10, pointerId: 1 });
    expect(screen.queryByTestId('ws-preview')).not.toBeInTheDocument();
    expect(screen.getByTestId('ws-coord-my-todo').textContent).toMatch(/^网格 \(1, 0\)/);
    fireEvent.click(screen.getByTestId('ws-save'));
    const stored = JSON.parse(kv.dump().get(STORAGE_KEY)!);
    expect(stored.layouts.xs.find((p: { panelId: string }) => p.panelId === 'my-todo').x).toBe(1);
  });

  it('缩放手柄：向右下拖拽增大面板', () => {
    renderWorkspace('xs');
    stubGridRect(400);
    fireEvent.click(screen.getByTestId('ws-edit'));
    const handle = screen.getByTestId('ws-resize-my-todo');
    fireEvent.pointerDown(handle, { clientX: 400, clientY: 100, button: 0, pointerId: 2 });
    fireEvent.pointerMove(window, { clientX: 400 + 103, clientY: 100 + 84, pointerId: 2 });
    fireEvent.pointerUp(window, { clientX: 400 + 103, clientY: 100 + 84, pointerId: 2 });
    // my-todo minW=3 在 xs 4 列、x=0：最宽 4 → 2×? 原 3×2，右下一格 → 4×3
    expect(screen.getByTestId('ws-coord-my-todo').textContent).toMatch(/^网格 \(0, 0\) · 4×3$/);
  });

  it('持久化偏好优先于默认：重挂载后恢复已存布局', () => {
    const kv = memKv();
    const first = render(
      <Workspace storage={createLayoutStorage(kv)} matchMedia={fixedMatcher('xs')} />,
    );
    fireEvent.click(screen.getByTestId('ws-edit'));
    fireEvent.keyDown(
      screen.getByRole('button', { name: /拖动或方向键移动面板：我的待办/ }),
      { key: 'ArrowRight' },
    );
    fireEvent.click(screen.getByTestId('ws-save'));
    first.unmount();

    render(<Workspace storage={createLayoutStorage(kv)} matchMedia={fixedMatcher('xs')} />);
    expect(screen.getByTestId('ws-coord-my-todo').textContent).toMatch(/^网格 \(1, 0\)/);
  });

  it('损坏持久化数据：渲染默认布局不白屏', () => {
    const kv = memKv();
    kv.setItem(STORAGE_KEY, '{broken');
    render(<Workspace storage={createLayoutStorage(kv)} matchMedia={fixedMatcher('lg')} />);
    expect(screen.getByTestId('ws-coord-my-todo').textContent).toMatch(/^网格 \(0, 0\) · 3×2$/);
  });
});