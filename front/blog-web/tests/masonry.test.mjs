import assert from "node:assert/strict";
import test from "node:test";
import {
  DEFAULT_ASPECT_HEIGHT,
  distributeToShortestColumns,
  estimateCardHeight,
} from "../src/lib/masonry.ts";

test("estimateCardHeight falls back to 4/3 when dimensions are missing", () => {
  assert.equal(estimateCardHeight({ width: 800, height: 1200 }), 1.5);
  assert.equal(
    estimateCardHeight({ width: undefined, height: undefined }),
    DEFAULT_ASPECT_HEIGHT,
  );
});

test("distributeToShortestColumns places items into the shortest column stably", () => {
  const page1 = [
    { id: 1, width: 100, height: 300 },
    { id: 2, width: 200, height: 100 },
    { id: 3, width: 200, height: 100 },
  ];
  const cols1 = distributeToShortestColumns(page1, 2, (item) =>
    estimateCardHeight(item),
  );
  assert.deepEqual(
    cols1.map((col) => col.map((item) => item.id)),
    [[1], [2, 3]],
  );

  const cols2 = distributeToShortestColumns(
    [...page1, { id: 4, width: 100, height: 200 }],
    2,
    (item) => estimateCardHeight(item),
  );
  assert.deepEqual(
    cols2.map((col) => col.map((item) => item.id)),
    [[1], [2, 3, 4]],
  );
});
