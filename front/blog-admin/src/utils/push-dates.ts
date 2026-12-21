export interface CandidateDateOption {
  /** 传给后端的 ISO 日期，如 "2026-12-21" */
  value: string;
  /** 月-日简写，如 "12-21" */
  shortDate: string;
  /** 按钮主标题：今天 / 昨天 / 前天 / MM-DD */
  label: string;
  /** 按钮副标题：MM-DD 或 周一~周日 */
  subLabel: string;
  /** 文案展示名：今天 / 昨天 / 前天 / 12-18 */
  displayName: string;
  /** 是否为今天（北京时间） */
  isToday: boolean;
}

/** 候选图在后端保留 7 天，前端仅提供近 7 天查询 */
export const CANDIDATE_RETENTION_DAYS = 7;

const WEEKDAY_LABELS = ["周日", "周一", "周二", "周三", "周四", "周五", "周六"];

const SHANGHAI_DATE_FORMATTER = new Intl.DateTimeFormat("en-CA", {
  timeZone: "Asia/Shanghai",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
});

function pad2(value: number): string {
  return String(value).padStart(2, "0");
}

/** 获取北京时间对应的 YYYY-MM-DD，与后端 ZoneId.of("Asia/Shanghai") 口径一致 */
export function getShanghaiToday(now: Date = new Date()): string {
  return SHANGHAI_DATE_FORMATTER.format(now);
}

/** 生成从今天（北京时间）往前共 days 天的日期选项，按时间倒序排列 */
export function buildRecentCandidateDates(
  now: Date = new Date(),
  days: number = CANDIDATE_RETENTION_DAYS,
): CandidateDateOption[] {
  const todayStr = getShanghaiToday(now);
  const [year, month, day] = todayStr.split("-").map(Number);
  const baseUtcMs = Date.UTC(year, month - 1, day);
  const dayMs = 24 * 60 * 60 * 1000;

  const options: CandidateDateOption[] = [];
  for (let offset = 0; offset < days; offset += 1) {
    const current = new Date(baseUtcMs - offset * dayMs);
    const y = current.getUTCFullYear();
    const m = pad2(current.getUTCMonth() + 1);
    const d = pad2(current.getUTCDate());
    const value = `${y}-${m}-${d}`;
    const shortDate = `${m}-${d}`;
    const weekday = WEEKDAY_LABELS[current.getUTCDay()];

    if (offset === 0) {
      options.push({
        value,
        shortDate,
        label: "今天",
        subLabel: shortDate,
        displayName: "今天",
        isToday: true,
      });
    } else if (offset === 1) {
      options.push({
        value,
        shortDate,
        label: "昨天",
        subLabel: shortDate,
        displayName: "昨天",
        isToday: false,
      });
    } else if (offset === 2) {
      options.push({
        value,
        shortDate,
        label: "前天",
        subLabel: shortDate,
        displayName: "前天",
        isToday: false,
      });
    } else {
      options.push({
        value,
        shortDate,
        label: shortDate,
        subLabel: weekday,
        displayName: shortDate,
        isToday: false,
      });
    }
  }
  return options;
}
