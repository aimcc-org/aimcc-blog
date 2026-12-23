export interface PushCandidate {
  id: number;
  characterId: number;
  characterName: string;
  series: string;
  batch: string;
  pixivId: number;
  title: string;
  artistName: string;
  imageUrl: string;
  /** 缩略图地址（未生成时后端自动回退原图地址） */
  thumbUrl?: string;
  /** 真实显示宽高（后端已按 EXIF 修正），历史数据可能为 null，前端回退 3/4 */
  width?: number | null;
  height?: number | null;
  pageUrl: string;
  pushDate: string;
}

/** 后端 MyBatis-Plus 分页返回结构 */
export interface PushPageResult<T> {
  records: T[];
  total: number;
  current: number;
  size: number;
}

export interface PushCharacter {
  id: number;
  code: string;
  name: string;
  series: string;
  searchTag: string;
  sort: number;
  /** 每次抓取目标张数（1~50） */
  fetchLimit: number;
  enabled: number;
}

export interface PushUploadedImage {
  id: number;
  title: string;
  characterName: string;
  imageUrl: string;
  /** 缩略图地址（未生成时后端自动回退原图地址） */
  thumbUrl?: string;
}

/** 新增/编辑角色的请求体；编辑时 enabled 也要整体带回，后端是全量覆盖 */
export interface PushCharacterPayload {
  code: string;
  name: string;
  series: string;
  searchTag: string;
  sort: number;
  fetchLimit: number;
  enabled: number;
}

/** 分批上传结束后的结果，失败文件留给界面重传 */
export interface UploadOutcome {
  savedCount: number;
  failedFiles: File[];
}
