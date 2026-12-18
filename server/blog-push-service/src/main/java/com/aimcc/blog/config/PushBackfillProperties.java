package com.aimcc.blog.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 历史图片宽高一次性回填任务的配置，对应 application.yaml 里的 push.backfill 一节。
 *
 * <p>回填不是常驻功能，默认 enabled=false，只有 B 机用 one-shot 容器手动打开。
 */
@Data
@Component
@ConfigurationProperties(prefix = "push.backfill")
public class PushBackfillProperties {

    /** 是否在启动时执行回填；默认关闭，正常提供服务的 push 容器不能打开 */
    private boolean enabled;

    /** false=只扫描统计不写库（dry-run），true=真正更新 width/height */
    private boolean apply;

    /** 按 id 游标分页时每批处理的条数 */
    private int batchSize = 500;
}
