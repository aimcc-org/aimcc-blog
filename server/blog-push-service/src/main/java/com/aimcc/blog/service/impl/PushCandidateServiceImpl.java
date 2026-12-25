package com.aimcc.blog.service.impl;

import com.aimcc.blog.common.ErrorCode;
import com.aimcc.blog.config.PushImageConfig;
import com.aimcc.blog.config.PushImportProperties;
import com.aimcc.blog.dto.PushCandidateVO;
import com.aimcc.blog.dto.PushedCheckRequest;
import com.aimcc.blog.dto.PushedCheckVO;
import com.aimcc.blog.entity.PushCandidate;
import com.aimcc.blog.entity.PushCharacter;
import com.aimcc.blog.entity.PushCollection;
import com.aimcc.blog.exception.BizException;
import com.aimcc.blog.mapper.PushCandidateMapper;
import com.aimcc.blog.mapper.PushCollectionMapper;
import com.aimcc.blog.service.PushCandidateService;
import com.aimcc.blog.service.PushCharacterService;
import com.aimcc.blog.util.ThumbnailGenerator;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 候选图业务实现：按日列表、Pixiv 历史查重、收藏挪图
 */
@Service
@RequiredArgsConstructor
public class PushCandidateServiceImpl implements PushCandidateService {

    private static final String COLLECTION_DIR = "collection";
    private static final String PIXIV_WORK_URL = "https://www.pixiv.net/artworks/";
    private static final int MAX_NOTE_LENGTH = 500;
    private static final int MAX_PIXIV_IDS_PER_REQUEST = 2000;
    private static final int PIXIV_QUERY_BATCH_SIZE = 2000;
    private static final Pattern PIXIV_ID_PATTERN = Pattern.compile("^[0-9]+$");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final PushCandidateMapper pushCandidateMapper;
    private final PushCollectionMapper pushCollectionMapper;
    private final PushCharacterService pushCharacterService;
    private final PushImportProperties pushImportProperties;

    @Override
    public Page<PushCandidateVO> listCandidates(LocalDate date, int page, int size) {
        LocalDate pushDate = date != null ? date : LocalDate.now(ZONE);
        LambdaQueryWrapper<PushCandidate> wrapper = new LambdaQueryWrapper<PushCandidate>()
                .eq(PushCandidate::getPushDate, pushDate)
                .eq(PushCandidate::getStatus, PushCandidate.STATUS_PENDING);
        List<PushCandidate> candidates = new ArrayList<>(pushCandidateMapper.selectList(wrapper));

        // 同一天多批抓图时，最新批次排在前面，批内按 id 升序
        candidates.sort(Comparator.comparing((PushCandidate c) -> batchOf(c.getImagePath()))
                .reversed()
                .thenComparing(PushCandidate::getId));

        int total = candidates.size();
        int safePage = Math.max(page, 1);
        int safeSize = Math.max(size, 1);
        int from = Math.min((safePage - 1) * safeSize, total);
        int to = Math.min(from + safeSize, total);

        Map<Long, PushCharacter> characterById = pushCharacterService.loadCharacterById();
        List<PushCandidateVO> records = candidates.subList(from, to).stream()
                .map(c -> toCandidateVO(c, characterById.get(c.getCharacterId())))
                .toList();

        Page<PushCandidateVO> result = new Page<>(safePage, safeSize, total);
        result.setRecords(records);
        return result;
    }

    @Override
    public PushedCheckVO checkPushed(PushedCheckRequest request) {
        PushedCheckVO result = new PushedCheckVO();
        result.setChecked(0);
        result.setPushed(0);
        result.setUnpushed(List.of());

        if (request == null || request.getPixivIds() == null || request.getPixivIds().isEmpty()) {
            return result;
        }
        if (request.getPixivIds().size() > MAX_PIXIV_IDS_PER_REQUEST) {
            throw new BizException(ErrorCode.BAD_REQUEST, "pixivIds 单次最多 " + MAX_PIXIV_IDS_PER_REQUEST + " 个");
        }

        Map<Long, String> uniqueIds = parseUniquePixivIds(request.getPixivIds());
        if (uniqueIds.isEmpty()) {
            return result;
        }

        Set<Long> pushedIds = queryPushedIds(new ArrayList<>(uniqueIds.keySet()));
        List<String> unpushedIds = uniqueIds.entrySet().stream()
                .filter(entry -> !pushedIds.contains(entry.getKey()))
                .map(Map.Entry::getValue)
                .toList();

        result.setChecked(uniqueIds.size());
        result.setPushed(pushedIds.size());
        result.setUnpushed(unpushedIds);
        return result;
    }

    @Override
    @Transactional
    public Long collect(Long candidateId, String note) {
        PushCandidate candidate = pushCandidateMapper.selectById(candidateId);
        if (candidate == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "候选图不存在");
        }
        if (candidate.getStatus() == PushCandidate.STATUS_COLLECTED) {
            throw new BizException(ErrorCode.BAD_REQUEST, "这张图已经收藏过了");
        }
        if (candidate.getStatus() == PushCandidate.STATUS_EXPIRED) {
            throw new BizException(ErrorCode.BAD_REQUEST, "这张图已经过期，无法收藏");
        }

