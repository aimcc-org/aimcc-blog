/** 无宽高时的默认占位高宽比（对应 CSS aspect-ratio: 3 / 4） */
export const DEFAULT_ASPECT_HEIGHT = 4 / 3;

export interface SizedItem {
  width?: number | null;
  height?: number | null;
}

/**
 * 估算单张卡片在「列宽 = 1」时的归一化高度。
 * extraHeight 用于计入卡片底部的文字/操作区高度，使最短列估算更贴近真实渲染高度。
 */
export function estimateCardHeight(item: SizedItem, extraHeight = 0): number {
  const hasSize =
    typeof item.width === "number" &&
    typeof item.height === "number" &&
    item.width > 0 &&
    item.height > 0;
  const mediaHeight = hasSize
    ? (item.height as number) / (item.width as number)
    : DEFAULT_ASPECT_HEIGHT;
  return mediaHeight + extraHeight;
}

/**
 * 最短列优先分发：
 * 顺序遍历卡片，每次放进当前累计高度最矮的一列（同高时优先左侧）。
 * 因为计算只依赖前缀顺序，追加下一页时已有卡片不会跨列移动。
 */
export function distributeToShortestColumns<T>(
  items: readonly T[],
  columnCount: number,
  getHeight: (item: T) => number,
): T[][] {
  const safeColumnCount = Math.max(1, Math.floor(columnCount));
  const columns: T[][] = Array.from({ length: safeColumnCount }, () => []);
  const columnHeights: number[] = Array.from(
    { length: safeColumnCount },
    () => 0,
  );

  for (const item of items) {
    let shortestIndex = 0;
    for (let index = 1; index < safeColumnCount; index += 1) {
      if (columnHeights[index] < columnHeights[shortestIndex]) {
        shortestIndex = index;
      }
    }
    columns[shortestIndex].push(item);
    columnHeights[shortestIndex] += Math.max(0.01, getHeight(item));
  }

  return columns;
}
