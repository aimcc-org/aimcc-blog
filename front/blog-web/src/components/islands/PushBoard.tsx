import "./styles/push-board.less";
import { useEffect, useState } from "react";
import type { ChangeEvent, SyntheticEvent } from "react";

/** 一次请求最多带几张：后端限制 10 张，前端按这个大小切批，选多少张都能传 */
const UPLOAD_BATCH_SIZE = 10;

/** 和推送页面共用同一个 token，登录过任意一个页面就不用再登 */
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

interface Character {
  id: number;
  code: string;
  name: string;
  series: string;
  searchTag: string;
  sort: number;
  enabled: number;
}

/** 上传成功后后端返回的收藏记录，只需要列表展示用到的字段 */
interface UploadedImage {
  id: number;
  title: string;
  characterName: string;
  imageUrl: string;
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
  const [characters, setCharacters] = useState<Character[]>([]);
  const [collectedIds, setCollectedIds] = useState<number[]>([]);
  const [pendingId, setPendingId] = useState<number | null>(null);
  const [pendingCharacterId, setPendingCharacterId] = useState<number | null>(
    null
  );
  const [showAddForm, setShowAddForm] = useState(false);
  const [newCode, setNewCode] = useState("");
  const [newName, setNewName] = useState("");
  const [newSeries, setNewSeries] = useState("");
  const [newTag, setNewTag] = useState("");
  const [newSort, setNewSort] = useState("");
  const [adding, setAdding] = useState(false);
  /** 正在修改的角色 id，null 表示表单处于「新增」状态 */
  const [editingId, setEditingId] = useState<number | null>(null);
  /** 保存修改时要带上的原启用状态，避免顺手把停用的角色改成启用 */
  const [editingEnabled, setEditingEnabled] = useState(1);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(false);
  /** 上传区：挂到哪个角色、选了哪些文件、上传中、这一批传完的结果 */
  const [uploadCharacterId, setUploadCharacterId] = useState("");
  /** 角色搜索框的输入内容，和选中的 id 分开存，方便边打字边筛 */
  const [characterQuery, setCharacterQuery] = useState("");
  const [characterListOpen, setCharacterListOpen] = useState(false);
  const [uploadFiles, setUploadFiles] = useState<File[]>([]);
  const [uploading, setUploading] = useState(false);
  /** 分批上传的进度文案，例如「上传中 20/50（第 2/5 批）」 */
  const [progress, setProgress] = useState("");
  const [uploaded, setUploaded] = useState<UploadedImage[]>([]);
  /** 换 key 强制重建 file input，否则选完文件后清不掉 */
  const [fileInputKey, setFileInputKey] = useState(0);

  useEffect(() => {
    setToken(readToken());
  }, []);

  useEffect(() => {
    if (token === "") {
      setCandidates([]);
      setCharacters([]);
      return;
    }
    void loadCandidates(token);
    void loadCharacters(token);
  }, [token]);

