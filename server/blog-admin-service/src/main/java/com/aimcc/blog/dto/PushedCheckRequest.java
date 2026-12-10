package com.aimcc.blog.dto;

import lombok.Data;

import java.util.List;

/**
 * 批量查询哪些 Pixiv 作品已经推送过。
 */
@Data
public class PushedCheckRequest {

    /** Pixiv 作品编号；非数字编号会被跳过 */
    private List<String> pixivIds;
}
