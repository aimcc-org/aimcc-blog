import assert from "node:assert/strict";
import test from "node:test";
import {
  DEFAULT_ASPECT_HEIGHT,
  distributeToShortestColumns,
  estimateCardHeight,
} from "../src/utils/masonry.ts";

test("estimateCardHeight computes normalized height and falls back to 4/3", () => {
  assert.equal(estimateCardHeight({ width: 1000, height: 2000 }), 2);
  assert.equal(estimateCardHeight({ width: 1600, height: 800 }, 0.5), 1);
  assert.equal(
    estimateCardHeight({ width: null, height: null }),
    DEFAULT_ASPECT_HEIGHT,
  );
  assert.equal(
    estimateCardHeight({ width: 0, height: 500 }),
    DEFAULT_ASPECT_HEIGHT,
  );
});

test("distributeToShortestColumns balances tall and wide cards across columns", () => {
  const items = [
    { id: 1, width: 100, height: 300 }, // h = 3.0 -> col 0
    { id: 2, width: 200, height: 100 }, // h = 0.5 -> col 1
    { id: 3, width: 200, height: 100 }, // h = 0.5 -> col 1 (0.5 < 3.0)
    { id: 4, width: 200, height: 100 }, // h = 0.5 -> col 1 (1.0 < 3.0)
  ];
  const columns = distributeToShortestColumns(items, 2, (item) =>
    estimateCardHeight(item),
  );
  assert.deepEqual(
    columns.map((col) => col.map((item) => item.id)),
    [[1], [2, 3, 4]],
  );
});

test("appending next page keeps existing items in their exact columns", () => {
  const page1 = [
    { id: 1, width: 100, height: 220 },
    { id: 2, width: 200, height: 100 },
    { id: 3, width: 100, height: 150 },
    { id: 4, width: 100, height: 180 },
  ];
  const page2 = [
    { id: 5, width: 200, height: 100 },
    { id: 6, width: 100, height: 250 },
  ];

  const firstColumns = distributeToShortestColumns(page1, 3, (item) =>
    estimateCardHeight(item, 0.45),
  );
  const combinedColumns = distributeToShortestColumns(
    [...page1, ...page2],
    3,
    (item) => estimateCardHeight(item, 0.45),
  );

  for (let col = 0; col < 3; col += 1) {
    const beforeIds = firstColumns[col].map((item) => item.id);
    const afterPrefixIds = combinedColumns[col]
      .slice(0, beforeIds.length)
      .map((item) => item.id);
    assert.deepEqual(afterPrefixIds, beforeIds);
  }
});
