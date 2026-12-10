package com.aimcc.blog.service.impl;

import com.aimcc.blog.common.ErrorCode;
import com.aimcc.blog.config.PushImageConfig;
import com.aimcc.blog.config.PushImportProperties;
import com.aimcc.blog.dto.PushCandidateVO;
import com.aimcc.blog.dto.PushCharacterRequest;
import com.aimcc.blog.dto.PushCharacterVO;
import com.aimcc.blog.dto.PushCollectionVO;
import com.aimcc.blog.dto.PushedCheckRequest;
import com.aimcc.blog.dto.PushedCheckVO;
import com.aimcc.blog.entity.PushCandidate;
import com.aimcc.blog.entity.PushCharacter;
import com.aimcc.blog.entity.PushCollection;
import com.aimcc.blog.exception.BizException;
import com.aimcc.blog.mapper.PushCandidateMapper;
import com.aimcc.blog.mapper.PushCharacterMapper;
import com.aimcc.blog.mapper.PushCollectionMapper;
import com.aimcc.blog.service.PushService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 角色图推送的业务实现。
 *
 * 注意：收藏要移动 B 机上的图片文件，所以这些接口的请求由网关固定转发到 B 机的 admin。
 */
@Service
@RequiredArgsConstructor
public class PushServiceImpl implements PushService {

    /** 收藏图在图片根目录下的子目录 */
    private static final String COLLECTION_DIR = "collection";

    private static final String PIXIV_WORK_URL = "https://www.pixiv.net/artworks/";

