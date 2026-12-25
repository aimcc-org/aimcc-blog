import {
  Button,
  Drawer,
  Empty,
  Modal,
  Popconfirm,
  Space,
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
  rotating: boolean;
  pendingId: number | null;
  onToggle: (character: PushCharacter) => void;
  onSave: (
    editingId: number | null,
    payload: PushCharacterPayload,
  ) => Promise<boolean>;
  onDelete: (character: PushCharacter) => void;
  onRotate: () => void;
}

type FormTarget = PushCharacter | "new" | null;

function EditIcon() {
  return (
    <svg
      width="14"
      height="14"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M12 20h9" />
      <path d="M16.5 3.5a2.121 2.121 0 1 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
    </svg>
  );
}

function DeleteIcon() {
  return (
    <svg
      width="14"
      height="14"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <polyline points="3 6 5 6 21 6" />
      <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
      <path d="M10 11v6" />
      <path d="M14 11v6" />
      <path d="M9 6V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2" />
    </svg>
  );
}

/** 角色管理抽屉：列表启停 + 新增/编辑表单（同一时刻只展开一个表单） */
export default function CharacterDrawer({
  open,
  onClose,
  characters,
  loading,
  saving,
  rotating,
  pendingId,
  onToggle,
  onSave,
  onDelete,
  onRotate,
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
          <Space size={8}>
            <Button
              size="small"
              loading={rotating}
              disabled={characters.length === 0}
              onClick={onRotate}
            >
              换一批
            </Button>
            <Button
              size="small"
              type="primary"
              onClick={() => setFormTarget("new")}
            >
              新增角色
            </Button>
          </Space>
        }
      >
        {loading && characters.length === 0 ? (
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
                    <span className="push-character-item__title">
                      {character.name}
                    </span>
                    <Tag color="blue" className="push-character-item__tag">
                      {character.fetchLimit ?? 30}张
                    </Tag>
                  </div>
                  {character.series && (
                    <Typography.Text
                      type="secondary"
                      ellipsis
                      className="push-character-item__series"
                      title={character.series}
                    >
                      {character.series}
                    </Typography.Text>
                  )}
                </div>
                <div className="push-character-item__actions">
                  <Switch
                    size="small"
                    checked={character.enabled === 1}
                    loading={pendingId === character.id}
                    onChange={() => onToggle(character)}
                  />
                  <Button
                    size="small"
                    type="text"
                    aria-label={`编辑${character.name}`}
                    title="编辑"
                    icon={<EditIcon />}
                    onClick={() => setFormTarget(character)}
                  />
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
                      type="text"
                      danger
                      aria-label={`删除${character.name}`}
                      title="删除"
                      icon={<DeleteIcon />}
                      loading={pendingId === character.id}
                    />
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
