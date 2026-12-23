package com.aimcc.blog.util;

import com.aimcc.blog.config.PushImageConfig;
import lombok.extern.slf4j.Slf4j;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;

/**
 * 缩略图工具：在图片根目录下的 thumb/ 镜像路径生成宽 600px 的 JPEG 缩略图。
 *
 * <p>路径约定：原图 candidate/20261223-1/123.png → 缩略图 thumb/candidate/20261223-1/123.jpg。
 * 所有磁盘操作失败时只记日志不抛异常，读取时若缩略图不存在自动回退原图地址，不影响主流程。
 */
@Slf4j
public final class ThumbnailGenerator {

    public static final String THUMB_DIR = "thumb";

    private static final int MAX_WIDTH = 600;

    private static final float JPEG_QUALITY = 0.85f;

    private ThumbnailGenerator() {
    }

    /** 根据原图相对路径推算缩略图相对路径（统一 .jpg 后缀） */
    public static String thumbRelativePath(String imagePath) {
        int dotIndex = imagePath.lastIndexOf('.');
        String base = dotIndex > 0 ? imagePath.substring(0, dotIndex) : imagePath;
        return THUMB_DIR + "/" + base + ".jpg";
    }

    /** 返回缩略图访问地址；若磁盘上尚未生成缩略图，自动回退原图地址 */
    public static String resolveThumbUrl(Path imageDir, String imagePath) {
        String thumbRel = thumbRelativePath(imagePath);
        if (Files.exists(imageDir.resolve(thumbRel))) {
            return PushImageConfig.IMAGE_URL_PREFIX + thumbRel;
        }
        return PushImageConfig.IMAGE_URL_PREFIX + imagePath;
    }

    /** 为指定原图生成缩略图；成功返回缩略图绝对路径，失败返回 null */
    public static Path generateQuietly(Path imageDir, String imagePath) {
        Path source = imageDir.resolve(imagePath);
        Path target = imageDir.resolve(thumbRelativePath(imagePath));
        if (!Files.exists(source)) {
            return null;
        }
        try {
            generate(source, target);
            return target;
        } catch (Exception e) {
            log.warn("缩略图生成失败（将自动回退原图）：{}", source, e);
            return null;
        }
    }

    /** 收藏挪动原图时同步挪动缩略图；若旧缩略图缺失则顺手按新原图补生成 */
    public static void moveQuietly(Path imageDir, String oldImagePath, String newImagePath) {
        Path oldThumb = imageDir.resolve(thumbRelativePath(oldImagePath));
        Path newThumb = imageDir.resolve(thumbRelativePath(newImagePath));
        if (Files.exists(oldThumb)) {
            try {
                Files.createDirectories(newThumb.getParent());
                Files.move(oldThumb, newThumb, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (IOException e) {
                log.warn("缩略图移动失败，尝试重新生成：{} -> {}", oldThumb, newThumb, e);
            }
        }
        generateQuietly(imageDir, newImagePath);
    }

    /** 删除原图时顺手删掉对应缩略图 */
    public static void deleteQuietly(Path imageDir, String imagePath) {
        Path thumb = imageDir.resolve(thumbRelativePath(imagePath));
        try {
            Files.deleteIfExists(thumb);
        } catch (IOException e) {
            log.warn("缩略图删除失败：{}", thumb, e);
        }
    }

    private static void generate(Path source, Path target) throws IOException {
        BufferedImage original = ImageIO.read(source.toFile());
        if (original == null) {
            return;
        }

        BufferedImage scaled = null;
        Path tempFile = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            int origWidth = original.getWidth();
            int origHeight = original.getHeight();
            int targetWidth = origWidth;
            int targetHeight = origHeight;
            if (origWidth > MAX_WIDTH) {
                targetWidth = MAX_WIDTH;
                targetHeight = Math.max(1, (int) Math.round((double) origHeight * MAX_WIDTH / origWidth));
            }

            // 统一绘制到 RGB 白底画布，避免带透明通道的 PNG 转 JPEG 时背景变黑
            scaled = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2d = scaled.createGraphics();
            try {
                g2d.setColor(Color.WHITE);
                g2d.fillRect(0, 0, targetWidth, targetHeight);
                g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2d.drawImage(original, 0, 0, targetWidth, targetHeight, null);
            } finally {
                g2d.dispose();
            }

            Files.createDirectories(target.getParent());
            writeJpeg(scaled, tempFile);
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            original.flush();
            if (scaled != null) {
                scaled.flush();
            }
            Files.deleteIfExists(tempFile);
        }
    }

    private static void writeJpeg(BufferedImage image, Path target) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (!writers.hasNext()) {
            throw new IOException("当前环境缺少 JPEG 编码器");
        }
        ImageWriter writer = writers.next();
        try (ImageOutputStream output = ImageIO.createImageOutputStream(target.toFile())) {
            writer.setOutput(output);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(JPEG_QUALITY);
            }
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }
}
