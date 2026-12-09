package com.aimcc.blog.controller;

import com.aimcc.blog.common.ApiResult;
import com.aimcc.blog.dto.PushCharacterRequest;
import com.aimcc.blog.dto.PushCharacterVO;
import com.aimcc.blog.service.PushService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色图推送：角色管理接口（查、增、改；不提供删除，不想推送某个角色时把它停用）
 *
 * 路径同样在 /admin/push 下，由网关固定转发到 B 机的 admin，且都需要登录。
 */
@RestController
@RequestMapping("/admin/push/characters")
@RequiredArgsConstructor
public class AdminPushCharacterController {

    private final PushService pushService;

    /** 角色列表 */
    @GetMapping
    public ApiResult<List<PushCharacterVO>> list() {
        return ApiResult.ok(pushService.listCharacters());
    }

    /** 新增角色 */
    @PostMapping
    public ApiResult<Long> add(@RequestBody PushCharacterRequest request) {
        return ApiResult.ok(pushService.addCharacter(request));
    }

    /** 修改角色 */
    @PutMapping("/{id}")
    public ApiResult<Void> update(@PathVariable Long id, @RequestBody PushCharacterRequest request) {
        pushService.updateCharacter(id, request);
        return ApiResult.ok();
    }
}
