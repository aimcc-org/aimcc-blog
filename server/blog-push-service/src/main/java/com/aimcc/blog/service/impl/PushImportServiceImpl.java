package com.aimcc.blog.service.impl;

import com.aimcc.blog.common.ErrorCode;
import com.aimcc.blog.config.PushImportProperties;
import com.aimcc.blog.entity.PushBatch;
import com.aimcc.blog.entity.PushCandidate;
import com.aimcc.blog.entity.PushCharacter;
import com.aimcc.blog.exception.BizException;
import com.aimcc.blog.mapper.PushBatchMapper;
import com.aimcc.blog.mapper.PushCandidateMapper;
import com.aimcc.blog.mapper.PushCharacterMapper;
import com.aimcc.blog.service.PushImportService;
import com.aimcc.blog.util.ImageSize;
import com.aimcc.blog.util.ImageSizeReader;
import com.aimcc.blog.util.ThumbnailGenerator;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 候选图直传导入与过期清理实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushImportServiceImpl implements PushImportService {

    /** 批次名格式：chars-日期-当天第几批，例如 chars-20261222-1 */
    private static final Pattern RELEASE_TAG_PATTERN = Pattern.compile("^chars-(\\d{8})-(\\d+)$");

    private static final String MANIFEST_NAME = "manifest.json";

    private static final String CANDIDATE_DIR = "candidate";

    private static final DateTimeFormatter TAG_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final PushBatchMapper pushBatchMapper;

    private final PushCandidateMapper pushCandidateMapper;

    private final PushCharacterMapper pushCharacterMapper;

    private final PushImportProperties properties;

    private final ObjectMapper objectMapper;

    @Override
    public int importUploadedBatch(String releaseTag, MultipartFile file) {
        if (releaseTag == null || !RELEASE_TAG_PATTERN.matcher(releaseTag).matches()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "批次名格式不正确，应为 chars-YYYYMMDD-N");
        }
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图包文件不能为空");
        }

        Path zipFile = null;
        Path unzipDir = null;
        try {
            zipFile = Files.createTempFile("aimcc-push-", ".zip");
            unzipDir = Files.createTempDirectory("aimcc-push-");
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, zipFile, StandardCopyOption.REPLACE_EXISTING);
            }
            int imageCount = importZipFile(releaseTag, zipFile, unzipDir);
            log.info("直传图包 {} 入库完成，新登记候选图 {} 张", releaseTag, imageCount);
            return imageCount;
        } catch (BizException e) {
            throw e;
        } catch (IOException e) {
            log.error("直传图包 {} 处理失败", releaseTag, e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "图包解压或入库失败");
        } finally {
            if (unzipDir != null) {
                deleteRecursively(unzipDir);
            }
            if (zipFile != null) {
                try {
                    Files.deleteIfExists(zipFile);
                } catch (IOException e) {
                    log.warn("删除临时图包失败：{}", zipFile, e);
                }
            }
        }
    }

    @Override
    public void expireOldCandidates() {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate expireBefore = today.minusDays(properties.getCandidateTtlDays());

        LambdaQueryWrapper<PushCandidate> wrapper = new LambdaQueryWrapper<>();
        wrapper.lt(PushCandidate::getPushDate, expireBefore);
        wrapper.eq(PushCandidate::getStatus, PushCandidate.STATUS_PENDING);
        List<PushCandidate> expiredList = pushCandidateMapper.selectList(wrapper);

        Path imageDir = Path.of(properties.getImageDir());
        for (PushCandidate candidate : expiredList) {
            Path imageFile = imageDir.resolve(candidate.getImagePath());
            try {
                Files.deleteIfExists(imageFile);
            } catch (IOException e) {
                log.warn("过期候选图文件删除失败：{}", imageFile, e);
            }
            ThumbnailGenerator.deleteQuietly(imageDir, candidate.getImagePath());
            candidate.setStatus(PushCandidate.STATUS_EXPIRED);
            pushCandidateMapper.updateById(candidate);
        }

        deleteEmptyBatchDirs(imageDir.resolve(CANDIDATE_DIR));
        deleteEmptyBatchDirs(imageDir.resolve(ThumbnailGenerator.THUMB_DIR).resolve(CANDIDATE_DIR));
        if (!expiredList.isEmpty()) {
            log.info("清理过期候选图 {} 张", expiredList.size());
        }
    }

    private int importZipFile(String releaseTag, Path zipFile, Path unzipDir) throws IOException {
        unzip(zipFile, unzipDir);

        Path manifestPath = unzipDir.resolve(MANIFEST_NAME);
        if (!Files.exists(manifestPath)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图包里缺少 " + MANIFEST_NAME);
        }
        JsonNode manifest = objectMapper.readTree(Files.readAllBytes(manifestPath));

        String batchName = releaseTag.substring("chars-".length());
        Path candidateDir = Path.of(properties.getImageDir(), CANDIDATE_DIR, batchName);
        Files.createDirectories(candidateDir);

        LocalDate pushDate = LocalDate.parse(batchName.substring(0, 8), TAG_DATE_FORMAT);
        Map<String, PushCharacter> characterByCode = loadCharacterByCode();
        Set<Long> existingPixivIds = loadExistingPixivIds(manifest);

        int imageCount = 0;
        for (JsonNode entry : manifest) {
            boolean saved = saveCandidate(entry, unzipDir, candidateDir, characterByCode,
                    existingPixivIds, pushDate);
            if (saved) {
                imageCount = imageCount + 1;
            }
        }

        recordBatch(releaseTag, imageCount);
        return imageCount;
    }

    /** 同一批次重复上传时累加计数，避免主键冲突 */
    private void recordBatch(String releaseTag, int imageCount) {
        LocalDateTime now = LocalDateTime.now(ZONE);
        PushBatch existing = pushBatchMapper.selectById(releaseTag);
        if (existing == null) {
            PushBatch batch = new PushBatch();
            batch.setReleaseTag(releaseTag);
            batch.setImageCount(imageCount);
            batch.setImportedAt(now);
            pushBatchMapper.insert(batch);
            return;
        }
        int previousCount = existing.getImageCount() == null ? 0 : existing.getImageCount();
        existing.setImageCount(previousCount + imageCount);
        existing.setImportedAt(now);
        pushBatchMapper.updateById(existing);
    }

    private void unzip(Path zipFile, Path unzipDir) throws IOException {
        byte[] buffer = new byte[8192];
        try (ZipInputStream zipIn = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zipIn.getNextEntry()) != null) {
                String entryName = entry.getName();
                if (entry.isDirectory() || !isSafeEntryName(entryName)) {
                    continue;
                }
                Path target = unzipDir.resolve(entryName);
                Files.createDirectories(target.getParent());
                try (OutputStream out = Files.newOutputStream(target)) {
                    int read;
                    while ((read = zipIn.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                    }
                }
            }
        }
    }

    private boolean isSafeEntryName(String entryName) {
        if (entryName.contains("..") || entryName.startsWith("/") || entryName.startsWith("\\")) {
            return false;
        }
        return entryName.indexOf(':') < 0;
    }

    private boolean saveCandidate(JsonNode entry, Path unzipDir, Path candidateDir,
                                  Map<String, PushCharacter> characterByCode, Set<Long> existingPixivIds,
                                  LocalDate pushDate) throws IOException {
        long pixivId = entry.path("pixiv_id").asLong(0);
        String characterCode = entry.path("character_id").asText("");
        PushCharacter character = characterByCode.get(characterCode);
        if (pixivId == 0 || character == null) {
            log.warn("候选图跳过：作品编号 {}，角色代号 {}", pixivId, characterCode);
            return false;
        }
        if (existingPixivIds.contains(pixivId)) {
            return false;
        }

        String sourceName = entry.path("file").asText("");
        Path source = unzipDir.resolve(sourceName);
        if (!Files.exists(source)) {
            log.warn("候选图跳过：图包里找不到文件 {}", sourceName);
            return false;
        }

        int dotIndex = sourceName.lastIndexOf('.');
        String extension = "";
        if (dotIndex >= 0) {
            extension = sourceName.substring(dotIndex + 1);
        }
        String fileName = pixivId + "." + extension;
        Path target = candidateDir.resolve(fileName);
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);

        PushCandidate candidate = new PushCandidate();
        candidate.setCharacterId(character.getId());
        candidate.setPixivId(pixivId);
        candidate.setTitle(entry.path("title").asText(""));
        candidate.setArtistName(entry.path("author").asText(""));
        candidate.setImagePath(CANDIDATE_DIR + "/" + candidateDir.getFileName() + "/" + fileName);
        ThumbnailGenerator.generateQuietly(Path.of(properties.getImageDir()), candidate.getImagePath());
        ImageSize imageSize = ImageSizeReader.read(target).orElse(null);
        if (imageSize != null) {
            candidate.setWidth(imageSize.getWidth());
            candidate.setHeight(imageSize.getHeight());
        }
        candidate.setPushDate(pushDate);
        candidate.setStatus(PushCandidate.STATUS_PENDING);
        pushCandidateMapper.insert(candidate);

        existingPixivIds.add(pixivId);
        return true;
    }

    private Map<String, PushCharacter> loadCharacterByCode() {
        Map<String, PushCharacter> characterByCode = new HashMap<>();
        List<PushCharacter> characters = pushCharacterMapper.selectList(null);
        for (PushCharacter character : characters) {
            characterByCode.put(character.getCode(), character);
        }
        return characterByCode;
    }

    private Set<Long> loadExistingPixivIds(JsonNode manifest) {
        List<Long> pixivIds = new ArrayList<>();
        for (JsonNode entry : manifest) {
            long pixivId = entry.path("pixiv_id").asLong(0);
            if (pixivId != 0) {
                pixivIds.add(pixivId);
            }
        }
        Set<Long> existingPixivIds = new HashSet<>();
        if (pixivIds.isEmpty()) {
            return existingPixivIds;
        }
        LambdaQueryWrapper<PushCandidate> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(PushCandidate::getPixivId, pixivIds);
        List<PushCandidate> existingList = pushCandidateMapper.selectList(wrapper);
        for (PushCandidate existing : existingList) {
            existingPixivIds.add(existing.getPixivId());
        }
        return existingPixivIds;
    }

    private void deleteEmptyBatchDirs(Path candidateRoot) {
        if (!Files.isDirectory(candidateRoot)) {
            return;
        }
        List<Path> batchDirs;
        try (Stream<Path> children = Files.list(candidateRoot)) {
            batchDirs = children.toList();
        } catch (IOException e) {
            log.warn("读取候选图目录失败：{}", candidateRoot, e);
            return;
        }
        for (Path batchDir : batchDirs) {
            if (!Files.isDirectory(batchDir)) {
                continue;
            }
            try (Stream<Path> files = Files.list(batchDir)) {
                if (files.findAny().isEmpty()) {
                    Files.deleteIfExists(batchDir);
                }
            } catch (IOException e) {
                log.warn("清理空的候选图目录失败：{}", batchDir, e);
            }
        }
    }

    private void deleteRecursively(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        List<Path> paths;
        try (Stream<Path> stream = Files.walk(dir)) {
            paths = stream.sorted(Comparator.reverseOrder()).toList();
        } catch (IOException e) {
            log.warn("读取临时目录失败：{}", dir, e);
            return;
        }
        for (Path path : paths) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                log.warn("删除临时文件失败：{}", path, e);
            }
        }
    }
}
