import { Button, Input, InputNumber, Space, Switch, Typography } from "antd";
import { useState } from "react";
import type { PushCharacter, PushCharacterPayload } from "@/types/push";

interface CharacterFormProps {
  /** null 表示新增；有值表示编辑（代号只读） */
  initial: PushCharacter | null;
  saving: boolean;
  onSubmit: (payload: PushCharacterPayload) => Promise<boolean>;
  onCancel: () => void;
}

/** 新增/编辑角色表单。编辑时代号是业务键，后端不接受修改，输入框禁用。 */
export default function CharacterForm({
  initial,
  saving,
  onSubmit,
  onCancel,
}: CharacterFormProps) {
  const isEdit = initial !== null;
  const [code, setCode] = useState(initial?.code ?? "");
  const [name, setName] = useState(initial?.name ?? "");
  const [series, setSeries] = useState(initial?.series ?? "");
  const [searchTag, setSearchTag] = useState(initial?.searchTag ?? "");
  const [sort, setSort] = useState<number>(initial?.sort ?? 0);
  const [fetchLimit, setFetchLimit] = useState<number>(
    initial?.fetchLimit ?? 10,
  );
  const [enabled, setEnabled] = useState<number>(initial?.enabled ?? 1);

  async function handleSubmit() {
    if (!code.trim() || !name.trim() || !searchTag.trim()) {
      return;
    }
    const payload: PushCharacterPayload = {
      code: code.trim(),
      name: name.trim(),
      series: series.trim(),
      searchTag: searchTag.trim(),
      sort,
      fetchLimit,
      enabled: isEdit ? enabled : 1,
    };
    const ok = await onSubmit(payload);
    if (ok) onCancel();
  }

  return (
    <div className="push-character-form">
      <Typography.Title level={5} style={{ marginTop: 0 }}>
        {isEdit ? `编辑角色：${initial?.name}` : "新增角色"}
      </Typography.Title>
      <div className="push-form">
        <div>
          <label className="push-form__label">代号（唯一，保存后不可改）</label>
          <Input
            value={code}
            disabled={isEdit}
            placeholder="例如 camellya"
            onChange={(event) => setCode(event.target.value)}
          />
        </div>
        <div>
          <label className="push-form__label">名称</label>
          <Input
            value={name}
            placeholder="例如 椿"
            onChange={(event) => setName(event.target.value)}
          />
        </div>
        <div>
          <label className="push-form__label">作品</label>
          <Input
            value={series}
            placeholder="例如 鸣潮"
            onChange={(event) => setSeries(event.target.value)}
          />
        </div>
        <div>
          <label className="push-form__label">抓取标签</label>
          <Input
            value={searchTag}
            placeholder="抓图任务用的搜索关键词"
            onChange={(event) => setSearchTag(event.target.value)}
          />
        </div>
        <div>
          <label className="push-form__label">排序（小的在前）</label>
          <InputNumber
            value={sort}
            onChange={(value) => setSort(value ?? 0)}
            style={{ width: "100%" }}
          />
        </div>
        <div>
          <label className="push-form__label">每次抓取张数（1~50）</label>
          <InputNumber
            min={1}
            max={50}
            precision={0}
            value={fetchLimit}
            onChange={(value) => setFetchLimit(value ?? 10)}
            style={{ width: "100%" }}
          />
        </div>
        {isEdit && (
          <div className="push-character-form__switch">
            <span>启用</span>
            <Switch
              checked={enabled === 1}
              onChange={(checked) => setEnabled(checked ? 1 : 0)}
            />
          </div>
        )}
        <Space>
          <Button
            type="primary"
            loading={saving}
            onClick={() => void handleSubmit()}
          >
            保存
          </Button>
          <Button onClick={onCancel}>取消</Button>
        </Space>
      </div>
    </div>
  );
}
