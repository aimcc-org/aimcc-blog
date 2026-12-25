package com.aimcc.blog.service;

import com.aimcc.blog.dto.PushCharacterRequest;
import com.aimcc.blog.dto.PushCharacterVO;
import com.aimcc.blog.entity.PushCharacter;

import java.util.List;
import java.util.Map;

/**
 * 角色图推送：角色管理与轮换启用
 */
public interface PushCharacterService {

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
     * 把角色整理成「角色 id → 角色」对照表，供候选/收藏列表组装角色名
     */
    Map<Long, PushCharacter> loadCharacterById();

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
