package com.aimcc.blog.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 取图任务的配置项，对应 application.yaml 里的 push.import 一节
 */
@Data
@Component
@ConfigurationProperties(prefix = "push.import")
public class PushImportProperties {

    /** 是否由本机负责取图：图片文件落在哪台机器，就只在哪台机器打开 */
    private boolean enabled;

    /** 图片根目录（宿主机上的目录，同时挂载进 admin 容器） */
    private String imageDir = "/data/images";

    /** 中转仓，格式为「组织名/仓库名」 */
    private String repo = "aimcc-org/aimcc-blog";

    /** 候选图保留天数：超过后仍未收藏的会被删除 */
    private int candidateTtlDays = 7;
}
