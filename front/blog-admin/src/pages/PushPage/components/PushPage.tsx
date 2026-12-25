import { Alert, Button, Space, Switch, Typography } from "antd";
import { useState } from "react";
import { useCandidates } from "@/hooks/useCandidates";
import { useCharacters } from "@/hooks/useCharacters";
import { useFetchControl } from "@/hooks/useFetchControl";
import { useUpload } from "@/hooks/useUpload";
import CandidateGrid from "./CandidateGrid";
import DateFilterBar from "./DateFilterBar";
import UploadDrawer from "./UploadDrawer";
import CharacterDrawer from "./CharacterDrawer";
import "../styles/push.css";

export default function PushPage() {
  const candidates = useCandidates();
  const characters = useCharacters();
  const fetchControl = useFetchControl();
  const upload = useUpload();

  const [uploadOpen, setUploadOpen] = useState(false);
  const [characterOpen, setCharacterOpen] = useState(false);

  const { selectedDateOption } = candidates;
  const summaryPrefix = selectedDateOption.isToday
    ? "今日"
    : `${selectedDateOption.displayName}（${selectedDateOption.value}）`;

  return (
    <div className="push-admin">
      <header className="push-admin__header">
        <div className="push-admin__heading">
          <Typography.Title level={3} style={{ margin: 0 }}>
            角色图推送
          </Typography.Title>
          <Typography.Text type="secondary">
            {summaryPrefix} {candidates.total} 张候选，收藏后长期保留。
          </Typography.Text>
        </div>
        <Space wrap className="push-admin__actions">
          <span className="push-admin__schedule">
            <span>定时抓图</span>
            <Switch
              size="small"
              checked={fetchControl.scheduleEnabled}
              loading={
                fetchControl.loadingSchedule || fetchControl.togglingSchedule
              }
              onChange={(checked) => void fetchControl.toggleSchedule(checked)}
            />
          </span>
          <Button
            onClick={() => void fetchControl.triggerNow()}
            loading={fetchControl.triggering}
          >
            立即抓图
          </Button>
          <Button
            onClick={() => void candidates.reload()}
            loading={candidates.loading}
          >
            刷新
          </Button>
          <Button onClick={() => setCharacterOpen(true)}>角色管理</Button>
          <Button type="primary" onClick={() => setUploadOpen(true)}>
            上传图片
          </Button>
        </Space>
      </header>

      <DateFilterBar
        options={candidates.dateOptions}
        selectedDate={candidates.selectedDate}
        onSelect={candidates.selectDate}
      />

      {candidates.error && (
        <Alert type="error" message={candidates.error} showIcon />
      )}

      <CandidateGrid
        candidates={candidates.candidates}
        isToday={selectedDateOption.isToday}
        dateLabel={selectedDateOption.displayName}
        loading={candidates.loading}
        loadingMore={candidates.loadingMore}
        hasMore={candidates.hasMore}
        pendingId={candidates.pendingId}
        collectedIds={candidates.collectedIds}
        onCollect={(candidate) => void candidates.collect(candidate)}
        onLoadMore={() => void candidates.loadMore()}
      />

      <UploadDrawer
        open={uploadOpen}
        onClose={() => setUploadOpen(false)}
        characters={characters.characters}
        uploading={upload.uploading}
        progress={upload.progress}
        uploaded={upload.uploaded}
        onUpload={(characterId, files) => upload.upload(characterId, files)}
        onDelete={(id) => upload.removeUploaded(id)}
      />

      <CharacterDrawer
        open={characterOpen}
        onClose={() => setCharacterOpen(false)}
        characters={characters.characters}
        loading={characters.loading}
        saving={characters.saving}
        rotating={characters.rotating}
        pendingId={characters.pendingId}
        onToggle={(character) => void characters.toggleEnabled(character)}
        onSave={(editingId, payload) =>
          characters.saveCharacter(editingId, payload)
        }
        onDelete={(character) => {
          void characters.deleteCharacter(character).then((deleted) => {
            if (deleted) {
              void candidates.reload();
            }
          });
        }}
        onRotate={() => void characters.rotateCharacters()}
      />
    </div>
  );
}
