package com.aimcc.blog.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * B 机触发 GitHub 抓图 workflow 的配置。
 */
@Component
@ConfigurationProperties(prefix = "push.fetch-trigger")
@Data
public class PushFetchTriggerProperties {

    /** GitHub fine-grained token；只需要目标仓库的 Actions: write 权限 */
    private String githubToken = "";

    /** GitHub 仓库，格式为 owner/repository */
    private String repo = "aimcc-org/aimcc-blog";

    /** 抓图 workflow 文件名 */
    private String workflow = "character-fetch.yml";

    /** 触发时使用的分支 */
    private String ref = "main";
}
