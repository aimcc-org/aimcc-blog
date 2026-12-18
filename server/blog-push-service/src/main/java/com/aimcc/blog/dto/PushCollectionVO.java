package com.aimcc.blog.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 收藏 VO：收藏墙页面的每一张图
 */
@Data
public class PushCollectionVO {

    /** 收藏记录 id */
    private Long id;

    /** 角色 id */
    private Long characterId;

    /** 角色名（中文） */
    private String characterName;

    /** 所属作品 */
    private String series;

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

    /** 用户备注 */
    private String note;

    /** 收藏时间 */
    private LocalDateTime collectedAt;
}