  function clearToken(reason: string) {
    window.localStorage.removeItem(TOKEN_KEY);
    setToken("");
    setCandidates([]);
    setCharacters([]);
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

  /** 拉全部角色（含停用的），用来渲染开关 */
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

  /**
   * 切换某个角色的启用状态。
   * 后端更新接口会用请求体整体覆盖，所以要把该角色原有字段一起带上，只改 enabled。
   */
  async function handleToggleCharacter(character: Character) {
    const nextEnabled = character.enabled === 1 ? 0 : 1;
    setPendingCharacterId(character.id);
    setError("");
    setMessage("");
    try {
      const result = await callApi<void>(
        `/admin/push/characters/${character.id}`,
        {
          method: "PUT",
          headers: { "Content-Type": "application/json", satoken: token },
          body: JSON.stringify({
            code: character.code,
            name: character.name,
            series: character.series,
            searchTag: character.searchTag,
            sort: character.sort,
            enabled: nextEnabled,
          }),
        }
      );
      if (result.code === 401) {
        clearToken("登录已过期，请重新登录。");
        return;
      }
      if (result.code !== 200) {
        setError(result.message);
        return;
      }
      setCharacters((list) =>
        list.map((item) => {
          if (item.id === character.id) {
            const updated = { ...item, enabled: nextEnabled };
            return updated;
          }
          return item;
        })
      );
      setMessage(
        nextEnabled === 1
          ? `已启用：${character.name}`
          : `已停用：${character.name}`
      );
    } catch {
      setError("切换失败。");
    } finally {
      setPendingCharacterId(null);
    }
  }

  /** 保存角色：新增走 POST，修改走 PUT（后端修改时不认代号，所以代号只读） */
  async function handleSaveCharacter(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setAdding(true);
    setError("");
    setMessage("");
    const isNew = editingId === null;
    try {
      const result = await callApi<number>(
        isNew
          ? "/admin/push/characters"
          : `/admin/push/characters/${editingId}`,
        {
          method: isNew ? "POST" : "PUT",
          headers: { "Content-Type": "application/json", satoken: token },
          body: JSON.stringify({
            code: newCode.trim(),
            name: newName.trim(),
            series: newSeries.trim(),
            searchTag: newTag.trim(),
            sort: newSort === "" ? 0 : Number(newSort),
            enabled: isNew ? 1 : editingEnabled,
          }),
        }
      );
      if (result.code === 401) {
        clearToken("登录已过期，请重新登录。");
        return;
      }
      if (result.code !== 200) {
        setError(result.message);
        return;
      }
      setMessage(
        isNew
          ? `已新增角色：${newName.trim()}，默认启用`
          : `已更新角色：${newName.trim()}`
      );
      setNewCode("");
      setNewName("");
      setNewSeries("");
      setNewTag("");
      setNewSort("");
      setEditingId(null);
      setShowAddForm(false);
      await loadCharacters(token);
    } catch {
      setError(isNew ? "新增角色失败。" : "修改角色失败。");
    } finally {
      setAdding(false);
    }
  }

  /** 点「改」把该角色原有信息填进表单 */
  function openEditForm(character: Character) {
    setEditingId(character.id);
    setEditingEnabled(character.enabled);
    setNewCode(character.code);
    setNewName(character.name);
    setNewSeries(character.series ?? "");
    setNewTag(character.searchTag);
    setNewSort(String(character.sort));
    setShowAddForm(true);
    setError("");
    setMessage("");
  }

  /** 展开「录入角色」表单：清空并预填排序号，新角色排在最后 */
  function toggleAddForm() {
    if (showAddForm) {
      setShowAddForm(false);
      setEditingId(null);
      return;
    }
    let maxSort = 0;
    for (const character of characters) {
      if (character.sort > maxSort) {
        maxSort = character.sort;
      }
    }
    setEditingId(null);
    setEditingEnabled(1);
    setNewCode("");
    setNewName("");
    setNewSeries("");
    setNewTag("");
    setNewSort(String(maxSort + 1));
    setShowAddForm(true);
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
        }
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

  /** 选中文件：只留前 10 张，和后端上限对齐 */
  function handlePickFiles(event: ChangeEvent<HTMLInputElement>) {
    const picked = Array.from(event.target.files ?? []);
    setError("");
    if (picked.length > 10) {
      setError("一次最多上传 10 张，已只保留前 10 张。");
    }
    setUploadFiles(picked.slice(0, 10));
  }

  /** 上传：把选中的图挂到指定角色下，成功后就地列出结果 */
  async function handleUpload() {
    if (uploadCharacterId === "") {
      setError("先选一个角色。");
      return;
    }
    if (uploadFiles.length === 0) {
      setError("先选图片。");
      return;
    }
    setUploading(true);
    setError("");
    setMessage("");
    const total = uploadFiles.length;
    const totalBatches = Math.ceil(total / UPLOAD_BATCH_SIZE);
    /** 失败的批次里的文件留着，用户可以直接重传这部分 */
    const remainingFiles: File[] = [];
    const failures: string[] = [];
    let savedCount = 0;
    let characterName = "";
    for (let start = 0; start < total; start += UPLOAD_BATCH_SIZE) {
      const batchNo = start / UPLOAD_BATCH_SIZE + 1;
      const batch = uploadFiles.slice(start, start + UPLOAD_BATCH_SIZE);
      setProgress(
        `上传中 ${Math.min(
          start + batch.length,
          total
        )}/${total}（第 ${batchNo}/${totalBatches} 批）`
      );
      const form = new FormData();
      form.append("characterId", uploadCharacterId);
      for (const file of batch) {
        form.append("files", file);
      }
      try {
        const result = await callApi<UploadedImage[]>(
          "/admin/push/collections/upload",
          { method: "POST", headers: { satoken: token }, body: form }
        );
        if (result.code === 401) {
          clearToken("登录已过期，请重新登录。");
          return;
        }
        if (result.code !== 200) {
          failures.push(`第 ${batchNo} 批：${result.message}`);
          remainingFiles.push(...batch);
          continue;
        }
        const saved = result.data ?? [];
        setUploaded((list) => [...saved, ...list]);
        savedCount += saved.length;
        if (saved.length > 0) {
          characterName = saved[0].characterName;
        }
      } catch {
        failures.push(`第 ${batchNo} 批：请求失败`);
        remainingFiles.push(...batch);
      }
    }
    setUploading(false);
    setProgress("");
    setUploadFiles(remainingFiles);
    if (remainingFiles.length === 0) {
      setFileInputKey((key) => key + 1);
    }
    if (savedCount > 0) {
      setMessage(`已上传 ${savedCount} 张，挂在「${characterName}」下。`);
    }
    if (failures.length > 0) {
      setError(
        `有 ${
          remainingFiles.length
        } 张没传上去，已留在选择里可以重传：${failures.join("；")}`
      );
    }
  }

  /** 删掉刚上传的某一张（记录和文件一起删，后端已经处理） */
  async function handleDeleteUploaded(id: number) {
    setError("");
    setMessage("");
    try {
      const result = await callApi<void>(`/admin/push/collections/${id}`, {
        method: "DELETE",
        headers: { satoken: token },
      });
      if (result.code === 401) {
        clearToken("登录已过期，请重新登录。");
        return;
      }
      if (result.code !== 200) {
        setError(result.message);
        return;
      }
      setUploaded((list) => list.filter((item) => item.id !== id));
      setMessage("已删除。");
    } catch {
      setError("删除失败。");
    }
  }

  /** 角色搜索：不填关键字就列出全部角色（含停用的），否则按名字、代号、作品模糊匹配 */
  const keywordZh = characterQuery.trim().toLowerCase();
  const pickableCharacters = characters.filter((item) => {
    if (keywordZh === "") {
      return true;
    }
    return [item.name, item.code, item.series].some((value) =>
      (value ?? "").toLowerCase().includes(keywordZh)
    );
  });

  function chooseCharacter(character: Character) {
    setUploadCharacterId(String(character.id));
    setCharacterQuery(character.name);
    setCharacterListOpen(false);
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
          <div className="push-board__toolbar-actions">
            <a
              className="push-board__refresh push-board__refresh--link"
              href="/collections/"
            >
              已收藏
            </a>
            <button
              className="push-board__refresh"
              type="button"
              disabled={loading}
              onClick={() => void loadCandidates(token)}
            >
              {loading ? "刷新中…" : "刷新"}
            </button>
          </div>
        </div>
      </header>

      <section className="push-board__characters">
        <div className="push-board__characters-head">
          <span className="push-board__hint">
            推送角色：点亮表示启用，下次抓图时才包含它。
          </span>
          <button
            className="push-board__add-toggle"
            type="button"
            onClick={toggleAddForm}
          >
            {showAddForm ? "收起" : "＋ 录入角色"}
          </button>
        </div>
        <div className="push-board__character-list">
          {characters.map((character) => (
            <span className="push-board__character-item" key={character.id}>
              <button
                type="button"
                className={
                  character.enabled === 1
                    ? "push-board__character-toggle push-board__character-toggle--on"
                    : "push-board__character-toggle"
                }
                title={character.searchTag}
                disabled={pendingCharacterId === character.id}
                onClick={() => void handleToggleCharacter(character)}
              >
                {character.name}
              </button>
              <button
                type="button"
                className="push-board__character-edit"
                title="修改角色名、标签、排序"
                onClick={() => openEditForm(character)}
              >
                改
              </button>
            </span>
          ))}
          {characters.length === 0 && (
            <span className="push-board__hint">还没有角色，先录入一个。</span>
          )}
        </div>

        {showAddForm && (
          <form className="push-board__add-form" onSubmit={handleSaveCharacter}>
            {editingId !== null && (
              <p className="push-board__hint">
                正在修改：{newCode}（代号建好后不能改）
              </p>
            )}
            <input
              className="push-board__input"
              placeholder="角色代号（小写字母/数字/下划线，建好不能改）"
              value={newCode}
              disabled={editingId !== null}
              onChange={(event) => setNewCode(event.target.value)}
            />
            <input
              className="push-board__input"
              placeholder="角色名（中文）"
              value={newName}
              onChange={(event) => setNewName(event.target.value)}
            />
            <input
              className="push-board__input"
              placeholder="所属作品（可空）"
              value={newSeries}
              onChange={(event) => setNewSeries(event.target.value)}
            />
            <input
              className="push-board__input"
              placeholder="pixiv 标签，带作品名括注，如 フリーナ(原神)"
              value={newTag}
              onChange={(event) => setNewTag(event.target.value)}
            />
            <input
              className="push-board__input"
              type="number"
              placeholder="排序号（数字越大越靠后）"
              value={newSort}
              onChange={(event) => setNewSort(event.target.value)}
            />
            <div className="push-board__add-actions">
              <button
                className="push-board__submit"
                type="submit"
                disabled={adding}
              >
                {adding ? "保存中…" : editingId === null ? "保存" : "保存修改"}
              </button>
              <button
                className="push-board__cancel"
                type="button"
                onClick={() => {
                  setShowAddForm(false);
                  setEditingId(null);
                }}
              >
                取消
              </button>
            </div>
          </form>
        )}
      </section>

      <section className="push-board__upload">
        <div className="push-board__characters-head">
          <span className="push-board__hint">
            自己上传的图：选角色，可多选，系统按每批 10 张依次上传，大小不限。
          </span>
        </div>
        <div className="push-board__upload-row">
          <div className="push-board__picker">
            <input
              className="push-board__select push-board__picker-input"
              placeholder="搜索角色（名字 / 代号 / 作品）"
              value={characterQuery}
              onChange={(event) => {
                setCharacterQuery(event.target.value);
                setCharacterListOpen(true);
                if (event.target.value === "") {
                  setUploadCharacterId("");
                }
              }}
              onFocus={() => setCharacterListOpen(true)}
              onBlur={() => setCharacterListOpen(false)}
            />
            {characterListOpen && (
              <div
                className="push-board__picker-list"
                // 点选项时别让输入框先失焦，否则列表先关掉了
                onMouseDown={(event) => event.preventDefault()}
              >
                {pickableCharacters.map((character) => (
                  <button
                    className="push-board__picker-item"
                    type="button"
                    key={character.id}
                    onClick={() => chooseCharacter(character)}
                  >
                    <span>{character.name}</span>
                    <span className="push-board__picker-meta">
                      {character.enabled === 1 ? character.series : "已停用"}
                    </span>
                  </button>
                ))}
                {pickableCharacters.length === 0 && (
                  <span className="push-board__picker-meta">
                    没找到这个角色
                  </span>
                )}
              </div>
            )}
          </div>
          <input
            className="push-board__file"
            key={fileInputKey}
            type="file"
            multiple
            accept="image/jpeg,image/png,image/webp,image/gif"
            onChange={handlePickFiles}
          />
          <button
            className="push-board__submit"
            type="button"
            disabled={uploading}
            onClick={() => void handleUpload()}
          >
            {uploading
              ? progress || "上传中…"
              : `上传${
                  uploadFiles.length > 0 ? `（${uploadFiles.length}）` : ""
                }`}
          </button>
        </div>
        {uploaded.length > 0 && (
          <div className="push-board__upload-result">
            {uploaded.map((item) => (
              <figure className="push-board__upload-item" key={item.id}>
                <img
                  className="push-board__upload-image"
                  src={imageSource(item.imageUrl)}
                  alt={item.title}
                />
                <figcaption className="push-board__upload-caption">
                  <span title={item.title}>{item.title}</span>
                  <button
                    className="push-board__character-edit"
                    type="button"
                    title="删除这张"
                    onClick={() => void handleDeleteUploaded(item.id)}
                  >
                    删
                  </button>
                </figcaption>
              </figure>
            ))}
          </div>
        )}
      </section>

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
