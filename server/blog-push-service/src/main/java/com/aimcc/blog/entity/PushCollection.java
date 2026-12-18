package com.aimcc.blog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 推送收藏表：只有用户点过收藏的图才会进这张表
 */
@TableName("push_collection")
@Data
public class PushCollection {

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

    /** 用户备注 */
    private String note;

    /** 收藏时间 */
    private LocalDateTime collectedAt;

    /** 创建时间（数据库自动维护） */
    private LocalDateTime createdAt;
}
