import assert from "node:assert/strict";
import test from "node:test";
import {
  buildRecentCandidateDates,
  getShanghaiToday,
} from "../src/utils/push-dates.ts";
import { pushService } from "../src/services/push.ts";

function mockSession(t) {
  const entries = new Map([["aimcc.admin.token", "test-token"]]);
  const previous = Object.getOwnPropertyDescriptor(
    globalThis,
    "sessionStorage",
  );
  Object.defineProperty(globalThis, "sessionStorage", {
    configurable: true,
    value: {
      getItem: (key) => entries.get(key) ?? null,
      setItem: (key, value) => entries.set(key, value),
      removeItem: (key) => entries.delete(key),
    },
  });
  t.after(() => {
    if (previous) Object.defineProperty(globalThis, "sessionStorage", previous);
    else delete globalThis.sessionStorage;
  });
}

test("buildRecentCandidateDates returns 7 consecutive Shanghai dates in descending order", () => {
  // 2026-12-21T16:30:00Z 对应北京时间 2026-12-22 00:30:00（周二）
  const now = new Date("2026-12-21T16:30:00Z");
  assert.equal(getShanghaiToday(now), "2026-12-22");

  const options = buildRecentCandidateDates(now);
  assert.equal(options.length, 7);
  assert.deepEqual(
    options.map((item) => item.value),
    [
      "2026-12-22",
      "2026-12-21",
      "2026-12-20",
      "2026-12-19",
      "2026-12-18",
      "2026-12-17",
      "2026-12-16",
    ],
  );
  assert.equal(options[0].label, "今天");
  assert.equal(options[0].subLabel, "12-22");
  assert.equal(options[0].isToday, true);
  assert.equal(options[1].label, "昨天");
  assert.equal(options[2].label, "前天");
  assert.equal(options[3].label, "12-19");
  assert.equal(options[3].subLabel, "周六");
  assert.equal(options[6].label, "12-16");
  assert.equal(options[6].subLabel, "周三");
});

test("buildRecentCandidateDates handles year boundary correctly", () => {
  const now = new Date("2027-01-02T04:00:00Z"); // 北京时间 2027-01-02 12:00
  const options = buildRecentCandidateDates(now);
  assert.equal(options[0].value, "2027-01-02");
  assert.equal(options[1].value, "2027-01-01");
  assert.equal(options[2].value, "2026-12-31");
  assert.equal(options[6].value, "2026-12-27");
});

test("pushService.listCandidates passes date query parameter when provided", async (t) => {
  mockSession(t);
  const requestedUrls = [];
  t.mock.method(globalThis, "fetch", async (url) => {
    requestedUrls.push(String(url));
    return Response.json({
      code: 200,
      data: { records: [], total: 0, current: 1, size: 20 },
    });
  });

  await pushService.listCandidates(1, 20, "2026-12-20");
  await pushService.listCandidates(2, 20);

  assert.equal(
    requestedUrls[0],
    "/api/admin/push/candidates?page=1&size=20&date=2026-12-20",
  );
  assert.equal(requestedUrls[1], "/api/admin/push/candidates?page=2&size=20");
});
