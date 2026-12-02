import { describe, expect, it } from 'vitest';
import { cellSize, metricsFor, placementRect, pointerDeltaToCells, pointerToCell, type GridRect } from './layout.geometry';

const RECT: GridRect = { left: 0, top: 0, width: 400, height: 600 };

describe('栅格几何换算（拖拽落点/预览定位的纯函数基础）', () => {
  it('cellSize：12 列 400px → 单元格宽含间距步进', () => {
    const m = metricsFor(12); // gap=12, rowHeight=72
    const size = cellSize(RECT, m)!;
    expect(size.cellW).toBeCloseTo((400 - 12 * 11) / 12, 5);
    expect(size.stepX).toBeCloseTo(size.cellW + 12, 5);
    expect(size.stepY).toBe(84);
  });

  it('宽度不可用（jsdom/隐藏态）→ null，调用方保持原位', () => {
    expect(cellSize({ left: 0, top: 0, width: 0, height: 0 }, metricsFor(12))).toBeNull();
    expect(pointerToCell(10, 10, { left: 0, top: 0, width: 0, height: 0 }, metricsFor(12))).toBeNull();
  });

  it('pointerToCell：列按步进取整、行按行高步进、越界钳制', () => {
    const m = metricsFor(4); // cellW=(400-36)/4=91, stepX=103
    expect(pointerToCell(0, 0, RECT, m)).toEqual({ col: 0, row: 0 });
    expect(pointerToCell(103, 84, RECT, m)).toEqual({ col: 1, row: 1 });
    expect(pointerToCell(102, 0, RECT, m)).toEqual({ col: 0, row: 0 }); // 间距归属前一格
    expect(pointerToCell(9999, 9999, RECT, m)).toEqual({ col: 3, row: 119 }); // 行不设高度上界（grid-auto-rows）
    expect(pointerToCell(-50, -50, RECT, m)).toEqual({ col: 0, row: 0 });
  });

  it('pointerDeltaToCells：像素位移四舍五入到格增量', () => {
    const m = metricsFor(4);
    expect(pointerDeltaToCells(103, 84, RECT, m)).toEqual({ dCol: 1, dRow: 1 });
    expect(pointerDeltaToCells(206, 168, RECT, m)).toEqual({ dCol: 2, dRow: 2 });
    expect(pointerDeltaToCells(50, 20, RECT, m)).toEqual({ dCol: 0, dRow: 0 });
  });

  it('placementRect：placement → 容器相对像素矩形', () => {
    const m = metricsFor(4);
    const rect = placementRect({ x: 1, y: 1, w: 2, h: 2 }, RECT, m);
    expect(rect.left).toBeCloseTo(103, 5);
    expect(rect.top).toBeCloseTo(84, 5);
    expect(rect.width).toBeCloseTo(2 * 91 + 12, 5);
    expect(rect.height).toBeCloseTo(2 * 72 + 12, 5);
  });
});