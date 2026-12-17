import { Button, Empty, Image, Spin, Tag, Typography } from "antd";
import { useEffect, useRef } from "react";
import type { PushCandidate } from "@/types/push";

interface CandidateGridProps {
  candidates: PushCandidate[];
  loading: boolean;
  loadingMore: boolean;
  hasMore: boolean;
  pendingId: number | null;
  collectedIds: number[];
  onCollect: (candidate: PushCandidate) => void;
  onLoadMore: () => void;
}

/** 候选瀑布流：图片统一高度裁切，滚动到底自动加载下一页 */
export default function CandidateGrid({
  candidates,
  loading,
  loadingMore,
  hasMore,
  pendingId,
  collectedIds,
  onCollect,
  onLoadMore,
}: CandidateGridProps) {
  const sentinelRef = useRef<HTMLDivElement | null>(null);

  // 哨兵进入视口附近时加载下一页；loading/hasMore 由 hook 兜底防重
  useEffect(() => {
    const sentinel = sentinelRef.current;
    if (!sentinel || !hasMore) {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries[0]?.isIntersecting) {
          onLoadMore();
        }
      },
      { rootMargin: "400px" },
    );
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [hasMore, onLoadMore]);

  if (loading) {
    return (
      <div className="push-admin__state">
        <Spin size="large" />
      </div>
    );
  }

  if (candidates.length === 0) {
    return (
      <div className="push-admin__state">
        <Empty description="今天还没有候选图，点右上角刷新或等抓图任务跑一轮" />
      </div>
    );
  }

  return (
    <>
      <div className="push-grid">
        {candidates.map((candidate) => {
          const collected = collectedIds.includes(candidate.id);
          return (
            <figure className="push-card" key={candidate.id}>
              <Image
                className="push-card__image"
                src={candidate.imageUrl}
                alt={candidate.title}
                loading="lazy"
              />
              <figcaption className="push-card__body">
                <div className="push-card__name">{candidate.characterName}</div>
                <Typography.Paragraph
                  className="push-card__title"
                  ellipsis={{ rows: 2 }}
                  title={candidate.title}
                >
                  {candidate.title}
                </Typography.Paragraph>
                <div className="push-card__meta">
                  {candidate.artistName ? `画师：${candidate.artistName}` : ""}
                </div>
                <div className="push-card__actions">
                  {collected ? (
                    <Tag color="green" style={{ marginInlineEnd: 0 }}>
                      已收藏
                    </Tag>
                  ) : (
                    <Button
                      type="primary"
                      size="small"
                      loading={pendingId === candidate.id}
                      onClick={() => onCollect(candidate)}
                    >
                      收藏
                    </Button>
                  )}
                  {candidate.pageUrl && (
                    <a
                      href={candidate.pageUrl}
                      target="_blank"
                      rel="noreferrer"
                    >
                      原帖 ↗
                    </a>
                  )}
                </div>
              </figcaption>
            </figure>
          );
        })}
      </div>

      <div ref={sentinelRef} className="push-load-sentinel" />
      <div className="push-load-state">
        {loadingMore && (
          <>
            <Spin size="small" />
            <span>加载中…</span>
          </>
        )}
        {!hasMore && !loadingMore && <span>已经到底啦</span>}
      </div>
    </>
  );
}
