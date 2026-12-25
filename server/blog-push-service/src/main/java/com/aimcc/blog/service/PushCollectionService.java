package com.aimcc.blog.service;

import com.aimcc.blog.dto.PushCollectionVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 角色图推送：收藏列表、手工上传与删除
 */
public interface PushCollectionService {

    /**
     * 收藏列表（分页）；characterId 为 null 时不按角色筛选
     */
    Page<PushCollectionVO> listCollections(Long characterId, int page, int size);

    /**
     * 上传自己的图片进收藏表：图片落进和 pixiv 收藏同一个目录，只是没有 pixiv 编号
     *
     * @param characterId 挂到哪个角色身上，必填
     * @param files       1~10 张图片
     * @return 新写入的收藏记录，顺序和入参一致
     */
    List<PushCollectionVO> uploadCollections(Long characterId, List<MultipartFile> files);

    /**
     * 删除一条收藏：记录和图片文件一起删
     */
    void deleteCollection(Long id);
}
