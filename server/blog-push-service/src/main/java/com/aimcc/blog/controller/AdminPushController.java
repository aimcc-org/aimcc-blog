package com.aimcc.blog.controller;

import com.aimcc.blog.common.ApiResult;
import com.aimcc.blog.dto.PushCandidateVO;
import com.aimcc.blog.dto.PushCollectRequest;
import com.aimcc.blog.dto.PushCollectionVO;
import com.aimcc.blog.dto.PushedCheckRequest;
import com.aimcc.blog.dto.PushedCheckVO;
import com.aimcc.blog.service.PushCandidateService;
import com.aimcc.blog.service.PushCollectionService;
import com.aimcc.blog.service.PushImportService;
import com.aimcc.blog.task.PushFetchTriggerTask;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

/**
 * 角色图推送管理接口：今日候选、收藏、上传、删除。
 *
 * 路径都在 /admin/push 下：网关把它们固定转发到 B 机的 push 服务，因为图片文件只存在 B 机。
 * 除了图片地址（/admin/push/images/**）和抓图任务专用的只读接口，这些接口都需要登录。
 * 收藏墙的公开只读列表在 {@link PublicPushController}。
 */
@RestController
@RequestMapping("/admin/push")
@RequiredArgsConstructor
public class AdminPushController {

    private final PushCandidateService pushCandidateService;

    private final PushCollectionService pushCollectionService;

    private final PushImportService pushImportService;

    private final PushFetchTriggerTask pushFetchTriggerTask;

    /** 某一天的候选图（还没收藏也没过期的），按页返回；不传 date 就是今天 */
    @GetMapping("/candidates")
    public ApiResult<Page<PushCandidateVO>> candidates(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (size > 100) {
            size = 100;
        }
        return ApiResult.ok(pushCandidateService.listCandidates(date, page, size));
    }

    /** 批量查询哪些 Pixiv 作品已推送过；供 GitHub 抓图任务过滤历史作品 */
    @PostMapping("/pushed/check")
    public ApiResult<PushedCheckVO> checkPushed(@RequestBody(required = false) PushedCheckRequest request) {
        return ApiResult.ok(pushCandidateService.checkPushed(request));
    }

    /** 接收 GitHub 抓图任务直传的 zip 图包并立即入库 */
    @PostMapping("/batches/upload")
    public ApiResult<Integer> uploadBatch(
            @RequestParam String releaseTag,
            @RequestParam("file") MultipartFile file) {
        int imported = pushImportService.importUploadedBatch(releaseTag, file);
        return ApiResult.ok(imported);
    }

    /** 收藏一张候选图 */
    @PostMapping("/candidates/{id}/collect")
    public ApiResult<Long> collect(@PathVariable Long id, @RequestBody(required = false) PushCollectRequest request) {
        String note = "";
        if (request != null) {
            note = request.getNote();
        }
        return ApiResult.ok(pushCandidateService.collect(id, note));
    }

    /**
     * 上传自己的图片进收藏表；一次 1~10 张，单张不超过 10MB。
     * 返回新写入的记录（含可访问的 imageUrl），顺序和上传顺序一致。
     */
    @PostMapping("/collections/upload")
    public ApiResult<List<PushCollectionVO>> upload(
            @RequestParam Long characterId,
            @RequestParam("files") List<MultipartFile> files) {
        return ApiResult.ok(pushCollectionService.uploadCollections(characterId, files));
    }

    /** 删除一条收藏：记录和图片文件一起删 */
    @DeleteMapping("/collections/{id}")
    public ApiResult<Void> deleteCollection(@PathVariable Long id) {
        pushCollectionService.deleteCollection(id);
        return ApiResult.ok();
    }

    /** 查询定时抓图开关状态 */
    @GetMapping("/fetch/schedule")
    public ApiResult<Boolean> getFetchSchedule() {
        return ApiResult.ok(pushFetchTriggerTask.isScheduleEnabled());
    }

    /** 切换定时抓图开关状态 */
    @PutMapping("/fetch/schedule")
    public ApiResult<Boolean> setFetchSchedule(@RequestParam boolean enabled) {
        pushFetchTriggerTask.setScheduleEnabled(enabled);
        return ApiResult.ok(enabled);
    }

    /** 手动立即触发一次 GitHub 抓图任务 */
    @PostMapping("/fetch/trigger")
    public ApiResult<Void> triggerFetch() {
        pushFetchTriggerTask.triggerManually();
        return ApiResult.ok();
    }
}
