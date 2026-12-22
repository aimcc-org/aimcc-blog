-- V9：推送角色表增加每次抓取目标张数，支持在管理后台按角色单独配置
ALTER TABLE push_character
    ADD COLUMN fetch_limit INT NOT NULL DEFAULT 10 COMMENT '每次抓取目标张数（1~50）' AFTER sort;
