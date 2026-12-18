import {
  Button,
  Drawer,
  Empty,
  Image,
  Popconfirm,
  Select,
  Typography,
} from "antd";
import { useRef, useState } from "react";
import type {
  PushCharacter,
  PushUploadedImage,
  UploadOutcome,
} from "@/types/push";

interface UploadDrawerProps {
  open: boolean;
  onClose: () => void;
  characters: PushCharacter[];
  uploading: boolean;
  progress: string;
  uploaded: PushUploadedImage[];
  onUpload: (characterId: number, files: File[]) => Promise<UploadOutcome>;
  onDelete: (id: number) => Promise<void>;
}

/** 自上传抽屉：可选全部角色（含停用）+ 多选图片，按 10 张一批由 hook 顺序提交 */
export default function UploadDrawer({
  open,
  onClose,
  characters,
  uploading,
  progress,
  uploaded,
  onUpload,
  onDelete,
}: UploadDrawerProps) {
  const [characterId, setCharacterId] = useState<number | undefined>();
  const [files, setFiles] = useState<File[]>([]);
  const inputRef = useRef<HTMLInputElement>(null);

  // 上传归属不限制启用状态：停用角色只是不再参与抓图/推送，仍可往它的收藏里补图。
  // 在标签上标注「已停用」，避免和正常角色混淆。
  const characterOptions = characters.map((item) => {
    const baseLabel = item.series
      ? `${item.name}（${item.series}）`
      : item.name;
    return {
      value: item.id,
      label: item.enabled === 1 ? baseLabel : `${baseLabel}（已停用）`,
    };
  });

  function resetPicker() {
    setFiles([]);
    if (inputRef.current) inputRef.current.value = "";
  }

  async function handleUpload() {
    if (!characterId) {
      return;
    }
    if (files.length === 0) {
      return;
    }
    const outcome = await onUpload(characterId, files);
    if (outcome.failedFiles.length === 0) {
      resetPicker();
      onClose();
    } else {
      setFiles(outcome.failedFiles);
    }
  }

  return (
    <Drawer title="上传收藏图" open={open} onClose={onClose} width={420}>
      <div className="push-form">
        <label className="push-form__label">归属角色</label>
        <Select
          showSearch
          placeholder="按角色名 / 作品搜索"
          options={characterOptions}
          value={characterId}
          onChange={setCharacterId}
          optionFilterProp="label"
          style={{ width: "100%" }}
        />

        <label className="push-form__label">
          图片（可多选，每批最多 10 张）
        </label>
        <input
          ref={inputRef}
          type="file"
          accept="image/*"
          multiple
          onChange={(event) => setFiles(Array.from(event.target.files ?? []))}
        />
        {files.length > 0 && (
          <Typography.Text type="secondary">
            已选 {files.length} 张：
            {files.map((file) => file.name).join("、")}
          </Typography.Text>
        )}

        <Button
          type="primary"
          block
          loading={uploading}
          disabled={!characterId || files.length === 0}
          onClick={() => void handleUpload()}
        >
          {uploading ? progress || "上传中…" : "开始上传"}
        </Button>
      </div>

      <div className="push-form__label">本次已上传</div>
      {uploaded.length === 0 ? (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description="还没有上传记录"
        />
      ) : (
        <div className="push-uploaded">
          <Image.PreviewGroup>
            {uploaded.map((item) => (
              <div className="push-uploaded__item" key={item.id}>
                <Image src={item.imageUrl} alt={item.title} />
                <Popconfirm
                  title="删除这张图？"
                  description="收藏记录和服务器文件都会删除"
                  okText="删除"
                  okButtonProps={{ danger: true }}
                  cancelText="取消"
                  onConfirm={() => onDelete(item.id)}
                >
                  <Button
                    className="push-uploaded__del"
                    size="small"
                    danger
                    type="primary"
                  >
                    删除
                  </Button>
                </Popconfirm>
              </div>
            ))}
          </Image.PreviewGroup>
        </div>
      )}
    </Drawer>
  );
}
