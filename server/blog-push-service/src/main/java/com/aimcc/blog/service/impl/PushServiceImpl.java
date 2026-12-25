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
import com.aimcc.blog.util.ImageSize;
import com.aimcc.blog.util.ImageSizeReader;
import com.aimcc.blog.util.ThumbnailGenerator;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 角色图推送的业务实现。
 *
 * 注意：收藏、上传、删除都要动 B 机上的图片文件，所以这些接口的请求由网关固定转发到 B 机的 admin。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushServiceImpl implements PushService {

    /** 收藏图在图片根目录下的子目录 */
    private static final String COLLECTION_DIR = "collection";

    /** 一次上传最多几张：手机端一次拍/选太多容易超时，10 张够用 */
    private static final int MAX_UPLOAD_FILES = 10;

    /** 上传图的文件名前缀时间部分：20261214153012 */
    private static final DateTimeFormatter UPLOAD_NAME_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /** 标题列是 varchar(255)，超长直接截断 */
    private static final int MAX_TITLE_LENGTH = 255;

    private static final String PIXIV_WORK_URL = "https://www.pixiv.net/artworks/";

    /** 角色代号只允许小写字母、数字、下划线，和图包里的写法保持一致 */
    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9_]{1,50}$");

    private static final int MAX_NOTE_LENGTH = 500;

    /** 角色每次抓取张数的默认值与允许范围 */
    private static final int DEFAULT_FETCH_LIMIT = 30;
    private static final int MIN_FETCH_LIMIT = 1;
    private static final int MAX_FETCH_LIMIT = 50;

    /** 换一批角色时每批默认数量与上限 */
    private static final int DEFAULT_ROTATE_COUNT = 5;
    private static final int MAX_ROTATE_COUNT = 50;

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
    public Page<PushCandidateVO> listCandidates(LocalDate date, int page, int size) {
        LocalDate pushDate = date;
        if (pushDate == null) {
            pushDate = LocalDate.now(ZONE);
        }
        LambdaQueryWrapper<PushCandidate> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PushCandidate::getPushDate, pushDate);
        wrapper.eq(PushCandidate::getStatus, PushCandidate.STATUS_PENDING);
        List<PushCandidate> candidates = new ArrayList<>(pushCandidateMapper.selectList(wrapper));

        // 同一天有好几批时，最新的批排在最前（3 → 2 → 1），批内仍按 id 升序
        candidates.sort(Comparator.comparing((PushCandidate candidate) -> batchOf(candidate.getImagePath()))
                .reversed()
                .thenComparing(PushCandidate::getId));

        // 排序依赖图片路径里的批次，没法直接下推 SQL，当天数据量也不大，先在内存里分页
        int total = candidates.size();
        int safePage = Math.max(page, 1);
        int safeSize = Math.max(size, 1);
        int fromIndex = Math.min((safePage - 1) * safeSize, total);
        int toIndex = Math.min(fromIndex + safeSize, total);
        List<PushCandidate> pageCandidates = candidates.subList(fromIndex, toIndex);

        Map<Long, PushCharacter> characterById = loadCharacterById();

        List<PushCandidateVO> voList = new ArrayList<>();
        for (PushCandidate candidate : pageCandidates) {
            PushCharacter character = characterById.get(candidate.getCharacterId());
            voList.add(toCandidateVO(candidate, character));
        }

        Page<PushCandidateVO> result = new Page<>(safePage, safeSize, total);
        result.setRecords(voList);
        return result;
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

        // 第一步：把图片文件从候选目录挪到收藏目录（缩略图同步挪动）
        String collectionPath = moveImageToCollection(candidate);
        Path rootDir = Path.of(pushImportProperties.getImageDir());
        ThumbnailGenerator.moveQuietly(rootDir, candidate.getImagePath(), collectionPath);

        // 第二步：写收藏记录，并把候选图标记为已收藏。两步在同一个事务里，要么都成功要么都不写
        PushCollection collection = new PushCollection();
        collection.setCharacterId(candidate.getCharacterId());
        collection.setPixivId(candidate.getPixivId());
        collection.setTitle(candidate.getTitle());
        collection.setArtistName(candidate.getArtistName());
        collection.setImagePath(collectionPath);
        // 收藏只是移动文件，宽高直接从候选记录带过来，不用再读一次文件头
        collection.setWidth(candidate.getWidth());
        collection.setHeight(candidate.getHeight());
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
    @Transactional
    public List<PushCollectionVO> uploadCollections(Long characterId, List<MultipartFile> files) {
        if (characterId == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请先选择角色");
        }
        PushCharacter character = pushCharacterMapper.selectById(characterId);
        if (character == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "角色不存在");
        }
        if (files == null || files.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择要上传的图片");
        }
        if (files.size() > MAX_UPLOAD_FILES) {
            throw new BizException(ErrorCode.BAD_REQUEST, "一次最多上传 " + MAX_UPLOAD_FILES + " 张");
        }

        Path imageDir = Path.of(pushImportProperties.getImageDir()).resolve(COLLECTION_DIR);
        // 已经落盘的文件：任何一步失败都要删掉，避免留下没有记录的孤儿文件
        List<Path> writtenFiles = new ArrayList<>();
        try {
            List<PushCollection> pending = new ArrayList<>();
            for (MultipartFile file : files) {
                pending.add(saveUploadFile(file, imageDir, characterId, writtenFiles));
            }

            List<PushCollectionVO> voList = new ArrayList<>();
            for (PushCollection collection : pending) {
                pushCollectionMapper.insert(collection);
                voList.add(toCollectionVO(collection, character));
            }
            return voList;
        } catch (RuntimeException e) {
            deleteQuietly(writtenFiles);
            throw e;
        }
    }

    @Override
    @Transactional
    public void deleteCollection(Long id) {
        PushCollection collection = pushCollectionMapper.selectById(id);
        if (collection == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "收藏记录不存在");
        }
        pushCollectionMapper.deleteById(id);
        // 先删记录再删文件：文件删失败只是留下一个孤儿文件，记录还在的话反而更糟
        Path rootDir = Path.of(pushImportProperties.getImageDir());
        Path file = rootDir.resolve(collection.getImagePath());
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("收藏记录已删除，但图片文件删不掉: {}", file, e);
        }
        ThumbnailGenerator.deleteQuietly(rootDir, collection.getImagePath());
    }

    /**
     * 校验并落盘一张上传的图片，返回还没入库的收藏记录
     */
    private PushCollection saveUploadFile(MultipartFile file, Path imageDir, Long characterId, List<Path> writtenFiles) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "有图片是空文件");
        }

        String originalName = originalNameOf(file);

        // 只看文件头判断真实类型：后缀是客户端随手写的（网页存图、截图改名都会带错），不参与判断
        String actualExt = detectImageExtension(file);
        if (actualExt == null) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "「" + originalName + "」不是支持的图片，请转成 JPG、PNG、WebP 或 GIF 再传");
        }

        // 文件名不带来源标记：和 pixiv 收藏的图放同一个目录、用同一种「编号.扩展名」的写法
        String fileName = LocalDateTime.now(ZONE).format(UPLOAD_NAME_TIME) + "-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + "." + actualExt;
        Path target = imageDir.resolve(fileName);
        try {
            Files.createDirectories(imageDir);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "图片保存失败，上传没有完成");
        }
        writtenFiles.add(target);

        PushCollection collection = new PushCollection();
        collection.setCharacterId(characterId);
        collection.setPixivId(null);
        collection.setTitle(titleOf(originalName));
        collection.setArtistName(null);
        collection.setImagePath(COLLECTION_DIR + "/" + fileName);
        Path thumbFile = ThumbnailGenerator.generateQuietly(
                Path.of(pushImportProperties.getImageDir()), collection.getImagePath());
        if (thumbFile != null) {
            writtenFiles.add(thumbFile);
        }
        // 上传图同样在落盘后读文件头；读不到就留空，不影响上传结果
        ImageSize imageSize = ImageSizeReader.read(target).orElse(null);
        if (imageSize != null) {
            collection.setWidth(imageSize.getWidth());
            collection.setHeight(imageSize.getHeight());
        }
        collection.setNote(null);
        collection.setCollectedAt(LocalDateTime.now(ZONE));
        return collection;
    }

    /**
     * 读文件头判断真实图片类型，返回规范扩展名；不是支持的图片返回 null
     */
    private String detectImageExtension(MultipartFile file) {
        byte[] head = new byte[12];
        int read;
        try (InputStream in = file.getInputStream()) {
            read = in.readNBytes(head, 0, head.length);
        } catch (IOException e) {
            return null;
        }
        if (read >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        if (read >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G'
                && (head[4] & 0xFF) == 0x0D && (head[5] & 0xFF) == 0x0A && (head[6] & 0xFF) == 0x1A && (head[7] & 0xFF) == 0x0A) {
            return "png";
        }
        if (read >= 6 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8'
                && (head[4] == '7' || head[4] == '9') && head[5] == 'a') {
            return "gif";
        }
        if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return "webp";
        }
        return null;
    }

    /**
     * 原始文件名只取最后一段，去掉路径和空白，防止带上目录穿越的内容
     */
    private String originalNameOf(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank()) {
            return "未命名";
        }
        // 有的浏览器会带完整的 Windows 路径
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return name.trim();
    }

    /**
     * 标题存原文件名去掉扩展名；超长截断，不报错
     */
    private String titleOf(String originalName) {
        int dotIndex = originalName.lastIndexOf('.');
        String title = dotIndex > 0 ? originalName.substring(0, dotIndex) : originalName;
        title = title.trim();
        if (title.isEmpty()) {
            return "未命名";
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            return title.substring(0, MAX_TITLE_LENGTH);
        }
        return title;
    }

    /** 回滚时删掉已经写下的文件；删不掉只能记日志，不能盖住原始异常 */
    private void deleteQuietly(List<Path> paths) {
        for (Path path : paths) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                log.warn("上传失败后清理图片文件失败: {}", path, e);
            }
        }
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

    @Override
    @Transactional
    public void deleteCharacter(Long id) {
        PushCharacter existing = pushCharacterMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "角色不存在");
        }

        LambdaQueryWrapper<PushCollection> collectionQuery = new LambdaQueryWrapper<>();
        collectionQuery.eq(PushCollection::getCharacterId, id);
        long collectionCount = pushCollectionMapper.selectCount(collectionQuery);
        if (collectionCount > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "该角色还有 " + collectionCount + " 张收藏图，请先删除收藏或改为停用");
        }

        LambdaQueryWrapper<PushCandidate> candidateQuery = new LambdaQueryWrapper<>();
        candidateQuery.eq(PushCandidate::getCharacterId, id);
        List<PushCandidate> candidates = pushCandidateMapper.selectList(candidateQuery);

        pushCandidateMapper.delete(candidateQuery);
        pushCharacterMapper.deleteById(id);

        Path rootDir = Path.of(pushImportProperties.getImageDir());
        for (PushCandidate candidate : candidates) {
            if (candidate.getStatus() != null && candidate.getStatus() == PushCandidate.STATUS_PENDING) {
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
        int batchCount = DEFAULT_ROTATE_COUNT;
        if (count != null) {
            if (count < 1 || count > MAX_ROTATE_COUNT) {
                throw new BizException(ErrorCode.BAD_REQUEST,
                        "每批切换数量必须在 1~" + MAX_ROTATE_COUNT + " 之间");
            }
            batchCount = count;
        }

        List<PushCharacter> characters = loadSortedCharacters();
        if (characters.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "还没有可切换的角色");
        }

        int total = characters.size();
        int lastEnabledIndex = -1;
        for (int i = 0; i < total; i++) {
            Integer enabled = characters.get(i).getEnabled();
            if (enabled != null && enabled == 1) {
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
            Integer currentEnabled = character.getEnabled();
            if (currentEnabled == null || currentEnabled != targetEnabled) {
                character.setEnabled(targetEnabled);
                pushCharacterMapper.updateById(character);
            }
        }
        return rotatedList;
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
        Path imageDir = Path.of(pushImportProperties.getImageDir());
        vo.setImageUrl(PushImageConfig.IMAGE_URL_PREFIX + candidate.getImagePath());
        vo.setThumbUrl(ThumbnailGenerator.resolveThumbUrl(imageDir, candidate.getImagePath()));
        vo.setWidth(candidate.getWidth());
        vo.setHeight(candidate.getHeight());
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
        Path imageDir = Path.of(pushImportProperties.getImageDir());
        vo.setImageUrl(PushImageConfig.IMAGE_URL_PREFIX + collection.getImagePath());
        vo.setThumbUrl(ThumbnailGenerator.resolveThumbUrl(imageDir, collection.getImagePath()));
        vo.setWidth(collection.getWidth());
        vo.setHeight(collection.getHeight());
        // 自己上传的图没有 pixiv 编号，拼出来会是 /artworks/null，所以只在有编号时给页面地址
        if (collection.getPixivId() != null) {
            vo.setPageUrl(PIXIV_WORK_URL + collection.getPixivId());
        }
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
        Integer fetchLimit = character.getFetchLimit();
        if (fetchLimit == null) {
            fetchLimit = DEFAULT_FETCH_LIMIT;
        }
        vo.setFetchLimit(fetchLimit);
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
        Integer fetchLimit = request.getFetchLimit();
        if (fetchLimit != null && (fetchLimit < MIN_FETCH_LIMIT || fetchLimit > MAX_FETCH_LIMIT)) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "每次抓取张数必须在 " + MIN_FETCH_LIMIT + "~" + MAX_FETCH_LIMIT + " 之间");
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
        int fetchLimit = DEFAULT_FETCH_LIMIT;
        if (request.getFetchLimit() != null) {
            fetchLimit = request.getFetchLimit();
        }
        character.setFetchLimit(fetchLimit);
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
