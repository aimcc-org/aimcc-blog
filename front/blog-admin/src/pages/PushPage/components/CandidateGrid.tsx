import { Button, Empty, Image, Spin, Tag, Typography } from "antd";
import { useEffect, useMemo, useRef, useState } from "react";
import type { PushCandidate } from "@/types/push";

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

/** 图片真实比例拿到前的兜底骨架比例，避免加载时高度为 0 */
const FALLBACK_RATIO = "3 / 4";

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

/** 按顺序轮询把卡片固定分到各列；只依赖下标，追加时旧卡片不会换列 */
function distributeToColumns<T>(items: T[], columnCount: number): T[][] {
  const columns: T[][] = Array.from({ length: columnCount }, () => []);
  items.forEach((item, index) => {
    columns[index % columnCount].push(item);
  });
  return columns;
}

function CandidateCard({
  candidate,
  collected,
  pending,
  onCollect,
}: CandidateCardProps) {
  // 图片加载后用真实宽高比替换兜底比例，既不裁切画面，也不留固定框空白
  const [ratio, setRatio] = useState<string | null>(null);

  return (
    <figure className="push-card">
      <div
        className="push-card__media"
        style={{ aspectRatio: ratio ?? FALLBACK_RATIO }}
      >
        <Image
          className="push-card__image"
          src={candidate.imageUrl}
          alt={candidate.title}
          loading="lazy"
          onLoad={(event) => {
            const image = event.currentTarget;
            if (image.naturalWidth > 0 && image.naturalHeight > 0) {
              setRatio(`${image.naturalWidth} / ${image.naturalHeight}`);
            }
          }}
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
  const [columnCount, setColumnCount] = useState(1);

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
    () => distributeToColumns(candidates, columnCount),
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
    return (
      <div className="push-admin__state">
        <Empty description="今天还没有候选图，点右上角刷新或等抓图任务跑一轮" />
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
