package com.aimcc.blog.controller;

import com.aimcc.blog.common.ApiResult;
import com.aimcc.blog.dto.PushCharacterVO;
import com.aimcc.blog.dto.PushCollectionVO;
import com.aimcc.blog.service.PushCharacterService;
import com.aimcc.blog.service.PushCollectionService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 推送域公开只读接口：收藏墙列表和角色清单（含停用，供筛选历史收藏）。
 *
 * <p>路径在 /push 下，不匹配 Sa-Token 拦截器的 /admin/** 规则，未登录也能访问。
 * 所有写操作（收藏、上传、删除、角色增改）仍留在 /admin/push 下，必须登录。
 *
 * <p>网关把 /api/push/** 固定转发到 B 机的 push 服务，因为图片文件只存在 B 机。
 */
@RestController
@RequestMapping("/push")
@RequiredArgsConstructor
public class PublicPushController {

    private final PushCollectionService pushCollectionService;

    private final PushCharacterService pushCharacterService;

    /** 收藏墙分页列表；characterId 可选，只看某个角色的收藏 */
    @GetMapping("/collections")
    public ApiResult<Page<PushCollectionVO>> collections(
            @RequestParam(required = false) Long characterId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (size > 100) {
            size = 100;
        }
        return ApiResult.ok(pushCollectionService.listCollections(characterId, page, size));
    }

    /**
     * 收藏墙筛选标签用的角色清单：返回全部角色（含停用）。
     *
     * <p>停用只是不再参与抓图，历史收藏仍要能在墙上按角色筛选；
     * 抓图任务专用的「仅启用」清单是 /admin/push/characters/public，不能共用。
     */
    @GetMapping("/characters")
    public ApiResult<List<PushCharacterVO>> characters() {
        return ApiResult.ok(pushCharacterService.listCharacters());
    }
}
