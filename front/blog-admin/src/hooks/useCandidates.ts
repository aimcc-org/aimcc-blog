import { useCallback, useEffect, useState } from "react";
import { message } from "antd";
import { pushService } from "@/services/push";
import type { PushCandidate } from "@/types/push";

/** 今日候选列表与收藏操作 */
export function useCandidates() {
  const [candidates, setCandidates] = useState<PushCandidate[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [pendingId, setPendingId] = useState<number | null>(null);
  const [collectedIds, setCollectedIds] = useState<number[]>([]);

  const reload = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const data = await pushService.listCandidates();
      setCandidates(data ?? []);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "候选列表加载失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void reload();
  }, [reload]);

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

  return {
    candidates,
    loading,
    error,
    pendingId,
    collectedIds,
    reload,
    collect,
  };
}
