package com.aimcc.blog.service.impl;

import com.aimcc.blog.common.ErrorCode;
import com.aimcc.blog.config.PushImageConfig;
import com.aimcc.blog.config.PushImportProperties;
import com.aimcc.blog.dto.PushCollectionVO;
import com.aimcc.blog.entity.PushCharacter;
import com.aimcc.blog.entity.PushCollection;
import com.aimcc.blog.exception.BizException;
import com.aimcc.blog.mapper.PushCharacterMapper;
import com.aimcc.blog.mapper.PushCollectionMapper;
import com.aimcc.blog.service.PushCharacterService;
import com.aimcc.blog.service.PushCollectionService;
import com.aimcc.blog.util.ImageSize;
import com.aimcc.blog.util.ImageSizeReader;
import com.aimcc.blog.util.ThumbnailGenerator;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 收藏图业务实现：分页列表、本地上传落盘与删除清理
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushCollectionServiceImpl implements PushCollectionService {

    private static final String COLLECTION_DIR = "collection";
    private static final int MAX_UPLOAD_FILES = 10;
    private static final DateTimeFormatter UPLOAD_NAME_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final int MAX_TITLE_LENGTH = 255;
    private static final String PIXIV_WORK_URL = "https://www.pixiv.net/artworks/";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final PushCollectionMapper pushCollectionMapper;
    private final PushCharacterMapper pushCharacterMapper;
    private final PushCharacterService pushCharacterService;
    private final PushImportProperties pushImportProperties;

    @Override
    public Page<PushCollectionVO> listCollections(Long characterId, int page, int size) {
        LambdaQueryWrapper<PushCollection> wrapper = new LambdaQueryWrapper<PushCollection>()
                .eq(characterId != null, PushCollection::getCharacterId, characterId)
                .orderByDesc(PushCollection::getCollectedAt)
                .orderByDesc(PushCollection::getId);
        Page<PushCollection> collectionPage = pushCollectionMapper.selectPage(new Page<>(page, size), wrapper);

        Map<Long, PushCharacter> characterById = pushCharacterService.loadCharacterById();
        List<PushCollectionVO> records = collectionPage.getRecords().stream()
                .map(c -> toCollectionVO(c, characterById.get(c.getCharacterId())))
                .toList();

        Page<PushCollectionVO> voPage = new Page<>(
                collectionPage.getCurrent(), collectionPage.getSize(), collectionPage.getTotal());
        voPage.setRecords(records);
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
        List<Path> writtenFiles = new ArrayList<>();
        try {
            List<PushCollection> pending = files.stream()
                    .map(file -> saveUploadFile(file, imageDir, characterId, writtenFiles))
                    .toList();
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

        Path rootDir = Path.of(pushImportProperties.getImageDir());
        Path file = rootDir.resolve(collection.getImagePath());
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("收藏记录已删除，但图片文件删不掉: {}", file, e);
        }
        ThumbnailGenerator.deleteQuietly(rootDir, collection.getImagePath());
    }

    private PushCollection saveUploadFile(
            MultipartFile file, Path imageDir, Long characterId, List<Path> writtenFiles) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "有图片是空文件");
        }
        String originalName = originalNameOf(file);
        String actualExt = detectImageExtension(file);
        if (actualExt == null) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "「" + originalName + "」不是支持的图片，请转成 JPG、PNG、WebP 或 GIF 再传");
        }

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

        String relativePath = COLLECTION_DIR + "/" + fileName;
        Path thumbFile = ThumbnailGenerator.generateQuietly(Path.of(pushImportProperties.getImageDir()), relativePath);
        if (thumbFile != null) {
            writtenFiles.add(thumbFile);
        }

        PushCollection collection = new PushCollection();
        collection.setCharacterId(characterId);
        collection.setTitle(titleOf(originalName));
        collection.setImagePath(relativePath);
        ImageSize imageSize = ImageSizeReader.read(target).orElse(null);
        if (imageSize != null) {
            collection.setWidth(imageSize.getWidth());
            collection.setHeight(imageSize.getHeight());
        }
        collection.setCollectedAt(LocalDateTime.now(ZONE));
        return collection;
    }

    /** 读文件头魔数判断真实图片类型，不信任客户端后缀 */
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
                && (head[4] & 0xFF) == 0x0D && (head[5] & 0xFF) == 0x0A
                && (head[6] & 0xFF) == 0x1A && (head[7] & 0xFF) == 0x0A) {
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

    private String originalNameOf(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank()) {
            return "未命名";
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return (slash >= 0 ? name.substring(slash + 1) : name).trim();
    }

    private String titleOf(String originalName) {
        int dot = originalName.lastIndexOf('.');
        String title = (dot > 0 ? originalName.substring(0, dot) : originalName).trim();
        if (title.isEmpty()) {
            return "未命名";
        }
        return title.length() > MAX_TITLE_LENGTH ? title.substring(0, MAX_TITLE_LENGTH) : title;
    }

    private void deleteQuietly(List<Path> paths) {
        for (Path path : paths) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                log.warn("上传失败后清理图片文件失败: {}", path, e);
            }
        }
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
        vo.setThumbUrl(ThumbnailGenerator.resolveThumbUrl(Path.of(pushImportProperties.getImageDir()), collection.getImagePath()));
        vo.setWidth(collection.getWidth());
        vo.setHeight(collection.getHeight());
        if (collection.getPixivId() != null) {
            vo.setPageUrl(PIXIV_WORK_URL + collection.getPixivId());
        }
        vo.setNote(collection.getNote());
        vo.setCollectedAt(collection.getCollectedAt());
        return vo;
    }
}
