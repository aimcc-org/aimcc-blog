package com.aimcc.blog.dto;

import lombok.Data;

/**
 * 角色新增、修改请求参数
 */
@Data
public class PushCharacterRequest {

    /** 角色代号（英文，新增后不建议改：图包里用它标识角色） */
    private String code;

    /** 角色名（中文） */
    private String name;

    /** 所属作品 */
    private String series;

    /** pixiv 搜索标签 */
    private String searchTag;

    /** 排序号，不传按 0 */
    private Integer sort;

    /** 每次抓取目标张数（1~50），不传按 10 */
    private Integer fetchLimit;

    /** 是否启用：0停用 1启用，不传按启用 */
    private Integer enabled;
}
