package com.aimcc.blog.service.impl;

import com.aimcc.blog.common.ErrorCode;
import com.aimcc.blog.config.PushImportProperties;
import com.aimcc.blog.dto.PushCharacterRequest;
import com.aimcc.blog.dto.PushCharacterVO;
import com.aimcc.blog.entity.PushCandidate;
import com.aimcc.blog.entity.PushCharacter;
import com.aimcc.blog.entity.PushCollection;
import com.aimcc.blog.exception.BizException;
import com.aimcc.blog.mapper.PushCandidateMapper;
import com.aimcc.blog.mapper.PushCharacterMapper;
import com.aimcc.blog.mapper.PushCollectionMapper;
import com.aimcc.blog.service.PushCharacterService;
import com.aimcc.blog.util.ThumbnailGenerator;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 角色管理业务实现：列表、增删改与顺序换一批
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushCharacterServiceImpl implements PushCharacterService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9_]{1,50}$");
    private static final int DEFAULT_FETCH_LIMIT = 30;
    private static final int MIN_FETCH_LIMIT = 1;
    private static final int MAX_FETCH_LIMIT = 50;
    private static final int DEFAULT_ROTATE_COUNT = 5;
    private static final int MAX_ROTATE_COUNT = 50;

    private final PushCharacterMapper pushCharacterMapper;
    private final PushCandidateMapper pushCandidateMapper;
    private final PushCollectionMapper pushCollectionMapper;
    private final PushImportProperties pushImportProperties;

    @Override
    public List<PushCharacterVO> listCharacters() {
        return loadSortedCharacters().stream()
                .map(this::toCharacterVO)
                .toList();
    }

    @Override
    public List<PushCharacterVO> listEnabledCharacters() {
        LambdaQueryWrapper<PushCharacter> wrapper = new LambdaQueryWrapper<PushCharacter>()
                .eq(PushCharacter::getEnabled, 1)
                .orderByAsc(PushCharacter::getSort)
                .orderByAsc(PushCharacter::getId);
        return pushCharacterMapper.selectList(wrapper).stream()
                .map(this::toCharacterVO)
                .toList();
    }

    @Override
    public Map<Long, PushCharacter> loadCharacterById() {
        return pushCharacterMapper.selectList(null).stream()
                .collect(Collectors.toMap(PushCharacter::getId, Function.identity()));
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
        // 代号是图包识别角色用的，新增后不允许再改
        applyCharacterFields(existing, request);
        try {
            pushCharacterMapper.updateById(existing);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "搜索标签已存在");
        }
    }

    @Override
    @Transactional
    public void deleteCharacter(Long id) {
        if (pushCharacterMapper.selectById(id) == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "角色不存在");
        }

        long collectionCount = pushCollectionMapper.selectCount(
                new LambdaQueryWrapper<PushCollection>().eq(PushCollection::getCharacterId, id));
        if (collectionCount > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "该角色还有 " + collectionCount + " 张收藏图，请先删除收藏或改为停用");
        }

        LambdaQueryWrapper<PushCandidate> candidateQuery =
                new LambdaQueryWrapper<PushCandidate>().eq(PushCandidate::getCharacterId, id);
        List<PushCandidate> candidates = pushCandidateMapper.selectList(candidateQuery);
        pushCandidateMapper.delete(candidateQuery);
        pushCharacterMapper.deleteById(id);

        Path rootDir = Path.of(pushImportProperties.getImageDir());
        for (PushCandidate candidate : candidates) {
            if (Integer.valueOf(PushCandidate.STATUS_PENDING).equals(candidate.getStatus())) {
                Path imageFile = rootDir.resolve(candidate.getImagePath());
                try {
                    Files.deleteIfExists(imageFile);
                } catch (IOException e) {
                    log.warn("删除角色时清理候选图文件失败：{}", imageFile, e);
                }
                ThumbnailGenerator.deleteQuietly(rootDir, candidate.getImagePath());
            }
        }
    }

    @Override
    @Transactional
    public List<PushCharacterVO> rotateEnabledCharacters(Integer count) {
        int batchCount = count != null ? count : DEFAULT_ROTATE_COUNT;
        if (batchCount < 1 || batchCount > MAX_ROTATE_COUNT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "每批切换数量必须在 1~" + MAX_ROTATE_COUNT + " 之间");
        }

        List<PushCharacter> characters = loadSortedCharacters();
        if (characters.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "还没有可切换的角色");
        }

        int total = characters.size();
        int lastEnabledIndex = -1;
        for (int i = 0; i < total; i++) {
            if (Integer.valueOf(1).equals(characters.get(i).getEnabled())) {
                lastEnabledIndex = i;
            }
        }

        int startIndex = lastEnabledIndex >= 0 ? (lastEnabledIndex + 1) % total : 0;
        int actualCount = Math.min(batchCount, total);

        Set<Long> nextEnabledIds = new HashSet<>();
        List<PushCharacterVO> rotatedList = new ArrayList<>();
        for (int i = 0; i < actualCount; i++) {
            PushCharacter target = characters.get((startIndex + i) % total);
            nextEnabledIds.add(target.getId());
            PushCharacterVO vo = toCharacterVO(target);
            vo.setEnabled(1);
            rotatedList.add(vo);
        }

        for (PushCharacter character : characters) {
            int targetEnabled = nextEnabledIds.contains(character.getId()) ? 1 : 0;
            if (!Integer.valueOf(targetEnabled).equals(character.getEnabled())) {
                character.setEnabled(targetEnabled);
                pushCharacterMapper.updateById(character);
            }
        }
        return rotatedList;
    }

    private PushCharacterVO toCharacterVO(PushCharacter character) {
        PushCharacterVO vo = new PushCharacterVO();
        vo.setId(character.getId());
        vo.setCode(character.getCode());
        vo.setName(character.getName());
        vo.setSeries(character.getSeries());
        vo.setSearchTag(character.getSearchTag());
        vo.setSort(character.getSort());
        vo.setFetchLimit(character.getFetchLimit() != null ? character.getFetchLimit() : DEFAULT_FETCH_LIMIT);
        vo.setEnabled(character.getEnabled());
        return vo;
    }

    private void checkCharacterRequest(PushCharacterRequest request, boolean isNew) {
        if (isNew && (request.getCode() == null || !CODE_PATTERN.matcher(request.getCode().trim()).matches())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "角色代号只能是 1~50 位小写字母、数字或下划线");
        }
        if (request.getName() == null || request.getName().isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "角色名不能为空");
        }
        if (request.getSearchTag() == null || request.getSearchTag().isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "搜索标签不能为空");
        }
        Integer fetchLimit = request.getFetchLimit();
        if (fetchLimit != null && (fetchLimit < MIN_FETCH_LIMIT || fetchLimit > MAX_FETCH_LIMIT)) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "每次抓取张数必须在 " + MIN_FETCH_LIMIT + "~" + MAX_FETCH_LIMIT + " 之间");
        }
    }

    private void applyCharacterFields(PushCharacter character, PushCharacterRequest request) {
        character.setName(request.getName().trim());
        character.setSearchTag(request.getSearchTag().trim());
        character.setSeries(request.getSeries() != null ? request.getSeries().trim() : null);
        character.setSort(request.getSort() != null ? request.getSort() : 0);
        character.setFetchLimit(request.getFetchLimit() != null ? request.getFetchLimit() : DEFAULT_FETCH_LIMIT);
        character.setEnabled(request.getEnabled() != null ? request.getEnabled() : 1);
    }

    private List<PushCharacter> loadSortedCharacters() {
        LambdaQueryWrapper<PushCharacter> wrapper = new LambdaQueryWrapper<PushCharacter>()
                .orderByAsc(PushCharacter::getSort)
                .orderByAsc(PushCharacter::getId);
        return pushCharacterMapper.selectList(wrapper);
    }
}
