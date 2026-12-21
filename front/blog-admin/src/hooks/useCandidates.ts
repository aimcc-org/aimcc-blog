import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { message } from "antd";
import { pushService } from "@/services/push";
import type { PushCandidate } from "@/types/push";
import { buildRecentCandidateDates } from "@/utils/push-dates";

/** 候选每页固定 20 张：原图较大，一次渲染太多会把瀑布流重排和连接数打满 */
const PAGE_SIZE = 20;

/** 近 7 天候选列表、日期切换、分页加载更多与收藏操作 */
export function useCandidates() {
  const dateOptions = useMemo(() => buildRecentCandidateDates(), []);
  const [selectedDate, setSelectedDate] = useState<string>(
    () => dateOptions[0].value,
  );
  const [candidates, setCandidates] = useState<PushCandidate[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState("");
  const [hasMore, setHasMore] = useState(false);
  const [pendingId, setPendingId] = useState<number | null>(null);
  const [collectedIds, setCollectedIds] = useState<number[]>([]);

  /** 刷新/切换日期时递增，只认最后一次请求，避免慢请求或上一天的分页结果覆盖当前视图 */
  const requestSeq = useRef(0);

  const fetchFirstPage = useCallback(async (targetDate: string) => {
    const seq = requestSeq.current + 1;
    requestSeq.current = seq;
    setLoading(true);
    setLoadingMore(false);
    setError("");
    try {
      const data = await pushService.listCandidates(1, PAGE_SIZE, targetDate);
      if (seq !== requestSeq.current) {
        return;
      }
      const records = data.records ?? [];
      setCandidates(records);
      setTotal(data.total ?? 0);
      setPage(1);
      setHasMore(records.length === PAGE_SIZE);
    } catch (cause) {
      if (seq === requestSeq.current) {
        setError(cause instanceof Error ? cause.message : "候选列表加载失败");
      }
    } finally {
      if (seq === requestSeq.current) {
        setLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    void fetchFirstPage(selectedDate);
  }, [fetchFirstPage, selectedDate]);

  const reload = useCallback(async () => {
    await fetchFirstPage(selectedDate);
  }, [fetchFirstPage, selectedDate]);

  const selectDate = useCallback((nextDate: string) => {
    setSelectedDate((current) => {
      if (current === nextDate) {
        return current;
      }
      setCandidates([]);
      setTotal(0);
      setPage(1);
      setHasMore(false);
      return nextDate;
    });
  }, []);

  /** 滚动到底部加载下一页，按 id 去重，并用 requestSeq 防止切换日期后的旧分页串入 */
  const loadMore = useCallback(async () => {
    if (loading || loadingMore || !hasMore) {
      return;
    }
    const seq = requestSeq.current;
    const nextPage = page + 1;
    setLoadingMore(true);
    try {
      const data = await pushService.listCandidates(
        nextPage,
        PAGE_SIZE,
        selectedDate,
      );
      if (seq !== requestSeq.current) {
        return;
      }
      const records = data.records ?? [];
      setCandidates((previous) => {
        const existingIds = new Set(previous.map((item) => item.id));
        const fresh = records.filter((item) => !existingIds.has(item.id));
        return [...previous, ...fresh];
      });
      setPage(nextPage);
      setHasMore(records.length === PAGE_SIZE);
    } catch (cause) {
      if (seq === requestSeq.current) {
        message.error(cause instanceof Error ? cause.message : "加载更多失败");
      }
    } finally {
      if (seq === requestSeq.current) {
        setLoadingMore(false);
      }
    }
  }, [loading, loadingMore, hasMore, page, selectedDate]);

  /** 收藏后卡片不移除，只在原地标记；刷新后已收藏项由后端不再返回 */
  const collect = useCallback(async (candidate: PushCandidate) => {
    setPendingId(candidate.id);
    try {
      await pushService.collect(candidate.id);
      setCollectedIds((ids) =>
        ids.includes(candidate.id) ? ids : [...ids, candidate.id],
      );
      message.success(
        `已收藏：${candidate.characterName}「${candidate.title}」`,
      );
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : "收藏失败");
    } finally {
      setPendingId(null);
    }
  }, []);

  const selectedDateOption = useMemo(
    () =>
      dateOptions.find((option) => option.value === selectedDate) ??
      dateOptions[0],
    [dateOptions, selectedDate],
  );

  return {
    dateOptions,
    selectedDate,
    selectedDateOption,
    candidates,
    total,
    loading,
    loadingMore,
    error,
    hasMore,
    pendingId,
    collectedIds,
    selectDate,
    reload,
    loadMore,
    collect,
  };
}
