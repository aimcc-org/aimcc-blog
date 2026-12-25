package com.aimcc.blog.service;

import com.aimcc.blog.dto.PushCandidateVO;
import com.aimcc.blog.dto.PushedCheckRequest;
import com.aimcc.blog.dto.PushedCheckVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.time.LocalDate;

/**
 * 角色图推送：候选图查询、查重与收藏
 */
public interface PushCandidateService {

    /**
     * 查询某一天还没处理的候选图，按批次/id 排序后内存分页；
     * date 为 null 时指今天（北京时间）。
     */
    Page<PushCandidateVO> listCandidates(LocalDate date, int page, int size);

    /**
     * 批量查询已推送过的 Pixiv 作品；空列表直接返回空结果，不访问数据库。
     */
    PushedCheckVO checkPushed(PushedCheckRequest request);

    /**
     * 收藏一张候选图，并把图片文件挪到收藏目录
     *
     * @param candidateId 候选图 id
     * @param note        备注，可以不写
     * @return 收藏记录 id
     */
    Long collect(Long candidateId, String note);
}
