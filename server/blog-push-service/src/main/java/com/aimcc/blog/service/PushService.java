package com.aimcc.blog.service;

import com.aimcc.blog.dto.PushCandidateVO;
import com.aimcc.blog.dto.PushCharacterRequest;
import com.aimcc.blog.dto.PushCharacterVO;
import com.aimcc.blog.dto.PushCollectionVO;
import com.aimcc.blog.dto.PushedCheckRequest;
import com.aimcc.blog.dto.PushedCheckVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

/**
 * 角色图推送：今日候选、收藏、角色管理
 */
public interface PushService {

    /**
     * 查询某一天还没处理的候选图，按批次/ id 排序后内存分页；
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

    /**
     * 角色列表，按排序号从小到大
     */
    List<PushCharacterVO> listCharacters();

    /**
     * 启用中的角色清单，按排序号从小到大。
     * 给抓图任务取角色、手机页面展示用，所以只返回启用角色，且不要登录。
     */
    List<PushCharacterVO> listEnabledCharacters();

    /**
     * 新增角色，返回角色 id
     */
    Long addCharacter(PushCharacterRequest request);

    /**
     * 修改角色
     */
    void updateCharacter(Long id, PushCharacterRequest request);

    /**
     * 删除角色：存在收藏图时拒绝删除；无收藏图时清理该角色候选图记录与磁盘文件后删除
     */
    void deleteCharacter(Long id);

    /**
     * 顺序换一批启用角色：从排在最靠后的已启用角色往下顺延启用 count 个（默认 5 个），其余停用
     */
    List<PushCharacterVO> rotateEnabledCharacters(Integer count);
}
