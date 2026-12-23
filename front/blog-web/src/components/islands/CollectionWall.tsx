import "./styles/collection-wall.less";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  DEFAULT_ASPECT_HEIGHT,
  distributeToShortestColumns,
  estimateCardHeight,
} from "../../lib/masonry";

/** 每页固定 20 条：图都是原图，一次拉太多会把带宽和浏览器连接打满 */
const PAGE_SIZE = 20;

/** 无限滚动最多累计加载的条数，超过后提示用角色缩小范围，避免 DOM 无限增长 */
const MAX_LOADED = 1000;

/** 标签上的「全部」不是真角色，用 0 占位 */
const ALL_CHARACTERS = 0;

/** 列数断点按瀑布流容器宽度划分；收藏墙卡片更密，宽屏最多 5 列。
 *  阈值由旧视口断点 640/1024/1440 扣除 .cw 左右各 16px 内边距换算 */
const COLUMN_BREAKPOINTS: ReadonlyArray<{
  minWidth: number;
  columns: number;
}> = [
  { minWidth: 1408, columns: 5 },
  { minWidth: 992, columns: 4 },
  { minWidth: 608, columns: 3 },
];

/** 窄屏（手机）默认两列 */
const DEFAULT_COLUMN_COUNT = 2;

const apiBase =
  import.meta.env.PUBLIC_API_BASE_URL?.replace(/\/$/, "") ??
  (typeof window === "undefined" ? "" : "/api");

interface Collection {
  id: number;
  characterId: number;
  characterName: string;
  series: string;
  title: string;
  artistName: string;
  imageUrl: string;
  thumbUrl?: string;
  /** 真实显示宽高（后端已按 EXIF 修正），历史数据可能为 null，前端回退 3/4 */
  width?: number | null;
  height?: number | null;
  pageUrl: string;
  collectedAt: string;
}

interface Character {
  id: number;
  code: string;
  name: string;
  series: string;
  sort: number;
  enabled: number;
}

interface PageResult<T> {
  records: T[];
  total: number;
}

interface ApiResult<T> {
  code: number;
  message: string;
  data: T;
}

/** 后端返回的图片地址带 /api 前缀，这里剥掉再拼一次，避免重复 */
function imageSource(imageUrl: string) {
  return apiBase + imageUrl.replace(/^\/api/, "");
}

/** 收藏时间是 ISO 串，页面上只留到分钟 */
function formatTime(collectedAt: string) {
  if (!collectedAt) {
    return "";
  }
  return collectedAt.replace("T", " ").slice(0, 16);
}

/** 根据容器宽度计算列数：宽屏 5/4 列、中屏 3 列、手机 2 列 */
function computeColumnCount(width: number): number {
  for (const breakpoint of COLUMN_BREAKPOINTS) {
    if (width >= breakpoint.minWidth) {
      return breakpoint.columns;
    }
  }
  return DEFAULT_COLUMN_COUNT;
}

/** 网格槽位：真实收藏卡或加载骨架，统一参与定列分发 */
type GridSlot =
  | { kind: "item"; key: string; item: Collection; index: number }
  | { kind: "skeleton"; key: string };

interface CollectionCardProps {
  item: Collection;
  onOpen: () => void;
}

function CollectionCard({ item, onOpen }: CollectionCardProps) {
  return (
    <figure className="cw__card" onClick={onOpen}>
      <img
        className="cw__image"
        src={imageSource(item.thumbUrl || item.imageUrl)}
        alt={item.title}
        loading="lazy"
        decoding="async"
        style={
          item.width && item.height
            ? { aspectRatio: `${item.width} / ${item.height}` }
            : undefined
        }
      />
      {item.characterName && (
        <figcaption className="cw__badge">{item.characterName}</figcaption>
      )}
    </figure>
  );
}

