package com.aimcc.blog.controller;

import com.aimcc.blog.common.ApiResult;
import com.aimcc.blog.dto.PushCharacterRequest;
import com.aimcc.blog.dto.PushCharacterVO;
import com.aimcc.blog.service.PushCharacterService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色图推送：角色管理接口（查、增、改；不提供删除，不想推送某个角色时把它停用）
 *
 * 路径同样在 /admin/push 下，由网关固定转发到 B 机的 admin。
 * 只有 /public 这个读接口免登录（抓图任务和手机页面要用），其余都要登录。
 */
@RestController
@RequestMapping("/admin/push/characters")
@RequiredArgsConstructor
public class AdminPushCharacterController {

    private final PushCharacterService pushCharacterService;

    /** 角色列表 */
    @GetMapping
    public ApiResult<List<PushCharacterVO>> list() {
        return ApiResult.ok(pushCharacterService.listCharacters());
    }

    /**
     * 启用中的角色清单，免登录。
     * 抓图任务在 GitHub 的海外机器上跑，没法登录，靠这个接口拿角色；
     * 手机页面以后展示角色也走这里。
     */
    @GetMapping("/public")
    public ApiResult<List<PushCharacterVO>> listPublic() {
        return ApiResult.ok(pushCharacterService.listEnabledCharacters());
    }

    /** 新增角色 */
    @PostMapping
    public ApiResult<Long> add(@RequestBody PushCharacterRequest request) {
        return ApiResult.ok(pushCharacterService.addCharacter(request));
    }

    /** 修改角色 */
    @PutMapping("/{id}")
    public ApiResult<Void> update(@PathVariable Long id, @RequestBody PushCharacterRequest request) {
        pushCharacterService.updateCharacter(id, request);
        return ApiResult.ok();
    }

    /** 删除角色（存在收藏图时会拒绝删除） */
    @DeleteMapping("/{id}")
    public ApiResult<Void> delete(@PathVariable Long id) {
        pushCharacterService.deleteCharacter(id);
        return ApiResult.ok();
    }

    /** 顺序换一批启用角色（从排在最靠后的已启用角色往下顺延，默认 5 个） */
    @PostMapping("/rotate")
    public ApiResult<List<PushCharacterVO>> rotate(@RequestParam(required = false) Integer count) {
        return ApiResult.ok(pushCharacterService.rotateEnabledCharacters(count));
    }
}
