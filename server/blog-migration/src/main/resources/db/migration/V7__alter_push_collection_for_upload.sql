-- 收藏表改造：既装「从候选收藏的 pixiv 图」，也装「自己上传的图」。
-- 1) 去掉 candidate_id：它只是「这条收藏来自哪条候选」的追溯线索，业务代码没有任何读取，
--    同一作品只能收藏一次已由 uk_pixiv_id 保证，不需要它做二次保险。
-- 2) pixiv_id 改成可空：自己上传的图没有 pixiv 编号。
--    character_id 保持 NOT NULL，上传时必须选择角色，收藏墙仍能按角色筛选。
--    唯一索引 uk_pixiv_id 保留，MySQL 的唯一索引允许多个 NULL，不影响自上传的图。
-- 3) 不新增字段：自己上传的图用 title 存原文件名，其余沿用现有列。

-- 先单独删索引，再删列，避免同一语句里索引与列同时变更的兼容性问题
ALTER TABLE push_collection DROP INDEX uk_candidate_id;

ALTER TABLE push_collection
    DROP COLUMN candidate_id,
    MODIFY COLUMN pixiv_id BIGINT NULL COMMENT 'pixiv 作品 id，自己上传的为空';

ALTER TABLE push_collection COMMENT = '推送收藏表（pixiv 收藏 + 自己上传的图片）';