    /** 角色代号只允许小写字母、数字、下划线，和图包里的写法保持一致 */
    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9_]{1,50}$");

    private static final int MAX_NOTE_LENGTH = 500;

    /** 每次请求允许检查的最大编号数，限制免登录接口的查询规模 */
    private static final int MAX_PIXIV_IDS_PER_REQUEST = 2000;

    /** 单条 SQL 的 IN 查询最多包含的编号数 */
    private static final int PIXIV_QUERY_BATCH_SIZE = 2000;

    private static final Pattern PIXIV_ID_PATTERN = Pattern.compile("^[0-9]+$");

    /** 日期按北京时间算，容器里的系统时间是 UTC */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final PushCandidateMapper pushCandidateMapper;

    private final PushCollectionMapper pushCollectionMapper;

    private final PushCharacterMapper pushCharacterMapper;

    private final PushImportProperties pushImportProperties;

    @Override
    public List<PushCandidateVO> listCandidates(LocalDate date) {
        LocalDate pushDate = date;
        if (pushDate == null) {
            pushDate = LocalDate.now(ZONE);
        }
        LambdaQueryWrapper<PushCandidate> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PushCandidate::getPushDate, pushDate);
        wrapper.eq(PushCandidate::getStatus, PushCandidate.STATUS_PENDING);
        wrapper.orderByAsc(PushCandidate::getId);
        List<PushCandidate> candidates = pushCandidateMapper.selectList(wrapper);

        Map<Long, PushCharacter> characterById = loadCharacterById();

        // 同一天有几批，按 id 排已经是「早上的批在前、晚上的批在后」
        List<PushCandidateVO> voList = new ArrayList<>();
        for (PushCandidate candidate : candidates) {
            PushCharacter character = characterById.get(candidate.getCharacterId());
            voList.add(toCandidateVO(candidate, character));
        }
        return voList;
    }

    @Override
    public PushedCheckVO checkPushed(PushedCheckRequest request) {
        PushedCheckVO result = new PushedCheckVO();
        result.setChecked(0);
        result.setPushed(0);
        result.setUnpushed(new ArrayList<>());

        if (request == null || request.getPixivIds() == null || request.getPixivIds().isEmpty()) {
            return result;
        }
        if (request.getPixivIds().size() > MAX_PIXIV_IDS_PER_REQUEST) {
            throw new BizException(ErrorCode.BAD_REQUEST, "pixivIds 单次最多 " + MAX_PIXIV_IDS_PER_REQUEST + " 个");
        }

        // 使用 LinkedHashMap 去重并保留原始顺序；数据库查询按 BIGINT 编号进行。
        Map<Long, String> uniquePixivIds = new LinkedHashMap<>();
        for (String pixivIdText : request.getPixivIds()) {
            if (pixivIdText == null || !PIXIV_ID_PATTERN.matcher(pixivIdText).matches()) {
                continue;
            }
            try {
                long pixivId = Long.parseLong(pixivIdText);
                if (pixivId > 0) {
                    uniquePixivIds.putIfAbsent(pixivId, String.valueOf(pixivId));
                }
            } catch (NumberFormatException ignored) {
                // 超出 BIGINT 范围的数字也视为无效编号，跳过。
            }
        }

        if (uniquePixivIds.isEmpty()) {
            return result;
        }

        List<Long> allPixivIds = new ArrayList<>(uniquePixivIds.keySet());
        Set<Long> pushedIds = new HashSet<>();
        for (int start = 0; start < allPixivIds.size(); start += PIXIV_QUERY_BATCH_SIZE) {
            int end = Math.min(start + PIXIV_QUERY_BATCH_SIZE, allPixivIds.size());
            List<Long> batchIds = allPixivIds.subList(start, end);

            LambdaQueryWrapper<PushCandidate> wrapper = new LambdaQueryWrapper<>();
            wrapper.select(PushCandidate::getPixivId);
            wrapper.in(PushCandidate::getPixivId, batchIds);
            List<PushCandidate> existingCandidates = pushCandidateMapper.selectList(wrapper);
            for (PushCandidate candidate : existingCandidates) {
                pushedIds.add(candidate.getPixivId());
            }
        }

        List<String> unpushedIds = new ArrayList<>();
        for (Map.Entry<Long, String> entry : uniquePixivIds.entrySet()) {
            if (!pushedIds.contains(entry.getKey())) {
                unpushedIds.add(entry.getValue());
            }
        }
        result.setChecked(uniquePixivIds.size());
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

        String trimmedNote = normalizeNote(note);

        // 第一步：把图片文件从候选目录挪到收藏目录。文件操作没法回滚，所以放在数据库写入之前
        String collectionPath = moveImageToCollection(candidate);

        // 第二步：写收藏记录，并把候选图标记为已收藏。两步在同一个事务里，要么都成功要么都不写
        PushCollection collection = new PushCollection();
        collection.setCandidateId(candidate.getId());
        collection.setCharacterId(candidate.getCharacterId());
        collection.setPixivId(candidate.getPixivId());
        collection.setTitle(candidate.getTitle());
        collection.setArtistName(candidate.getArtistName());
        collection.setImagePath(collectionPath);
        collection.setNote(trimmedNote);
        collection.setCollectedAt(LocalDateTime.now(ZONE));
        pushCollectionMapper.insert(collection);

        candidate.setStatus(PushCandidate.STATUS_COLLECTED);
        pushCandidateMapper.updateById(candidate);
        return collection.getId();
    }

    @Override
    public Page<PushCollectionVO> listCollections(Long characterId, int page, int size) {
        LambdaQueryWrapper<PushCollection> wrapper = new LambdaQueryWrapper<>();
        if (characterId != null) {
            wrapper.eq(PushCollection::getCharacterId, characterId);
        }
        wrapper.orderByDesc(PushCollection::getCollectedAt);
        wrapper.orderByDesc(PushCollection::getId);
        Page<PushCollection> collectionPage = pushCollectionMapper.selectPage(new Page<>(page, size), wrapper);

        Map<Long, PushCharacter> characterById = loadCharacterById();

        List<PushCollectionVO> voRecords = new ArrayList<>();
        for (PushCollection collection : collectionPage.getRecords()) {
            PushCharacter character = characterById.get(collection.getCharacterId());
            voRecords.add(toCollectionVO(collection, character));
        }
        Page<PushCollectionVO> voPage = new Page<>(collectionPage.getCurrent(), collectionPage.getSize(), collectionPage.getTotal());
        voPage.setRecords(voRecords);
        return voPage;
    }

    @Override
    public List<PushCharacterVO> listCharacters() {
        List<PushCharacter> characters = loadSortedCharacters();
        List<PushCharacterVO> voList = new ArrayList<>();
        for (PushCharacter character : characters) {
            voList.add(toCharacterVO(character));
        }
        return voList;
    }

    @Override
    public List<PushCharacterVO> listEnabledCharacters() {
        LambdaQueryWrapper<PushCharacter> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PushCharacter::getEnabled, 1);
        wrapper.orderByAsc(PushCharacter::getSort);
        wrapper.orderByAsc(PushCharacter::getId);
        List<PushCharacter> characters = pushCharacterMapper.selectList(wrapper);
        List<PushCharacterVO> voList = new ArrayList<>();
        for (PushCharacter character : characters) {
            voList.add(toCharacterVO(character));
        }
        return voList;
    }

    @Override
    public Long addCharacter(PushCharacterRequest request) {
        checkCharacterRequest(request, true);

        PushCharacter character = new PushCharacter();
        character.setCode(request.getCode().trim());
        applyCharacterFields(character, request);
        try {
            pushCharacterMapper.insert(character);
        } catch (DuplicateKeyException e) {
            // 角色代号、搜索标签在数据库里都是唯一的
            throw new BizException(ErrorCode.BAD_REQUEST, "角色代号或搜索标签已存在");
        }
        return character.getId();
    }

    @Override
    public void updateCharacter(Long id, PushCharacterRequest request) {
        PushCharacter existing = pushCharacterMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "角色不存在");
        }
        checkCharacterRequest(request, false);

        // 代号是图包识别角色用的，新增后不允许再改，所以这里不处理它
        applyCharacterFields(existing, request);
        try {
            pushCharacterMapper.updateById(existing);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "搜索标签已存在");
        }
    }

    /**
     * 把图片从候选目录挪到收藏目录，返回收藏后的相对路径。
     * 文件名统一用「作品编号.扩展名」，同一张作品只会收藏一次，不会重名
     */
    private String moveImageToCollection(PushCandidate candidate) {
        Path imageDir = Path.of(pushImportProperties.getImageDir());
        Path source = imageDir.resolve(candidate.getImagePath());
        if (!Files.exists(source)) {
            // 正常不会发生：候选图过期时会同时删除文件并标记状态。真遇到了说明数据不一致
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
        vo.setPageUrl(PIXIV_WORK_URL + candidate.getPixivId());
        vo.setPushDate(candidate.getPushDate());
        return vo;
    }

    private PushCollectionVO toCollectionVO(PushCollection collection, PushCharacter character) {
        PushCollectionVO vo = new PushCollectionVO();
        vo.setId(collection.getId());
        vo.setCharacterId(collection.getCharacterId());
        if (character != null) {
            vo.setCharacterName(character.getName());
            vo.setSeries(character.getSeries());
        }
        vo.setPixivId(collection.getPixivId());
        vo.setTitle(collection.getTitle());
        vo.setArtistName(collection.getArtistName());
        vo.setImageUrl(PushImageConfig.IMAGE_URL_PREFIX + collection.getImagePath());
        vo.setPageUrl(PIXIV_WORK_URL + collection.getPixivId());
        vo.setNote(collection.getNote());
        vo.setCollectedAt(collection.getCollectedAt());
        return vo;
    }

    private PushCharacterVO toCharacterVO(PushCharacter character) {
        PushCharacterVO vo = new PushCharacterVO();
        vo.setId(character.getId());
        vo.setCode(character.getCode());
        vo.setName(character.getName());
        vo.setSeries(character.getSeries());
        vo.setSearchTag(character.getSearchTag());
        vo.setSort(character.getSort());
        vo.setEnabled(character.getEnabled());
        return vo;
    }

    /**
     * 候选图的相对路径形如 candidate/20261209-3/152972148.jpg，第二段就是批次
     */
    private String batchOf(String imagePath) {
        String[] parts = imagePath.split("/");
        if (parts.length >= 3) {
            return parts[1];
        }
        return "";
    }

    private String extensionOf(String imagePath) {
        int dotIndex = imagePath.lastIndexOf('.');
        if (dotIndex < 0) {
            return "";
        }
        return imagePath.substring(dotIndex + 1);
    }

    /**
     * 备注去掉首尾空格；全是空格当作没写。超长的直接拒绝，不悄悄截断
     */
    private String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String trimmed = note.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_NOTE_LENGTH) {
            throw new BizException(ErrorCode.BAD_REQUEST, "备注最多 " + MAX_NOTE_LENGTH + " 个字");
        }
        return trimmed;
    }

    /**
     * 新增时三项必填：代号、角色名、搜索标签。修改时代号不参与
     */
    private void checkCharacterRequest(PushCharacterRequest request, boolean isNew) {
        if (isNew) {
            if (request.getCode() == null || !CODE_PATTERN.matcher(request.getCode().trim()).matches()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "角色代号只能是 1~50 位小写字母、数字或下划线");
            }
        }
        if (isBlank(request.getName())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "角色名不能为空");
        }
        if (isBlank(request.getSearchTag())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "搜索标签不能为空");
        }
    }

    private void applyCharacterFields(PushCharacter character, PushCharacterRequest request) {
        character.setName(request.getName().trim());
        character.setSearchTag(request.getSearchTag().trim());
        character.setSeries(request.getSeries());
        if (character.getSeries() != null) {
            character.setSeries(character.getSeries().trim());
        }
        int sort = 0;
        if (request.getSort() != null) {
            sort = request.getSort();
        }
        character.setSort(sort);
        int enabled = 1;
        if (request.getEnabled() != null) {
            enabled = request.getEnabled();
        }
        character.setEnabled(enabled);
    }

    private boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }

    /**
     * 全部角色按排序号从小到大返回
     */
    private List<PushCharacter> loadSortedCharacters() {
        LambdaQueryWrapper<PushCharacter> wrapper = new LambdaQueryWrapper<>();
        wrapper.orderByAsc(PushCharacter::getSort);
        wrapper.orderByAsc(PushCharacter::getId);
        return pushCharacterMapper.selectList(wrapper);
    }

    /**
     * 把角色整理成「角色 id → 角色」的对照表，组装返回数据时按 id 查名字
     */
    private Map<Long, PushCharacter> loadCharacterById() {
        Map<Long, PushCharacter> characterById = new HashMap<>();
        List<PushCharacter> characters = pushCharacterMapper.selectList(null);
        for (PushCharacter character : characters) {
            characterById.put(character.getId(), character);
        }
        return characterById;
    }
}
