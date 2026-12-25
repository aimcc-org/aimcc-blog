import { useCallback, useEffect, useState } from "react";
import { message } from "antd";
import { pushService } from "@/services/push";
import type { PushCharacter, PushCharacterPayload } from "@/types/push";

/** 全部角色（含停用）的加载、启停和新增/编辑保存 */
export function useCharacters() {
  const [characters, setCharacters] = useState<PushCharacter[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [rotating, setRotating] = useState(false);
  const [pendingId, setPendingId] = useState<number | null>(null);

  const reload = useCallback(async (silent = false) => {
    if (!silent) {
      setLoading(true);
    }
    try {
      const data = await pushService.listCharacters();
      setCharacters(data ?? []);
    } catch (cause) {
      message.error(
        cause instanceof Error ? cause.message : "角色列表加载失败",
      );
    } finally {
      if (!silent) {
        setLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    void reload();
  }, [reload]);

  /** 后端更新是整行覆盖，启停时也要把原字段一起带回 */
  const toggleEnabled = useCallback(async (character: PushCharacter) => {
    const nextEnabled = character.enabled === 1 ? 0 : 1;
    setPendingId(character.id);
    const payload: PushCharacterPayload = {
      code: character.code,
      name: character.name,
      series: character.series ?? "",
      searchTag: character.searchTag,
      sort: character.sort,
      fetchLimit: character.fetchLimit ?? 30,
      enabled: nextEnabled,
    };
    try {
      await pushService.updateCharacter(character.id, payload);
      setCharacters((list) =>
        list.map((item) =>
          item.id === character.id ? { ...item, enabled: nextEnabled } : item,
        ),
      );
      message.success(
        nextEnabled === 1
          ? `已启用：${character.name}`
          : `已停用：${character.name}`,
      );
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : "切换失败");
    } finally {
      setPendingId(null);
    }
  }, []);

  /** editingId 为 null 是新增，否则是整体更新 */
  const saveCharacter = useCallback(
    async (editingId: number | null, payload: PushCharacterPayload) => {
      setSaving(true);
      try {
        if (editingId === null) {
          await pushService.createCharacter(payload);
          message.success(`已新增角色：${payload.name}`);
        } else {
          await pushService.updateCharacter(editingId, payload);
          message.success(`已更新角色：${payload.name}`);
        }
        await reload(true);
        return true;
      } catch (cause) {
        message.error(cause instanceof Error ? cause.message : "保存失败");
        return false;
      } finally {
        setSaving(false);
      }
    },
    [reload],
  );

  const deleteCharacter = useCallback(async (character: PushCharacter) => {
    setPendingId(character.id);
    try {
      await pushService.deleteCharacter(character.id);
      setCharacters((list) => list.filter((item) => item.id !== character.id));
      message.success(`已删除角色：${character.name}`);
      return true;
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : "删除失败");
      return false;
    } finally {
      setPendingId(null);
    }
  }, []);

  const rotateCharacters = useCallback(async (count?: number) => {
    setRotating(true);
    try {
      const rotated = (await pushService.rotateCharacters(count)) ?? [];
      const enabledIds = new Set(rotated.map((item) => item.id));
      setCharacters((list) =>
        list.map((item) => ({
          ...item,
          enabled: enabledIds.has(item.id) ? 1 : 0,
        })),
      );
      if (rotated.length > 0) {
        const names = rotated.map((item) => item.name).join("、");
        message.success(`已换一批（${rotated.length}个）：${names}`);
      }
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : "换一批失败");
    } finally {
      setRotating(false);
    }
  }, []);

  return {
    characters,
    loading,
    saving,
    rotating,
    pendingId,
    reload,
    toggleEnabled,
    saveCharacter,
    deleteCharacter,
    rotateCharacters,
  };
}
