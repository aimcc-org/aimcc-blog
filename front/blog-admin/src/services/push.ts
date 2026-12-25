import { adminFetch } from "./request.ts";
import type {
  PushCandidate,
  PushCharacter,
  PushCharacterPayload,
  PushPageResult,
  PushUploadedImage,
} from "@/types/push";

/**
 * 推送域后台接口。路径前缀 /api/admin 由 adminFetch 补上，
 * 图片地址是后端返回的完整 /api/admin/push/images/...，直接放进 <img src>。
 */
export const pushService = {
  listCandidates: (page: number, size: number, date?: string) => {
    const params = new URLSearchParams({
      page: String(page),
      size: String(size),
    });
    if (date) {
      params.set("date", date);
    }
    return adminFetch<PushPageResult<PushCandidate>>(
      `/push/candidates?${params.toString()}`,
    );
  },

  collect: (candidateId: number) =>
    adminFetch<number>(`/push/candidates/${candidateId}/collect`, {
      method: "POST",
      body: JSON.stringify({ note: "" }),
    }),

  listCharacters: () => adminFetch<PushCharacter[]>("/push/characters"),

  createCharacter: (payload: PushCharacterPayload) =>
    adminFetch<number>("/push/characters", {
      method: "POST",
      body: JSON.stringify(payload),
    }),

  updateCharacter: (id: number, payload: PushCharacterPayload) =>
    adminFetch<void>(`/push/characters/${id}`, {
      method: "PUT",
      body: JSON.stringify(payload),
    }),

  deleteCharacter: (id: number) =>
    adminFetch<void>(`/push/characters/${id}`, { method: "DELETE" }),

  rotateCharacters: (count?: number) => {
    const query = count === undefined ? "" : `?count=${count}`;
    return adminFetch<PushCharacter[]>(`/push/characters/rotate${query}`, {
      method: "POST",
    });
  },

  uploadCollections: (characterId: number, files: File[]) => {
    const form = new FormData();
    form.append("characterId", String(characterId));
    for (const file of files) {
      form.append("files", file);
    }
    return adminFetch<PushUploadedImage[]>("/push/collections/upload", {
      method: "POST",
      body: form,
    });
  },

  /** 删除刚上传的收藏图：后端会同时删数据库记录和磁盘文件 */
  deleteCollection: (id: number) =>
    adminFetch<void>(`/push/collections/${id}`, { method: "DELETE" }),

  getFetchSchedule: () => adminFetch<boolean>("/push/fetch/schedule"),

  setFetchSchedule: (enabled: boolean) =>
    adminFetch<boolean>(`/push/fetch/schedule?enabled=${enabled}`, {
      method: "PUT",
    }),

  triggerFetch: () =>
    adminFetch<void>("/push/fetch/trigger", { method: "POST" }),
};