        String collectionPath = moveImageToCollection(candidate);
        ThumbnailGenerator.moveQuietly(Path.of(pushImportProperties.getImageDir()), candidate.getImagePath(), collectionPath);

        PushCollection collection = new PushCollection();
        collection.setCharacterId(candidate.getCharacterId());
        collection.setPixivId(candidate.getPixivId());
        collection.setTitle(candidate.getTitle());
        collection.setArtistName(candidate.getArtistName());
        collection.setImagePath(collectionPath);
        collection.setWidth(candidate.getWidth());
        collection.setHeight(candidate.getHeight());
        collection.setNote(normalizeNote(note));
        collection.setCollectedAt(LocalDateTime.now(ZONE));
        pushCollectionMapper.insert(collection);

        candidate.setStatus(PushCandidate.STATUS_COLLECTED);
        pushCandidateMapper.updateById(candidate);
        return collection.getId();
    }

    /** 过滤非法编号、去重并保留原始顺序 */
    private Map<Long, String> parseUniquePixivIds(List<String> rawIds) {
        Map<Long, String> unique = new LinkedHashMap<>();
        for (String text : rawIds) {
            if (text == null || !PIXIV_ID_PATTERN.matcher(text).matches()) {
                continue;
            }
            try {
                long id = Long.parseLong(text);
                if (id > 0) {
                    unique.putIfAbsent(id, String.valueOf(id));
                }
            } catch (NumberFormatException ignored) {
                // 超出 BIGINT 范围视为无效编号
            }
        }
        return unique;
    }

    private Set<Long> queryPushedIds(List<Long> allIds) {
        Set<Long> pushedIds = new HashSet<>();
        for (int start = 0; start < allIds.size(); start += PIXIV_QUERY_BATCH_SIZE) {
            List<Long> batch = allIds.subList(start, Math.min(start + PIXIV_QUERY_BATCH_SIZE, allIds.size()));
            LambdaQueryWrapper<PushCandidate> wrapper = new LambdaQueryWrapper<PushCandidate>()
                    .select(PushCandidate::getPixivId)
                    .in(PushCandidate::getPixivId, batch);
            pushCandidateMapper.selectList(wrapper).stream()
                    .map(PushCandidate::getPixivId)
                    .forEach(pushedIds::add);
        }
        return pushedIds;
    }

    private String moveImageToCollection(PushCandidate candidate) {
        Path imageDir = Path.of(pushImportProperties.getImageDir());
        Path source = imageDir.resolve(candidate.getImagePath());
        if (!Files.exists(source)) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "图片文件不存在，无法收藏");
        }

        String fileName = candidate.getPixivId() + "." + extensionOf(candidate.getImagePath());
        Path target = imageDir.resolve(COLLECTION_DIR).resolve(fileName);
        try {
            Files.createDirectories(target.getParent());
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "图片文件移动失败，收藏没有完成");
        }
        return COLLECTION_DIR + "/" + fileName;
    }

    private PushCandidateVO toCandidateVO(PushCandidate candidate, PushCharacter character) {
        PushCandidateVO vo = new PushCandidateVO();
        vo.setId(candidate.getId());
        vo.setCharacterId(candidate.getCharacterId());
        if (character != null) {
            vo.setCharacterName(character.getName());
            vo.setSeries(character.getSeries());
        }
        vo.setBatch(batchOf(candidate.getImagePath()));
        vo.setPixivId(candidate.getPixivId());
        vo.setTitle(candidate.getTitle());
        vo.setArtistName(candidate.getArtistName());
        vo.setImageUrl(PushImageConfig.IMAGE_URL_PREFIX + candidate.getImagePath());
        vo.setThumbUrl(ThumbnailGenerator.resolveThumbUrl(Path.of(pushImportProperties.getImageDir()), candidate.getImagePath()));
        vo.setWidth(candidate.getWidth());
        vo.setHeight(candidate.getHeight());
        vo.setPageUrl(PIXIV_WORK_URL + candidate.getPixivId());
        vo.setPushDate(candidate.getPushDate());
        return vo;
    }

    private String batchOf(String imagePath) {
        String[] parts = imagePath.split("/");
        return parts.length >= 3 ? parts[1] : "";
    }

    private String extensionOf(String imagePath) {
        int dot = imagePath.lastIndexOf('.');
        return dot >= 0 ? imagePath.substring(dot + 1) : "";
    }

    private String normalizeNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String trimmed = note.trim();
        if (trimmed.length() > MAX_NOTE_LENGTH) {
            throw new BizException(ErrorCode.BAD_REQUEST, "备注最多 " + MAX_NOTE_LENGTH + " 个字");
        }
        return trimmed;
    }
}
