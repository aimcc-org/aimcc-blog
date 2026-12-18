-- ============================================================
-- V8：候选图、收藏图增加显示宽高
--
-- 用途：前端瀑布流在图片加载前就能按真实比例占位，避免统一 3/4 兜底
--       在横图/方图下方留出空白。宽高在图片落盘时从文件头读取，
--       已按 EXIF 方向交换，存的是浏览器实际显示的比例。
-- 历史数据允许为 NULL：由一次性回填任务扫描磁盘文件补齐；
--       已过期删除文件的候选图无法回填，保持 NULL，前端继续用兜底比例。
-- ============================================================

ALTER TABLE push_candidate
    ADD COLUMN width  INT NULL COMMENT '图片显示宽度（按 EXIF 方向修正），历史数据可能为空' AFTER image_path,
    ADD COLUMN height INT NULL COMMENT '图片显示高度（按 EXIF 方向修正），历史数据可能为空' AFTER width;

ALTER TABLE push_collection
    ADD COLUMN width  INT NULL COMMENT '图片显示宽度（按 EXIF 方向修正），历史数据可能为空' AFTER image_path,
    ADD COLUMN height INT NULL COMMENT '图片显示高度（按 EXIF 方向修正），历史数据可能为空' AFTER width;
