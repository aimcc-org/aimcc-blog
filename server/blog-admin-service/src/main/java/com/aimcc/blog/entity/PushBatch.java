package com.aimcc.blog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 图包登记表：记录哪些图包已经取回
 */
@TableName("push_batch")
@Data
public class PushBatch {

    /** 图包名（Release 的 tag），直接当主键用，不是自增 */
    @TableId(type = IdType.INPUT)
    private String releaseTag;

    /** 本包实际登记的候选图张数 */
    private Integer imageCount;

    /** 取回时间 */
    private LocalDateTime importedAt;
}
