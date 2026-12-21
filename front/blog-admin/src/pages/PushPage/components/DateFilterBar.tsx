import { useEffect, useRef } from "react";
import type { CandidateDateOption } from "@/utils/push-dates";

interface DateFilterBarProps {
  options: CandidateDateOption[];
  selectedDate: string;
  disabled?: boolean;
  onSelect: (date: string) => void;
}

/**
 * 近 7 天候选日期切换条：
 * - 桌面端一行舒展展示，右侧附保留期说明；
 * - 移动端单行横向滑动，选中项自动滚动居中，保证触控面积与首屏空间。
 */
export default function DateFilterBar({
  options,
  selectedDate,
  disabled = false,
  onSelect,
}: DateFilterBarProps) {
  const activeButtonRef = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    activeButtonRef.current?.scrollIntoView({
      behavior: "smooth",
      inline: "center",
      block: "nearest",
    });
  }, [selectedDate]);

  return (
    <nav className="push-date-bar" aria-label="近7天候选日期筛选">
      <div className="push-date-bar__track" role="tablist">
        {options.map((option) => {
          const active = option.value === selectedDate;
          return (
            <button
              key={option.value}
              ref={active ? activeButtonRef : null}
              type="button"
              role="tab"
              aria-selected={active}
              className={`push-date-pill${active ? " push-date-pill--active" : ""}`}
              disabled={disabled && !active}
              onClick={() => {
                if (!active) {
                  onSelect(option.value);
                }
              }}
            >
              <span className="push-date-pill__label">{option.label}</span>
              <span className="push-date-pill__sub">{option.subLabel}</span>
            </button>
          );
        })}
      </div>
      <span className="push-date-bar__hint">候选图仅保留近 7 天</span>
    </nav>
  );
}