export default function CollectionWall() {
  const [characters, setCharacters] = useState<Character[]>([]);
  const [tagQuery, setTagQuery] = useState("");
  const [activeId, setActiveId] = useState<number>(ALL_CHARACTERS);

  const [collections, setCollections] = useState<Collection[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [hasMore, setHasMore] = useState(false);
  const [reachedLimit, setReachedLimit] = useState(false);

  /** 大图预览当前下标，null 表示关闭 */
  const [previewIndex, setPreviewIndex] = useState<number | null>(null);

  /** 连续切换角色时只认最后一次请求，避免旧结果覆盖新结果 */
  const requestSeq = useRef(0);
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const gridRef = useRef<HTMLDivElement | null>(null);
  const [columnCount, setColumnCount] = useState(DEFAULT_COLUMN_COUNT);

  useEffect(() => {
    let ignored = false;

    async function loadCharacters() {
      try {
        const response = await fetch(`${apiBase}/push/characters`);
        const body = (await response.json()) as ApiResult<Character[]>;
        if (ignored || body.code !== 200) {
          return;
        }
        setCharacters(body.data ?? []);
      } catch {
        // 角色加载失败不阻塞看图，标签区留空即可
      }
    }

    void loadCharacters();
    return () => {
      ignored = true;
    };
  }, []);

  const loadPage = useCallback(
    async (characterId: number, targetPage: number, replace: boolean) => {
      const seq = requestSeq.current + 1;
      requestSeq.current = seq;
      setLoading(true);
      setError("");

      try {
        const query = new URLSearchParams({
          page: String(targetPage),
          size: String(PAGE_SIZE),
        });
        if (characterId !== ALL_CHARACTERS) {
          query.set("characterId", String(characterId));
        }

        const response = await fetch(
          `${apiBase}/push/collections?${query.toString()}`,
        );
        const body = (await response.json()) as ApiResult<
          PageResult<Collection>
        >;

        if (seq !== requestSeq.current) {
          return;
        }
        if (body.code !== 200) {
          setError(body.message || "收藏列表加载失败");
          return;
        }

        const records = body.data?.records ?? [];
        setTotal(body.data?.total ?? 0);
        setCollections((previous) => {
          if (replace) {
            return records;
          }
          const existingIds = new Set(previous.map((item) => item.id));
          const fresh = records.filter((item) => !existingIds.has(item.id));
          return [...previous, ...fresh];
        });
        setPage(targetPage);

        const loadedCount = targetPage * PAGE_SIZE;
        const moreByPage = records.length === PAGE_SIZE;
        const overLimit = loadedCount >= MAX_LOADED;
        setReachedLimit(moreByPage && overLimit);
        setHasMore(moreByPage && !overLimit);
      } catch {
        if (seq === requestSeq.current) {
          setError("网络异常，收藏列表没有加载出来");
        }
      } finally {
        if (seq === requestSeq.current) {
          setLoading(false);
        }
      }
    },
    [],
  );

  // 切换角色时回到第一页并清空旧列表，避免加载骨架屏挂在旧角色图片下方
  useEffect(() => {
    setPreviewIndex(null);
    setCollections([]);
    setHasMore(false);
    setReachedLimit(false);
    void loadPage(activeId, 1, true);
  }, [activeId, loadPage]);

  const loadMore = useCallback(() => {
    if (loading || !hasMore) {
      return;
    }
    void loadPage(activeId, page + 1, false);
  }, [loading, hasMore, activeId, page, loadPage]);

  // 哨兵进入视口附近时自动加载下一页
  useEffect(() => {
    const sentinel = sentinelRef.current;
    if (!sentinel) {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries[0]?.isIntersecting) {
          loadMore();
        }
      },
      { rootMargin: "400px" },
    );
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [loadMore]);

  // 大图预览的键盘操作
  useEffect(() => {
    if (previewIndex === null) {
      return;
    }

    function handleKey(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setPreviewIndex(null);
      } else if (event.key === "ArrowRight") {
        setPreviewIndex((current) => {
          if (current === null) {
            return current;
          }
          return Math.min(collections.length - 1, current + 1);
        });
      } else if (event.key === "ArrowLeft") {
        setPreviewIndex((current) => {
          if (current === null) {
            return current;
          }
          return Math.max(0, current - 1);
        });
      }
    }

    window.addEventListener("keydown", handleKey);
    return () => window.removeEventListener("keydown", handleKey);
  }, [previewIndex, collections.length]);

  // 列数跟随网格容器实际宽度（窗口缩放、布局变化都会触发）
  useEffect(() => {
    const grid = gridRef.current;
    if (!grid) {
      return;
    }
    const update = () => setColumnCount(computeColumnCount(grid.clientWidth));
    update();
    const observer = new ResizeObserver(update);
    observer.observe(grid);
    return () => observer.disconnect();
  }, []);

  // 真实卡片后接加载骨架，统一按顺序定列；追加页时旧卡片下标不变，不会跨列移动
  const slots = useMemo<GridSlot[]>(() => {
    const nextSlots: GridSlot[] = collections.map((item, index) => ({
      kind: "item",
      key: `item-${item.id}`,
      item,
      index,
    }));
    if (loading) {
      for (
        let skeletonIndex = 0;
        skeletonIndex < PAGE_SIZE;
        skeletonIndex += 1
      ) {
        nextSlots.push({
          kind: "skeleton",
          key: `skeleton-${skeletonIndex}`,
        });
      }
    }
    return nextSlots;
  }, [collections, loading]);

  const columns = useMemo(
    () =>
      distributeToShortestColumns(slots, columnCount, (slot) =>
        slot.kind === "skeleton"
          ? DEFAULT_ASPECT_HEIGHT
          : estimateCardHeight(slot.item),
      ),
    [slots, columnCount],
  );

  const keyword = tagQuery.trim().toLowerCase();
  const visibleCharacters = characters.filter((character) => {
    if (keyword === "") {
      return true;
    }
    return [character.name, character.code, character.series].some((value) =>
      (value ?? "").toLowerCase().includes(keyword),
    );
  });

  const previewItem =
    previewIndex !== null ? collections[previewIndex] : undefined;

  return (
    <section className="cw">
      <header className="cw__header">
        <h1 className="cw__title">收藏墙</h1>
        <span className="cw__count">{total} 张</span>
      </header>

      <div className="cw__tagbar">
        <input
          className="cw__search"
          placeholder="搜索角色（名字 / 代号 / 作品）"
          value={tagQuery}
          onChange={(event) => setTagQuery(event.target.value)}
        />
      </div>

      <div className="cw__tags">
        <button
          type="button"
          className={
            activeId === ALL_CHARACTERS ? "cw__tag cw__tag--on" : "cw__tag"
          }
          onClick={() => setActiveId(ALL_CHARACTERS)}
        >
          全部
        </button>
        {visibleCharacters.map((character) => (
          <button
            key={character.id}
            type="button"
            className={
              activeId === character.id ? "cw__tag cw__tag--on" : "cw__tag"
            }
            title={character.series}
            onClick={() => setActiveId(character.id)}
          >
            {character.name}
          </button>
        ))}
        {visibleCharacters.length === 0 && (
          <span className="cw__hint">没找到这个角色</span>
        )}
      </div>

      {error && <p className="cw__error">{error}</p>}

      {!loading && collections.length === 0 && !error && (
        <p className="cw__empty">这个角色还没有收藏的图。</p>
      )}

      <div className="cw__grid" ref={gridRef}>
        {columns.map((column, columnIndex) => (
          <div className="cw__column" key={columnIndex}>
            {column.map((slot) => {
              if (slot.kind === "skeleton") {
                return <div className="cw__skeleton" key={slot.key} />;
              }
              return (
                <CollectionCard
                  key={slot.key}
                  item={slot.item}
                  onOpen={() => setPreviewIndex(slot.index)}
                />
              );
            })}
          </div>
        ))}
      </div>

      <div ref={sentinelRef} className="cw__sentinel" />

      {reachedLimit && (
        <p className="cw__hint">
          已加载 {MAX_LOADED} 张，用上方角色标签缩小范围。
        </p>
      )}
      {!hasMore && !loading && collections.length > 0 && !reachedLimit && (
        <p className="cw__hint cw__end">已经到底啦</p>
      )}

      {previewItem && previewIndex !== null && (
        <div
          className="cw-viewer"
          role="dialog"
          aria-modal="true"
          onClick={() => setPreviewIndex(null)}
        >
          <button
            type="button"
            className="cw-viewer__close"
            aria-label="关闭"
            onClick={() => setPreviewIndex(null)}
          >
            ×
          </button>

          {previewIndex > 0 && (
            <button
              type="button"
              className="cw-viewer__nav cw-viewer__nav--prev"
              aria-label="上一张"
              onClick={(event) => {
                event.stopPropagation();
                setPreviewIndex(previewIndex - 1);
              }}
            >
              ‹
            </button>
          )}

          <figure
            className="cw-viewer__body"
            onClick={(event) => event.stopPropagation()}
          >
            <img
              className="cw-viewer__image"
              src={imageSource(previewItem.imageUrl)}
              alt={previewItem.title}
            />
            <figcaption className="cw-viewer__meta">
              <span>{previewItem.characterName}</span>
              {previewItem.title && <span>{previewItem.title}</span>}
              {previewItem.artistName && <span>{previewItem.artistName}</span>}
              {previewItem.collectedAt && (
                <span>{formatTime(previewItem.collectedAt)}</span>
              )}
              {previewItem.pageUrl && (
                <a href={previewItem.pageUrl} target="_blank" rel="noreferrer">
                  pixiv ↗
                </a>
              )}
            </figcaption>
          </figure>

          {previewIndex < collections.length - 1 && (
            <button
              type="button"
              className="cw-viewer__nav cw-viewer__nav--next"
              aria-label="下一张"
              onClick={(event) => {
                event.stopPropagation();
                setPreviewIndex(previewIndex + 1);
              }}
            >
              ›
            </button>
          )}
        </div>
      )}
    </section>
  );
}
