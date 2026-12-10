-- ============================================================
-- V6：pixiv 角色图推送——角色表 + 候选图表 + 收藏表
--
-- 每天流程：GitHub 抓图 → B 机取回并登记到 push_candidate → 用户点收藏后写入 push_collection
-- 三张表都用 push_ 前缀；角色表不叫 character，是因为它是 MySQL 的保留字，用它每次都得加反引号
-- ============================================================

-- 角色表：抓图任务按这里的 search_tag 去 pixiv 搜索
CREATE TABLE IF NOT EXISTS push_character (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    code        VARCHAR(50)  NOT NULL                COMMENT '角色代号（英文，图包里用它标识角色，唯一）',
    name        VARCHAR(50)  NOT NULL                COMMENT '角色名（中文）',
    series      VARCHAR(100) NULL                    COMMENT '所属作品',
    search_tag  VARCHAR(100) NOT NULL                COMMENT 'pixiv 搜索标签（唯一）',
    sort        INT          NOT NULL DEFAULT 0      COMMENT '排序号：同一张图同时属于多个角色时，排前面的角色优先',
    enabled     TINYINT      NOT NULL DEFAULT 1      COMMENT '是否启用：0停用 1启用',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_code (code),
    UNIQUE KEY uk_search_tag (search_tag)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT '推送角色表';

-- 候选图表：每天推给用户看的图；pixiv_id 唯一，同一张作品不会被推送两次
CREATE TABLE IF NOT EXISTS push_candidate (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    character_id BIGINT       NOT NULL                COMMENT '角色 id（逻辑关联 push_character.id）',
    pixiv_id     BIGINT       NOT NULL                COMMENT 'pixiv 作品 id',
    title        VARCHAR(255) NULL                    COMMENT '作品标题',
    artist_name  VARCHAR(100) NULL                    COMMENT '画师名',
    image_path   VARCHAR(255) NOT NULL                COMMENT '图片相对路径（相对图片根目录）',
    push_date    DATE         NOT NULL                COMMENT '推送日期',
    status       TINYINT      NOT NULL DEFAULT 0      COMMENT '状态：0待看 1已收藏 2已过期',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_pixiv_id (pixiv_id),
    KEY idx_push_date_status (push_date, status),
    KEY idx_character_id (character_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT '推送候选图表';

-- 收藏表：只有用户点过收藏的图才会进这张表；图片文件同时挪到收藏目录
CREATE TABLE IF NOT EXISTS push_collection (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    candidate_id BIGINT       NOT NULL                COMMENT '候选图 id（逻辑关联 push_candidate.id）',
    character_id BIGINT       NOT NULL                COMMENT '角色 id（逻辑关联 push_character.id）',
    pixiv_id     BIGINT       NOT NULL                COMMENT 'pixiv 作品 id',
    title        VARCHAR(255) NULL                    COMMENT '作品标题',
    artist_name  VARCHAR(100) NULL                    COMMENT '画师名',
    image_path   VARCHAR(255) NOT NULL                COMMENT '图片相对路径（相对图片根目录）',
    note         VARCHAR(500) NULL                    COMMENT '用户备注',
    collected_at DATETIME     NOT NULL                COMMENT '收藏时间',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_candidate_id (candidate_id),
    UNIQUE KEY uk_pixiv_id (pixiv_id),
    KEY idx_character_id (character_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT '推送收藏表';

-- 图包登记表：记录哪些图包已经取回，主键就是 Release 的名字（如 chars-20261209-1）。
-- 取图任务每次检查时跳过这里已有的图包，所以重复检查、任务中断后重跑都不会重复登记
CREATE TABLE IF NOT EXISTS push_batch (
    release_tag VARCHAR(64)  NOT NULL                COMMENT '图包名（Release 的 tag）',
    image_count INT          NOT NULL DEFAULT 0      COMMENT '本包实际登记的候选图张数（不含重复跳过的）',
    imported_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '取回时间',
    PRIMARY KEY (release_tag)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT '图包登记表';

-- 初始角色：code 和 search_tag 与 tools/pixiv-characters/characters.json 当前内容一致
INSERT INTO push_character (code, name, series, search_tag, sort) VALUES
    ('ellen_joe', '艾莲·乔', '绝区零', 'エレン・ジョー', 1),
    ('yukinoshita_yukino', '雪之下雪乃', '我的青春恋爱物语果然有问题', '雪ノ下雪乃', 2),
    ('yuigahama_yui', '由比滨结衣', '我的青春恋爱物语果然有问题', '由比ヶ浜結衣', 3),
    ('furina', '芙宁娜', '原神', 'フリーナ(原神)', 4),
    ('laevatain', '莱万汀', '明日方舟：终末地', 'レーヴァテイン(エンドフィールド)', 5),
    ('raiden_shogun', '雷电将军', '原神', '雷電将軍', 6),
    ('hu_tao', '胡桃', '原神', '胡桃(原神)', 7),
    ('hiyuki', '绯雪', '鸣潮', '緋雪(鳴潮)', 8);
