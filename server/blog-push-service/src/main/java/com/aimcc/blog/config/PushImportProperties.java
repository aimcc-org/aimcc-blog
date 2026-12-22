package com.aimcc.blog.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 候选图导入与清理配置，对应 application.yaml 里的 push.import 一节
 */
@Data
@Component
@ConfigurationProperties(prefix = "push.import")
public class PushImportProperties {

    /** 是否由本机负责图片落盘与过期清理 */
    private boolean enabled;

    /** 图片根目录 */
    private String imageDir = "/data/images";

    /** 候选图保留天数：超过后仍未收藏的会被删除 */
    private int candidateTtlDays = 7;
}
