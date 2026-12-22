package com.aimcc.blog.dto;

import lombok.Data;

/**
 * 角色 VO：角色管理页面的每一条
 */
@Data
public class PushCharacterVO {

    /** 角色 id */
    private Long id;

    /** 角色代号（英文） */
    private String code;

    /** 角色名（中文） */
    private String name;

    /** 所属作品 */
    private String series;

    /** pixiv 搜索标签 */
    private String searchTag;

    /** 排序号 */
    private Integer sort;

    /** 每次抓取目标张数 */
    private Integer fetchLimit;

    /** 是否启用：0停用 1启用 */
    private Integer enabled;
}
