package com.aimcc.blog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 推送角色表
 */
@TableName("push_character")
@Data
public class PushCharacter {

    /** 主键，数据库自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 角色代号（英文，图包里用它标识角色） */
    private String code;

    /** 角色名（中文） */
    private String name;

    /** 所属作品 */
    private String series;

    /** pixiv 搜索标签 */
    private String searchTag;

    /** 排序号：排前面的角色优先 */
    private Integer sort;

    /** 每次抓取目标张数（1~50） */
    private Integer fetchLimit;

    /** 是否启用：0停用 1启用 */
    private Integer enabled;

    /** 创建时间（数据库自动维护） */
    private LocalDateTime createdAt;

    /** 更新时间（数据库自动维护） */
    private LocalDateTime updatedAt;
}
