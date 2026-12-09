package com.aimcc.blog.dto;

import lombok.Data;

/**
 * 收藏请求参数
 */
@Data
public class PushCollectRequest {

    /** 备注，可以不写 */
    private String note;
}
