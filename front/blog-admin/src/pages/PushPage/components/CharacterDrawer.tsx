import {
  Button,
  Drawer,
  Empty,
  Modal,
  Popconfirm,
  Spin,
  Switch,
  Tag,
  Typography,
} from "antd";
import { useState } from "react";
import type { PushCharacter, PushCharacterPayload } from "@/types/push";
import CharacterForm from "./CharacterForm";

interface CharacterDrawerProps {
  open: boolean;
  onClose: () => void;
  characters: PushCharacter[];
  loading: boolean;
  saving: boolean;
  pendingId: number | null;
  onToggle: (character: PushCharacter) => void;
  onSave: (
    editingId: number | null,
    payload: PushCharacterPayload,
  ) => Promise<boolean>;
  onDelete: (character: PushCharacter) => void;
}

type FormTarget = PushCharacter | "new" | null;

/** 角色管理抽屉：列表启停 + 新增/编辑表单（同一时刻只展开一个表单） */
export default function CharacterDrawer({
  open,
  onClose,
  characters,
  loading,
  saving,
  pendingId,
  onToggle,
  onSave,
  onDelete,
}: CharacterDrawerProps) {
  const [formTarget, setFormTarget] = useState<FormTarget>(null);

  const editingCharacter =
    formTarget && formTarget !== "new" ? formTarget : null;

  return (
    <>
      <Drawer
        title="角色管理"
        open={open}
        onClose={() => {
          setFormTarget(null);
          onClose();
        }}
        width={480}
        extra={
          <Button type="primary" onClick={() => setFormTarget("new")}>
            新增角色
          </Button>
        }
      >
        {loading ? (
          <div className="push-admin__state">
            <Spin />
          </div>
        ) : characters.length === 0 ? (
          <Empty description="还没有角色" />
        ) : (
          <ul className="push-character-list">
            {characters.map((character) => (
              <li className="push-character-item" key={character.id}>
                <div className="push-character-item__info">
                  <div className="push-character-item__name">
                    {character.name}
                    <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                      每次 {character.fetchLimit ?? 10} 张
                    </Tag>
                    {character.enabled !== 1 && <Tag>已停用</Tag>}
                  </div>
                  <Typography.Text type="secondary" ellipsis>
                    {[character.series, character.code]
                      .filter(Boolean)
                      .join(" · ")}
                  </Typography.Text>
                </div>
                <div className="push-character-item__actions">
                  <Switch
                    checked={character.enabled === 1}
                    loading={pendingId === character.id}
                    onChange={() => onToggle(character)}
                  />
                  <Button size="small" onClick={() => setFormTarget(character)}>
                    编辑
                  </Button>
                  <Popconfirm
                    title={`确定删除「${character.name}」吗？`}
                    description="无收藏图时将连同其未收藏候选图一起清理。"
                    okText="删除"
                    cancelText="取消"
                    okButtonProps={{ danger: true }}
                    onConfirm={() => onDelete(character)}
                  >
                    <Button
                      size="small"
                      danger
                      loading={pendingId === character.id}
                    >
                      删除
                    </Button>
                  </Popconfirm>
                </div>
              </li>
            ))}
          </ul>
        )}
      </Drawer>

      <Modal
        open={formTarget !== null}
        title={
          editingCharacter ? `编辑角色：${editingCharacter.name}` : "新增角色"
        }
        footer={null}
        width={440}
        destroyOnHidden
        onCancel={() => setFormTarget(null)}
      >
        {formTarget !== null && (
          <CharacterForm
            key={editingCharacter?.id ?? "new"}
            initial={editingCharacter}
            saving={saving}
            onSubmit={(payload) =>
              onSave(editingCharacter?.id ?? null, payload)
            }
            onCancel={() => setFormTarget(null)}
          />
        )}
      </Modal>
    </>
  );
}
