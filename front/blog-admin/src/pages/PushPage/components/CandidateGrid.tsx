import { Button, Empty, Image, Spin, Tag, Typography } from "antd";
import type { PushCandidate } from "@/types/push";

interface CandidateGridProps {
  candidates: PushCandidate[];
  loading: boolean;
  pendingId: number | null;
  collectedIds: number[];
  onCollect: (candidate: PushCandidate) => void;
}

/** 候选瀑布流：图片保持原比例，悬浮操作放在下方信息区（移动端也能点） */
export default function CandidateGrid({
  candidates,
  loading,
  pendingId,
  collectedIds,
  onCollect,
}: CandidateGridProps) {
  if (loading) {
    return (
      <div className="push-admin__state">
        <Spin size="large" />
      </div>
    );
  }

  if (candidates.length === 0) {
    return (
      <div className="push-admin__state">
        <Empty description="今天还没有候选图，点右上角刷新或等抓图任务跑一轮" />
      </div>
    );
  }

  return (
    <div className="push-grid">
      {candidates.map((candidate) => {
        const collected = collectedIds.includes(candidate.id);
        return (
          <figure className="push-card" key={candidate.id}>
            <Image
              className="push-card__image"
              src={candidate.imageUrl}
              alt={candidate.title}
              loading="lazy"
            />
            <figcaption className="push-card__body">
              <div className="push-card__name">{candidate.characterName}</div>
              <Typography.Paragraph
                className="push-card__title"
                ellipsis={{ rows: 2 }}
                title={candidate.title}
              >
                {candidate.title}
              </Typography.Paragraph>
              <div className="push-card__meta">
                {candidate.artistName ? `画师：${candidate.artistName}` : ""}
              </div>
              <div className="push-card__actions">
                {collected ? (
                  <Tag color="green" style={{ marginInlineEnd: 0 }}>
                    已收藏
                  </Tag>
                ) : (
                  <Button
                    type="primary"
                    size="small"
                    loading={pendingId === candidate.id}
                    onClick={() => onCollect(candidate)}
                  >
                    收藏
                  </Button>
                )}
                {candidate.pageUrl && (
                  <a href={candidate.pageUrl} target="_blank" rel="noreferrer">
                    原帖 ↗
                  </a>
                )}
              </div>
            </figcaption>
          </figure>
        );
      })}
    </div>
  );
}
