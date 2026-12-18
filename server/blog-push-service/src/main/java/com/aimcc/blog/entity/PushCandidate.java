package com.aimcc.blog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 推送候选图表：每天推给用户看的图
 */
@TableName("push_candidate")
@Data
public class PushCandidate {

    /** 待看：还没处理 */
    public static final int STATUS_PENDING = 0;

    /** 已收藏 */
    public static final int STATUS_COLLECTED = 1;

    /** 已过期：超过保留天数仍没收藏，图片文件已删除 */
    public static final int STATUS_EXPIRED = 2;

    /** 主键，数据库自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 角色 id（逻辑关联 push_character.id） */
    private Long characterId;

    /** pixiv 作品 id，全表唯一 */
    private Long pixivId;

    /** 作品标题 */
    private String title;

    /** 画师名 */
    private String artistName;

    /** 图片相对路径（相对图片根目录） */
    private String imagePath;

    /** 显示宽度（按 EXIF 方向修正），历史数据可能为空 */
    private Integer width;

    /** 显示高度（按 EXIF 方向修正），历史数据可能为空 */
    private Integer height;

    /** 推送日期 */
    private LocalDate pushDate;

    /** 状态：0待看 1已收藏 2已过期 */
    private Integer status;

    /** 创建时间（数据库自动维护） */
    private LocalDateTime createdAt;
}
