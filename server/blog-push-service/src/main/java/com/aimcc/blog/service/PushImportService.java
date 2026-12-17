package com.aimcc.blog.service;

/**
 * 取图任务：把中转仓里的新图包取回来，并清理过期的候选图
 */
public interface PushImportService {

    /**
     * 检查中转仓，把还没取过的图包下载、解压并登记到候选图表
     */
    void importNewReleases();

    /**
     * 把超过保留天数、仍然没人收藏的候选图删掉文件并标记为已过期
     */
    void expireOldCandidates();
}
