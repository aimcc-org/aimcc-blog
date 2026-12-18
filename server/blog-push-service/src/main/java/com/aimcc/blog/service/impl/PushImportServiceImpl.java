package com.aimcc.blog.service.impl;

import com.aimcc.blog.config.PushImportProperties;
import com.aimcc.blog.entity.PushBatch;
import com.aimcc.blog.entity.PushCandidate;
import com.aimcc.blog.entity.PushCharacter;
import com.aimcc.blog.mapper.PushBatchMapper;
import com.aimcc.blog.mapper.PushCandidateMapper;
import com.aimcc.blog.mapper.PushCharacterMapper;
import com.aimcc.blog.service.PushImportService;
import com.aimcc.blog.util.ImageSize;
import com.aimcc.blog.util.ImageSizeReader;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 取图任务的实现。
 *
 * 一次检查的流程：
 *   1. 问 GitHub：中转仓现在有哪些图包
 *   2. 逐个看：登记表里没有的，就是要取的新图包
 *   3. 下载图包 → 解压 → 按清单把每张图登记到候选图表 → 在登记表里记一笔
 *
 * 登记表是最后一行才写的。如果中途失败，登记表里没有这一笔，下次检查会重新取这个图包；
 * 已经登记过的候选图靠「pixiv 作品编号唯一」跳过，所以重跑不会产生重复数据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushImportServiceImpl implements PushImportService {

    /** 图包名的格式：chars-日期-当天第几批，例如 chars-20261209-1 */
    private static final Pattern RELEASE_TAG_PATTERN = Pattern.compile("^chars-(\\d{8})-(\\d+)$");

    private static final String ASSET_NAME = "characters.zip";

    private static final String MANIFEST_NAME = "manifest.json";

    /** 候选图在图片根目录下的子目录 */
    private static final String CANDIDATE_DIR = "candidate";

    private static final DateTimeFormatter TAG_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 日期一律按北京时间算：容器里的系统时间是 UTC，直接取会比北京时间早 8 小时 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static final String RELEASES_URL = "https://api.github.com/repos/%s/releases?per_page=30";

    private final PushBatchMapper pushBatchMapper;

    private final PushCandidateMapper pushCandidateMapper;

    private final PushCharacterMapper pushCharacterMapper;

    private final PushImportProperties properties;

    private final ObjectMapper objectMapper;

    /** 下载图包时 GitHub 会先回一个跳转地址，所以要允许跟随跳转 */
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Override
    public void importNewReleases() {
        JsonNode releases = fetchReleases();
        if (releases == null || !releases.isArray()) {
            return;
        }

        // GitHub 按发布时间从新到旧返回，所以先检查新图包，旧图包排在后面
        int importedCount = 0;
        for (JsonNode release : releases) {
            String releaseTag = release.path("tag_name").asText("");
            Matcher matcher = RELEASE_TAG_PATTERN.matcher(releaseTag);
            if (!matcher.matches()) {
                continue;
            }
            if (pushBatchMapper.selectById(releaseTag) != null) {
                continue;
            }
            String assetUrl = findAssetUrl(release);
            if (assetUrl.isEmpty()) {
                log.warn("图包 {} 里没有找到 {}，跳过", releaseTag, ASSET_NAME);
                continue;
            }
            try {
                int imageCount = importOneRelease(releaseTag, assetUrl);
                importedCount = importedCount + 1;
                log.info("图包 {} 取回完成，新登记候选图 {} 张", releaseTag, imageCount);
            } catch (Exception e) {
                // 单个图包失败不影响后面的图包；没登记成功，下次检查会重试
                log.error("图包 {} 取回失败", releaseTag, e);
            }
        }
        if (importedCount == 0) {
            log.info("中转仓没有新图包");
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
                // 文件删不掉也照常标记过期：页面上不再显示它，磁盘上多留一个文件不影响使用
                log.warn("过期候选图文件删除失败：{}", imageFile, e);
            }
            candidate.setStatus(PushCandidate.STATUS_EXPIRED);
            pushCandidateMapper.updateById(candidate);
        }

        deleteEmptyBatchDirs(imageDir);
        if (!expiredList.isEmpty()) {
            log.info("清理过期候选图 {} 张", expiredList.size());
        }
    }

    /**
     * 向 GitHub 查询中转仓当前的图包列表；查询失败时返回 null，本次检查直接结束
     */
    private JsonNode fetchReleases() {
        String url = String.format(RELEASES_URL, properties.getRepo());
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                // GitHub 要求请求带上 User-Agent，否则直接拒绝
                .header("User-Agent", "aimcc-blog-push-import")
                .header("Accept", "application/vnd.github+json")
                .GET()
                .build();

        int statusCode;
        String body;
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            statusCode = response.statusCode();
            body = response.body();
        } catch (IOException e) {
            log.warn("查询中转仓图包列表失败：{}", e.getMessage());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("查询中转仓图包列表被打断");
            return null;
        }

        // 不带登录凭证时，GitHub 对每个 IP 每小时只允许 60 次查询，超出会返回 403
        if (statusCode != 200) {
            log.warn("查询中转仓图包列表返回 HTTP {}：{}", statusCode, abbreviate(body));
            return null;
        }
        try {
            return objectMapper.readTree(body);
        } catch (JsonProcessingException e) {
            log.warn("中转仓返回的内容不是合法的 JSON", e);
            return null;
        }
    }

    /**
     * 从一条图包信息里找出 characters.zip 的下载地址；找不到时返回空字符串
     */
    private String findAssetUrl(JsonNode release) {
        JsonNode assets = release.path("assets");
        for (JsonNode asset : assets) {
            String assetName = asset.path("name").asText("");
            if (ASSET_NAME.equals(assetName)) {
                return asset.path("url").asText("");
            }
        }
        return "";
    }

    /**
     * 取回一个图包：下载 → 解压 → 登记候选图。返回本次新登记的张数
     */
    private int importOneRelease(String releaseTag, String assetUrl) throws IOException {
        Path zipFile = Files.createTempFile("aimcc-push-", ".zip");
        Path unzipDir = Files.createTempDirectory("aimcc-push-");
        try {
            downloadAsset(assetUrl, zipFile);
            unzip(zipFile, unzipDir);

            Path manifestPath = unzipDir.resolve(MANIFEST_NAME);
            if (!Files.exists(manifestPath)) {
                throw new IOException("图包里没有 " + MANIFEST_NAME);
            }
            JsonNode manifest = objectMapper.readTree(Files.readAllBytes(manifestPath));

            // 图包名去掉 chars- 前缀，作为这一批候选图的子目录名，例如 20261209-1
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

            PushBatch batch = new PushBatch();
            batch.setReleaseTag(releaseTag);
            batch.setImageCount(imageCount);
            batch.setImportedAt(LocalDateTime.now(ZONE));
            pushBatchMapper.insert(batch);
            return imageCount;
        } finally {
            deleteRecursively(unzipDir);
            Files.deleteIfExists(zipFile);
        }
    }

    /**
     * 下载图包到本地临时文件
     */
    private void downloadAsset(String assetUrl, Path zipFile) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(assetUrl))
                // 只限制「等对方开始回应」的时间；下载过程本身可能持续几分钟，不受它限制
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", "aimcc-blog-push-import")
                // 下载文件时要声明这个类型，GitHub 才会给出文件而不是文件信息
                .header("Accept", "application/octet-stream")
                .GET()
                .build();
        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("下载图包被打断", e);
        }
        if (response.statusCode() != 200) {
            throw new IOException("下载图包返回 HTTP " + response.statusCode());
        }
        try (InputStream in = response.body()) {
            Files.copy(in, zipFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * 把图包解压到一个临时目录。解压前会检查每一项的文件名，防止文件被写到临时目录之外
     */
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

    /**
     * 文件名里不能有「上一级目录」，也不能是绝对路径
     */
    private boolean isSafeEntryName(String entryName) {
        if (entryName.contains("..") || entryName.startsWith("/") || entryName.startsWith("\\")) {
            return false;
        }
        return entryName.indexOf(':') < 0;
    }

    /**
     * 登记一张候选图：把图片从临时目录拷到候选目录，再插入候选图表。
     * 作品已经推送过、或图包里的角色在角色表里找不到时，不登记并返回 false
     */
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

        // 文件名统一用「作品编号.扩展名」，和角色目录、原始文件名脱钩，收藏时挪动更简单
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
        // 宽高读不到（坏图或格式不支持）不影响入库，留空让前端用兜底比例
        ImageSize imageSize = ImageSizeReader.read(target).orElse(null);
        if (imageSize != null) {
            candidate.setWidth(imageSize.getWidth());
            candidate.setHeight(imageSize.getHeight());
        }
        candidate.setPushDate(pushDate);
        candidate.setStatus(PushCandidate.STATUS_PENDING);
        pushCandidateMapper.insert(candidate);

        // 同一批里后面如果又出现同一个作品，也按已推送处理
        existingPixivIds.add(pixivId);
        return true;
    }

    /**
     * 把角色表整理成「角色代号 → 角色」的对照表，取图时按代号查找
     */
    private Map<String, PushCharacter> loadCharacterByCode() {
        Map<String, PushCharacter> characterByCode = new HashMap<>();
        List<PushCharacter> characters = pushCharacterMapper.selectList(null);
        for (PushCharacter character : characters) {
            characterByCode.put(character.getCode(), character);
        }
        return characterByCode;
    }

    /**
     * 查出图包清单里哪些作品已经推送过。一次查询搞定，不用每张图都查一遍数据库
     */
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

    /**
     * 某一批候选图全部过期后，它的子目录会变空，这里顺手删掉
     */
    private void deleteEmptyBatchDirs(Path imageDir) {
        Path candidateRoot = imageDir.resolve(CANDIDATE_DIR);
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
            // 从最深的文件删到最浅的目录，目录排最后才能删得掉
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

    private String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        int maxLength = 300;
        if (text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength);
    }
}
