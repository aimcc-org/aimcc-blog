import "./styles/collection-wall.less";
import { useEffect, useRef, useState } from "react";
import type { SyntheticEvent } from "react";

/** 和推送页面共用同一个 token，登录过任意一个页面就不用再登 */
const TOKEN_KEY = "aimcc_admin_token";

/** 和 lib/api.ts 保持一致：线上走相对路径 /api，由前端 nginx 转给网关 */
const apiBase =
  import.meta.env.PUBLIC_API_BASE_URL?.replace(/\/$/, "") ??
  (typeof window === "undefined" ? "" : "/api");

/**
 * 临时验证用：只请求一页 10 条，确认「图片加载失败」是否由收藏总量过大导致。
 * 验证通过后这段会被删除，改成滚动到底再拉下一页。
 */
const PAGE_SIZE = 10;

/** 标签上的「全部」不是真角色，用 0 占位 */
const ALL_CHARACTERS = 0;

interface Collection {
  id: number;
  characterId: number;
  characterName: string;
  title: string;
  artistName: string;
  imageUrl: string;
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

function readToken() {
  return window.localStorage.getItem(TOKEN_KEY) ?? "";
}

async function callApi<T>(path: string, init: RequestInit) {
  const response = await fetch(apiBase + path, init);
  return (await response.json()) as ApiResult<T>;
}

/** 后端返回的图片地址带 /api 前缀，这里剥掉再拼一次，本地和线上都不会重复 */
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

export default function CollectionWall() {
  const [token, setToken] = useState("");
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [characters, setCharacters] = useState<Character[]>([]);
  /** 标签区的搜索词，只筛标签本身，不影响已拉到的图 */
  const [tagQuery, setTagQuery] = useState("");
  /** 当前选中的角色 id，ALL_CHARACTERS 表示不限角色 */
  const [activeId, setActiveId] = useState<number>(ALL_CHARACTERS);
  const [collections, setCollections] = useState<Collection[]>([]);
  /** 后端返回的收藏总数，验证阶段用来确认数据没少，只是页面没全展示 */
  const [totalCount, setTotalCount] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  /** 连续点标签时只认最后一次请求，避免旧结果覆盖新结果 */
  const requestRef = useRef(0);

  useEffect(() => {
    const saved = readToken();
    if (saved !== "") {
      setToken(saved);
    }
  }, []);

  useEffect(() => {
    if (token === "") {
      return;
    }
    void loadCharacters(token);
  }, [token]);

  useEffect(() => {
    if (token === "") {
      return;
    }
    void loadCollections(token, activeId);
  }, [token, activeId]);

  function clearToken(reason: string) {
    window.localStorage.removeItem(TOKEN_KEY);
    setToken("");
    setCharacters([]);
    setCollections([]);
    setTotalCount(0);
    setError(reason);
  }

  async function handleLogin(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setError("");
    try {
      const result = await callApi<string>("/admin/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ username, password }),
      });
      if (result.code !== 200) {
        setError(result.message);
        return;
      }
      window.localStorage.setItem(TOKEN_KEY, result.data);
      setPassword("");
      setToken(result.data);
    } catch {
      setError("登录请求失败。");
    }
  }

  async function loadCharacters(currentToken: string) {
    try {
      const result = await callApi<Character[]>("/admin/push/characters", {
        headers: { satoken: currentToken },
      });
      if (result.code === 401) {
        clearToken("登录已过期，请重新登录。");
        return;
      }
      if (result.code !== 200) {
        setError(result.message);
        return;
      }
      setCharacters(result.data ?? []);
    } catch {
      setError("角色列表加载失败。");
    }
  }

  async function loadCollections(currentToken: string, characterId: number) {
    const current = requestRef.current + 1;
    requestRef.current = current;
    setLoading(true);
    setError("");
    try {
      // 临时验证：只取第 1 页，不再翻页
      const query = new URLSearchParams({
        page: "1",
        size: String(PAGE_SIZE),
      });
      if (characterId !== ALL_CHARACTERS) {
        query.set("characterId", String(characterId));
      }
      const result = await callApi<PageResult<Collection>>(
        `/admin/push/collections?${query.toString()}`,
        { headers: { satoken: currentToken } }
      );
      if (result.code === 401) {
        clearToken("登录已过期，请重新登录。");
        return;
      }
      if (result.code !== 200) {
        if (requestRef.current === current) {
          setError(result.message);
        }
        return;
      }
      const records = result.data?.records ?? [];
      if (requestRef.current === current) {
        setCollections(records);
        setTotalCount(result.data?.total ?? 0);
      }
    } catch {
      if (requestRef.current === current) {
        setError("收藏列表加载失败，检查一下后端服务是否在线。");
      }
    } finally {
      if (requestRef.current === current) {
        setLoading(false);
      }
    }
  }

