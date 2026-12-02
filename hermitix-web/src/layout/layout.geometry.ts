/**
 * layout.geometry.ts —— 像素坐标 ↔ 栅格格子换算（纯函数，无 DOM 读写）。
 * 供拖拽/缩放的指针落点计算与预览幽灵层定位使用；jsdom 下容器无真实布局，
 * 组件测试通过 mock getBoundingClientRect 提供矩形，换算逻辑在此单测。
 */

import { GRID_GAP, ROW_HEIGHT } from './layout.config';
import type { PanelPlacement } from './layout.model';

export interface GridRect {
  left: number;
  top: number;
  width: number;
  height: number;
}

export interface GridMetrics {
  columns: number;
  rowHeight: number;
  gap: number;
}

/** 默认度量：行高/间距来自配置，columns 由断点决定 */
export function metricsFor(columns: number): GridMetrics {
  return { columns, rowHeight: ROW_HEIGHT, gap: GRID_GAP };
}

/** 单元格像素尺寸（含间距步进）；容器宽度非法时返回 null（调用方保持原位） */
export function cellSize(rect: GridRect, metrics: GridMetrics): { cellW: number; stepX: number; stepY: number } | null {
  const cellW = (rect.width - metrics.gap * (metrics.columns - 1)) / metrics.columns;
  if (!Number.isFinite(cellW) || cellW <= 0) {
    return null;
  }
  return { cellW, stepX: cellW + metrics.gap, stepY: metrics.rowHeight + metrics.gap };
}

/**
 * 指针 client 坐标 → 格子坐标（列/行，从 0 起；越界钳制在栅格内）。
 * rect 为栅格容器矩形；返回 null 表示容器宽度不可用（jsdom/隐藏态）。
 */
export function pointerToCell(
  clientX: number,
  clientY: number,
  rect: GridRect,
  metrics: GridMetrics,
): { col: number; row: number } | null {
  const size = cellSize(rect, metrics);
  if (!size) {
    return null;
  }
  const col = Math.floor((clientX - rect.left) / size.stepX);
  const row = Math.floor((clientY - rect.top) / size.stepY);
  return {
    col: Math.min(Math.max(col, 0), metrics.columns - 1),
    row: Math.max(row, 0),
  };
}

/**
 * placement → 容器相对像素矩形（绝对定位预览层用）。
 * rect 非法时六个值全为 0（预览层不可见，拖拽仍按格坐标推进）。
 */
export function placementRect(
  placement: Pick<PanelPlacement, 'x' | 'y' | 'w' | 'h'>,
  rect: GridRect,
  metrics: GridMetrics,
): { left: number; top: number; width: number; height: number } {
  const size = cellSize(rect, metrics);
  const cellW = size ? size.cellW : 0;
  return {
    left: placement.x * (cellW + metrics.gap),
    top: placement.y * (metrics.rowHeight + metrics.gap),
    width: placement.w * cellW + (placement.w - 1) * metrics.gap,
    height: placement.h * metrics.rowHeight + (placement.h - 1) * metrics.gap,
  };
}

/** 指针位移（像素）→ 格子增量（拖拽按增量平移，非绝对落点，手感稳定） */
export function pointerDeltaToCells(
  deltaX: number,
  deltaY: number,
  rect: GridRect,
  metrics: GridMetrics,
): { dCol: number; dRow: number } | null {
  const size = cellSize(rect, metrics);
  if (!size) {
    return null;
  }
  return {
    dCol: Math.round(deltaX / size.stepX),
    dRow: Math.round(deltaY / size.stepY),
  };
}