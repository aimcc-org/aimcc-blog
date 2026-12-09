import "./styles/push-board.less";
import { useEffect, useState } from "react";
import type { SyntheticEvent } from "react";

/** token 存本地，刷新页面不用重新登录 */
const TOKEN_KEY = "aimcc_admin_token";

/** 和 lib/api.ts 保持一致：线上走相对路径 /api，由前端 nginx 转给网关 */
const apiBase =
  import.meta.env.PUBLIC_API_BASE_URL?.replace(/\/$/, "") ??
  (typeof window === "undefined" ? "" : "/api");

interface Candidate {
  id: number;
  characterName: string;
  series: string;
  title: string;
  artistName: string;
  imageUrl: string;
  pageUrl: string;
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
  const body = (await response.json()) as ApiResult<T>;
  return body;
}

/** 后端返回的图片地址带 /api 前缀，这里剥掉再拼一次，本地和线上都不会重复 */
function imageSource(imageUrl: string) {
  return apiBase + imageUrl.replace(/^\/api/, "");
}

export default function PushBoard() {
  const [token, setToken] = useState("");
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [candidates, setCandidates] = useState<Candidate[]>([]);
  const [collectedIds, setCollectedIds] = useState<number[]>([]);
  const [pendingId, setPendingId] = useState<number | null>(null);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    setToken(readToken());
  }, []);

  useEffect(() => {
    if (token === "") {
      setCandidates([]);
      return;
    }
    void loadCandidates(token);
  }, [token]);

  function clearToken(reason: string) {
    window.localStorage.removeItem(TOKEN_KEY);
    setToken("");
    setCandidates([]);
    setError(reason);
  }

  async function loadCandidates(currentToken: string) {
    setLoading(true);
    setError("");
    setMessage("");
    try {
      const result = await callApi<Candidate[]>("/admin/push/candidates", {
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
      setCandidates(result.data ?? []);
    } catch {
      setError("列表加载失败，检查一下后端服务是否在线。");
    } finally {
      setLoading(false);
    }
  }

  async function handleLogin(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setError("");
    setMessage("");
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

  async function handleCollect(candidate: Candidate) {
    setPendingId(candidate.id);
    setError("");
    setMessage("");
    try {
      const result = await callApi<number>(
        `/admin/push/candidates/${candidate.id}/collect`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json", satoken: token },
          body: JSON.stringify({ note: "" }),
        },
      );
      if (result.code === 401) {
        clearToken("登录已过期，请重新登录。");
        return;
      }
      if (result.code !== 200) {
        setError(result.message);
        return;
      }
      setCollectedIds((ids) => [...ids, candidate.id]);
      setMessage(`已收藏：${candidate.characterName}「${candidate.title}」`);
    } catch {
      setError("收藏失败。");
    } finally {
      setPendingId(null);
    }
  }

  if (token === "") {
    return (
      <section className="push-board">
        <form className="push-board__login" onSubmit={handleLogin}>
          <h1 className="push-board__title">角色图推送</h1>
          <p className="push-board__hint">
            先用管理员账号登录，登录状态会记住。
          </p>
          <input
            className="push-board__input"
            placeholder="登录名"
            value={username}
            autoComplete="username"
            onChange={(event) => setUsername(event.target.value)}
          />
          <input
            className="push-board__input"
            type="password"
            placeholder="密码"
            value={password}
            autoComplete="current-password"
            onChange={(event) => setPassword(event.target.value)}
          />
          <button className="push-board__submit" type="submit">
            登录
          </button>
          {error && (
            <p className="push-board__message push-board__message--error">
              {error}
            </p>
          )}
        </form>
      </section>
    );
  }

  return (
    <section className="push-board">
      <header className="push-board__header">
        <h1 className="push-board__title">角色图推送</h1>
        <div className="push-board__toolbar">
          <span className="push-board__hint">
            共 {candidates.length} 张，放 7 天后自动清掉，点了收藏才会长期保留。
          </span>
          <button
            className="push-board__refresh"
            type="button"
            disabled={loading}
            onClick={() => void loadCandidates(token)}
          >
            {loading ? "刷新中…" : "刷新"}
          </button>
        </div>
      </header>

      {message && <p className="push-board__message">{message}</p>}
      {error && (
        <p className="push-board__message push-board__message--error">
          {error}
        </p>
      )}

      {loading && candidates.length === 0 && (
        <p className="push-board__hint">正在加载…</p>
      )}
      {!loading && candidates.length === 0 && (
        <p className="push-board__hint">今天还没有候选图。</p>
      )}

      <div className="push-board__grid">
        {candidates.map((candidate) => (
          <article className="push-board__card" key={candidate.id}>
            <a
              className="push-board__image-link"
              href={candidate.pageUrl}
              target="_blank"
              rel="noreferrer"
            >
              <img
                className="push-board__image"
                src={imageSource(candidate.imageUrl)}
                alt={candidate.title}
                loading="lazy"
              />
            </a>
            <div className="push-board__meta">
              <span className="push-board__character">
                {candidate.characterName}
              </span>
              <span className="push-board__caption" title={candidate.title}>
                {candidate.title}
              </span>
              <span className="push-board__artist">{candidate.artistName}</span>
            </div>
            <div className="push-board__actions">
              {collectedIds.includes(candidate.id) ? (
                <span className="push-board__collected">已收藏</span>
              ) : (
                <button
                  className="push-board__collect"
                  type="button"
                  disabled={pendingId === candidate.id}
                  onClick={() => void handleCollect(candidate)}
                >
                  {pendingId === candidate.id ? "收藏中…" : "收藏"}
                </button>
              )}
              <a
                className="push-board__source"
                href={candidate.pageUrl}
                target="_blank"
                rel="noreferrer"
              >
                pixiv ↗
              </a>
            </div>
          </article>
        ))}
      </div>
    </section>
  );
}
