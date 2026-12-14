package com.aimcc.blog.controller;

import com.aimcc.blog.common.ApiResult;
import com.aimcc.blog.dto.PushCandidateVO;
import com.aimcc.blog.dto.PushCollectRequest;
import com.aimcc.blog.dto.PushCollectionVO;
import com.aimcc.blog.dto.PushedCheckRequest;
import com.aimcc.blog.dto.PushedCheckVO;
import com.aimcc.blog.service.PushService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

/**
 * 角色图推送接口：今日候选、收藏、收藏列表。
 *
 * 路径都在 /admin/push 下：网关把它们固定转发到 B 机的 admin，因为图片文件只存在 B 机。
 * 除了图片地址（/admin/push/images/**），这些接口都需要登录。
 */
@RestController
@RequestMapping("/admin/push")
@RequiredArgsConstructor
public class AdminPushController {

    private final PushService pushService;

    /** 某一天的候选图（还没收藏也没过期的）；不传 date 就是今天 */
    @GetMapping("/candidates")
    public ApiResult<List<PushCandidateVO>> candidates(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(pushService.listCandidates(date));
    }

    /** 批量查询哪些 Pixiv 作品已推送过；供 GitHub 抓图任务过滤历史作品 */
    @PostMapping("/pushed/check")
    public ApiResult<PushedCheckVO> checkPushed(@RequestBody(required = false) PushedCheckRequest request) {
        return ApiResult.ok(pushService.checkPushed(request));
    }

    /** 收藏一张候选图 */
    @PostMapping("/candidates/{id}/collect")
    public ApiResult<Long> collect(@PathVariable Long id, @RequestBody(required = false) PushCollectRequest request) {
        String note = "";
        if (request != null) {
            note = request.getNote();
        }
        return ApiResult.ok(pushService.collect(id, note));
    }

    /** 收藏列表（分页）；characterId 可选，只看某个角色的收藏 */
    @GetMapping("/collections")
    public ApiResult<Page<PushCollectionVO>> collections(
            @RequestParam(required = false) Long characterId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (size > 100) {
            size = 100;
        }
        return ApiResult.ok(pushService.listCollections(characterId, page, size));
    }

    /**
     * 上传自己的图片进收藏表；一次 1~10 张，单张不超过 10MB。
     * 返回新写入的记录（含可访问的 imageUrl），顺序和上传顺序一致。
     */
    @PostMapping("/collections/upload")
    public ApiResult<List<PushCollectionVO>> upload(
            @RequestParam Long characterId,
            @RequestParam("files") List<MultipartFile> files) {
        return ApiResult.ok(pushService.uploadCollections(characterId, files));
    }

    /** 删除一条收藏：记录和图片文件一起删 */
    @DeleteMapping("/collections/{id}")
    public ApiResult<Void> deleteCollection(@PathVariable Long id) {
        pushService.deleteCollection(id);
        return ApiResult.ok();
    }
}
