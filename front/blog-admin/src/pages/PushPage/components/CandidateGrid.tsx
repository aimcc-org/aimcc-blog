import { Button, Empty, Image, Spin, Tag, Typography } from "antd";
import { useEffect, useMemo, useRef, useState } from "react";
import type { CSSProperties } from "react";
import type { PushCandidate } from "@/types/push";
import {
  distributeToShortestColumns,
  estimateCardHeight,
} from "@/utils/masonry";

/** 候选卡片底部文字与操作区占列宽的近似比例，用于平衡最短列高度 */
const CARD_FOOTER_HEIGHT_RATIO = 0.45;

/** 列数断点按瀑布流容器实际宽度划分，与旧版响应式列数保持一致 */
const COLUMN_BREAKPOINTS: ReadonlyArray<{
  minWidth: number;
  columns: number;
}> = [
  { minWidth: 1200, columns: 4 },
  { minWidth: 768, columns: 3 },
];

/** 窄屏（手机）默认两列 */
const DEFAULT_COLUMN_COUNT = 2;

interface CandidateGridProps {
  candidates: PushCandidate[];
  isToday: boolean;
  dateLabel: string;
  loading: boolean;
  loadingMore: boolean;
  hasMore: boolean;
  pendingId: number | null;
  collectedIds: number[];
  onCollect: (candidate: PushCandidate) => void;
  onLoadMore: () => void;
}

interface CandidateCardProps {
  candidate: PushCandidate;
  collected: boolean;
  pending: boolean;
  onCollect: (candidate: PushCandidate) => void;
}

/** 根据容器宽度计算瀑布流列数：宽屏 4 列、中屏 3 列、手机 2 列 */
function computeColumnCount(width: number): number {
  for (const breakpoint of COLUMN_BREAKPOINTS) {
    if (width >= breakpoint.minWidth) {
      return breakpoint.columns;
    }
  }
  return DEFAULT_COLUMN_COUNT;
}

function CandidateCard({
  candidate,
  collected,
  pending,
  onCollect,
}: CandidateCardProps) {
  // 有真实宽高时通过 CSS 变量覆盖样式里的 3/4 兜底；没有就不设变量
  const aspectRatio =
    candidate.width && candidate.height
      ? `${candidate.width} / ${candidate.height}`
      : undefined;

  return (
    <figure className="push-card">
      <div
        className="push-card__media"
        style={
          aspectRatio
            ? ({ "--push-ar": aspectRatio } as CSSProperties)
            : undefined
        }
      >
        <Image
          className="push-card__image"
          src={candidate.thumbUrl || candidate.imageUrl}
          preview={{ src: candidate.imageUrl }}
          alt={candidate.title}
          loading="lazy"
        />
      </div>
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
              loading={pending}
              onClick={() => onCollect(candidate)}
            >
              收藏
            </Button>
          )}
          {candidate.pageUrl && (
            <a href={candidate.pageUrl} target="_blank" rel="noreferrer">
              原帖 ↗
            </a>
          )}
        </div>
      </figcaption>
    </figure>
  );
}

/** 候选瀑布流：原比例定列分发，滚动到底自动加载下一页 */
export default function CandidateGrid({
  candidates,
  isToday,
  dateLabel,
  loading,
  loadingMore,
  hasMore,
  pendingId,
  collectedIds,
  onCollect,
  onLoadMore,
}: CandidateGridProps) {
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const gridRef = useRef<HTMLDivElement | null>(null);
  const [columnCount, setColumnCount] = useState(DEFAULT_COLUMN_COUNT);

  const hasItems = candidates.length > 0;

  // 列数跟随容器实际宽度（侧边栏折叠、窗口缩放都会触发）
  useEffect(() => {
    if (!hasItems) {
      return;
    }
    const grid = gridRef.current;
    if (!grid) {
      return;
    }
    const update = () => setColumnCount(computeColumnCount(grid.clientWidth));
    update();
    const observer = new ResizeObserver(update);
    observer.observe(grid);
    return () => observer.disconnect();
  }, [hasItems]);

  const columns = useMemo(
    () =>
      distributeToShortestColumns(candidates, columnCount, (candidate) =>
        estimateCardHeight(candidate, CARD_FOOTER_HEIGHT_RATIO),
      ),
    [candidates, columnCount],
  );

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
    const emptyText = isToday
      ? "今天还没有候选图，点右上角刷新或等抓图任务跑一轮"
      : `${dateLabel}没有待看候选图（可能已全部收藏或当天未抓取）`;
    return (
      <div className="push-admin__state">
        <Empty description={emptyText} />
      </div>
    );
  }

  return (
    <>
      <div className="push-grid" ref={gridRef}>
        {columns.map((column, columnIndex) => (
          <div className="push-grid__column" key={columnIndex}>
            {column.map((candidate) => (
              <CandidateCard
                key={candidate.id}
                candidate={candidate}
                collected={collectedIds.includes(candidate.id)}
                pending={pendingId === candidate.id}
                onCollect={onCollect}
              />
            ))}
          </div>
        ))}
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
