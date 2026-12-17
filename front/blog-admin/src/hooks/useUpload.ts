import { useCallback, useState } from "react";
import { message } from "antd";
import { pushService } from "@/services/push";
import type { PushUploadedImage, UploadOutcome } from "@/types/push";

/** 后端一次最多收 10 张，前端按这个大小切批 */
const BATCH_SIZE = 10;

/** 批量上传：按 10 张一批顺序发送，记录进度和失败文件 */
export function useUpload() {
  const [uploading, setUploading] = useState(false);
  const [progress, setProgress] = useState("");
  const [uploaded, setUploaded] = useState<PushUploadedImage[]>([]);

  const upload = useCallback(
    async (characterId: number, files: File[]): Promise<UploadOutcome> => {
      setUploading(true);
      const total = files.length;
      const totalBatches = Math.ceil(total / BATCH_SIZE);
      const failedFiles: File[] = [];
      let savedCount = 0;

      try {
        for (let start = 0; start < total; start += BATCH_SIZE) {
          const batchNo = start / BATCH_SIZE + 1;
          const batch = files.slice(start, start + BATCH_SIZE);
          setProgress(
            `上传中 ${Math.min(start + batch.length, total)}/${total}` +
              `（第 ${batchNo}/${totalBatches} 批）`,
          );
          try {
            const saved = await pushService.uploadCollections(
              characterId,
              batch,
            );
            const records = saved ?? [];
            setUploaded((list) => [...records, ...list]);
            savedCount += records.length;
          } catch (cause) {
            message.error(
              `第 ${batchNo} 批失败：${cause instanceof Error ? cause.message : "请求失败"}`,
            );
            failedFiles.push(...batch);
          }
        }
      } finally {
        setUploading(false);
        setProgress("");
      }

      if (savedCount > 0) {
        message.success(`已上传 ${savedCount} 张`);
      }
      if (failedFiles.length > 0) {
        message.warning(`${failedFiles.length} 张没传上去，可重新选择后再传`);
      }
      return { savedCount, failedFiles };
    },
    [],
  );

  /** 删除某张刚上传的图，成功后从结果列表移除 */
  const removeUploaded = useCallback(async (id: number) => {
    try {
      await pushService.deleteCollection(id);
      setUploaded((list) => list.filter((item) => item.id !== id));
      message.success("已删除");
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : "删除失败");
      throw cause;
    }
  }, []);

  return { uploading, progress, uploaded, upload, removeUploaded };
}
