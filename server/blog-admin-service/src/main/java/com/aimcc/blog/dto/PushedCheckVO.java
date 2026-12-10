package com.aimcc.blog.dto;

import lombok.Data;

import java.util.List;

/**
 * Pixiv 作品历史推送查询结果。
 */
@Data
public class PushedCheckVO {

    /** 本次检查的有效、去重后的作品编号数量 */
    private int checked;

    /** 已存在于 push_candidate 的作品数量 */
    private int pushed;

    /** 尚未推送过的作品编号 */
    private List<String> unpushed;
}
