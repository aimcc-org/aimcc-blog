package com.aimcc.blog.service;

import org.springframework.web.multipart.MultipartFile;

/**
 * 候选图导入与过期清理
 */
public interface PushImportService {

    /**
     * 接收抓图任务直传的 zip 图包，解压并登记到候选图表，返回本次新登记张数
     */
    int importUploadedBatch(String releaseTag, MultipartFile file);

    /**
     * 把超过保留天数、仍然没人收藏的候选图删掉文件并标记为已过期
     */
    void expireOldCandidates();
}