  /** 标签搜索：空关键字显示全部，否则按角色名、代号、作品模糊匹配 */
  const tagKeyword = tagQuery.trim().toLowerCase();
  const visibleCharacters = characters.filter((character) => {
    if (tagKeyword === "") {
      return true;
    }
    return [character.name, character.code, character.series].some((value) =>
      (value ?? "").toLowerCase().includes(tagKeyword)
    );
  });

  if (token === "") {
    return (
      <section className="collection-wall">
        <form className="collection-wall__login" onSubmit={handleLogin}>
          <h1 className="collection-wall__title">收藏墙</h1>
          <p className="collection-wall__hint">
            和推送页面共用登录状态，登录过就不用再登。
          </p>
          <input
            className="collection-wall__input"
            placeholder="登录名"
            value={username}
            autoComplete="username"
            onChange={(event) => setUsername(event.target.value)}
          />
          <input
            className="collection-wall__input"
            type="password"
            placeholder="密码"
            value={password}
            autoComplete="current-password"
            onChange={(event) => setPassword(event.target.value)}
          />
          <button className="collection-wall__submit" type="submit">
            登录
          </button>
          {error && <p className="collection-wall__error">{error}</p>}
        </form>
      </section>
    );
  }

  return (
    <section className="collection-wall">
      <header className="collection-wall__header">
        <h1 className="collection-wall__title">收藏墙</h1>
        <span className="collection-wall__hint">
          共 {totalCount} 张
          {totalCount > collections.length
            ? `（验证中，只显示最新 ${collections.length} 张）`
            : ""}
        </span>
      </header>

      <div className="collection-wall__tagbar">
        <input
          className="collection-wall__search"
          placeholder="搜索角色（名字 / 代号 / 作品）"
          value={tagQuery}
          onChange={(event) => setTagQuery(event.target.value)}
        />
        <span className="collection-wall__hint">
          {visibleCharacters.length} 个角色
        </span>
      </div>

      <div className="collection-wall__tags">
        <button
          type="button"
          className={
            activeId === ALL_CHARACTERS
              ? "collection-wall__tag collection-wall__tag--on"
              : "collection-wall__tag"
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
              activeId === character.id
                ? "collection-wall__tag collection-wall__tag--on"
                : "collection-wall__tag"
            }
            title={character.series}
            onClick={() => setActiveId(character.id)}
          >
            {character.name}
          </button>
        ))}
        {visibleCharacters.length === 0 && (
          <span className="collection-wall__hint">没找到这个角色</span>
        )}
      </div>

      {error && <p className="collection-wall__error">{error}</p>}
      {loading && <p className="collection-wall__hint">正在加载…</p>}
      {!loading && collections.length === 0 && (
        <p className="collection-wall__hint">这个角色还没有收藏的图。</p>
      )}

      <div className="collection-wall__grid">
        {collections.map((item) => (
          <figure className="collection-wall__card" key={item.id}>
            <img
              className="collection-wall__image"
              src={imageSource(item.imageUrl)}
              alt={item.title}
              loading="lazy"
            />
            <figcaption className="collection-wall__meta">
              <span className="collection-wall__name">
                {item.characterName}
              </span>
              <span className="collection-wall__caption" title={item.title}>
                {item.title}
              </span>
              <span className="collection-wall__sub">
                {item.artistName}
                {item.artistName && item.collectedAt ? " · " : ""}
                {formatTime(item.collectedAt)}
              </span>
            </figcaption>
            {item.pageUrl && (
              <a
                className="collection-wall__source"
                href={item.pageUrl}
                target="_blank"
                rel="noreferrer"
              >
                pixiv ↗
              </a>
            )}
          </figure>
        ))}
      </div>
    </section>
  );
}
