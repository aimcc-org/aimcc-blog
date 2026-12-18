package com.aimcc.blog.dto;

import lombok.Data;

import java.time.LocalDate;

/**
 * 候选图 VO：今日推送页面的每一张图
 */
@Data
public class PushCandidateVO {

    /** 候选图 id，收藏时用它 */
    private Long id;

    /** 角色 id */
    private Long characterId;

    /** 角色名（中文） */
    private String characterName;

    /** 所属作品 */
    private String series;

    /** 所属批次，例如 20261209-3 */
    private String batch;

    /** pixiv 作品 id */
    private Long pixivId;

    /** 作品标题 */
    private String title;

    /** 画师名 */
    private String artistName;

    /** 图片访问地址（不登录也能打开） */
    private String imageUrl;

    /** 显示宽度（按 EXIF 方向修正），历史数据可能为空，前端用兜底比例 */
    private Integer width;

    /** 显示高度（按 EXIF 方向修正），历史数据可能为空，前端用兜底比例 */
    private Integer height;

    /** pixiv 作品页地址 */
    private String pageUrl;

    /** 推送日期 */
    private LocalDate pushDate;
}
