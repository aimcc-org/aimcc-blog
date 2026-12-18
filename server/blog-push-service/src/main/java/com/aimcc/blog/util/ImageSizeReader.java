package com.aimcc.blog.util;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Optional;

/**
 * 只读图片文件头获取显示宽高，不解码整张图片的像素。
 *
 * <p>JPEG 可能在 EXIF 里带旋转方向（手机拍照常见），此时文件里编码的宽高和
 * 浏览器旋转后显示的宽高是反的。orientation 为 5~8（转 90/270 度）时交换宽高。
 * PNG / GIF / WebP 一般没有这个方向标记，直接使用编码尺寸。
 *
 * <p>宽高只是给前端做加载前占位用的增强信息，任何一步解析失败都返回 empty，
 * 调用方按「没有宽高」处理，绝不能因为读尺寸失败而中断导入或上传。
 */
public final class ImageSizeReader {

    /** EXIF IFD0 里的方向标签 */
    private static final int TAG_ORIENTATION = 0x0112;

    /** JPEG 段标记：图像数据开始，后面是压缩码流，EXIF 一定在它之前 */
    private static final int MARKER_START_OF_SCAN = 0xDA;

    /** JPEG 段标记：图像结束 */
    private static final int MARKER_END_OF_IMAGE = 0xD9;

    /** JPEG APP1 段，EXIF 数据放在这里 */
    private static final int MARKER_APP1 = 0xE1;

    private ImageSizeReader() {
    }

    /**
     * 读取一张图片的显示尺寸；文件不存在、格式不支持或解析失败时返回 empty。
     */
    public static Optional<ImageSize> read(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return Optional.empty();
        }

        int width;
        int height;
        try (ImageInputStream imageInput = ImageIO.createImageInputStream(file.toFile())) {
            if (imageInput == null) {
                return Optional.empty();
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) {
                return Optional.empty();
            }
            ImageReader reader = readers.next();
            try {
                // seekForwardOnly=true、ignoreMetadata=true：只取宽高，尽量少读内容
                reader.setInput(imageInput, true, true);
                width = reader.getWidth(0);
                height = reader.getHeight(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }

        if (width <= 0 || height <= 0) {
            return Optional.empty();
        }

        Integer orientation = readJpegOrientation(file);
        if (orientation != null && orientation >= 5 && orientation <= 8) {
            int encodedWidth = width;
            width = height;
            height = encodedWidth;
        }

        return Optional.of(new ImageSize(width, height));
    }

    /**
     * 扫描 JPEG 段找到 APP1 里的 EXIF 方向值（1~8）。
     * 不是 JPEG、没有 EXIF 或解析不出来时返回 null，调用方按不旋转处理。
     */
    private static Integer readJpegOrientation(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            int first = in.read();
            int second = in.read();
            if (first != 0xFF || second != 0xD8) {
                // 不是 JPEG（没有 SOI 头）
                return null;
            }

            while (true) {
                // 段标记前可能有若干个填充用的 0xFF，读到真正的标记编号
                int markerPrefix;
                do {
                    markerPrefix = in.read();
                } while (markerPrefix == 0xFF);

                if (markerPrefix < 0
                        || markerPrefix == MARKER_END_OF_IMAGE
                        || markerPrefix == MARKER_START_OF_SCAN) {
                    return null;
                }

                int lengthHigh = in.read();
                int lengthLow = in.read();
                if (lengthHigh < 0 || lengthLow < 0) {
                    return null;
                }
                int segmentLength = ((lengthHigh & 0xFF) << 8) | (lengthLow & 0xFF);
                if (segmentLength < 2) {
                    return null;
                }
                // 段长度包含长度字段自身的两个字节，剩下的才是段体
                int payloadLength = segmentLength - 2;

                if (markerPrefix == MARKER_APP1) {
                    byte[] payload = in.readNBytes(payloadLength);
                    return parseExifOrientation(payload);
                }

                long skipped = in.skip(payloadLength);
                if (skipped < payloadLength) {
                    return null;
                }
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * 从 APP1 段体里解析 EXIF Orientation。段体开头是 "Exif\0\0"，后面是 TIFF 数据。
     */
    private static Integer parseExifOrientation(byte[] app1Payload) {
        byte[] exifHeader = {'E', 'x', 'i', 'f', 0, 0};
        if (app1Payload.length < exifHeader.length) {
            return null;
        }
        for (int i = 0; i < exifHeader.length; i++) {
            if (app1Payload[i] != exifHeader[i]) {
                return null;
            }
        }

        byte[] tiff = Arrays.copyOfRange(app1Payload, exifHeader.length, app1Payload.length);
        if (tiff.length < 8) {
            return null;
        }

        ByteBuffer buffer = ByteBuffer.wrap(tiff);
        if (tiff[0] == 'I' && tiff[1] == 'I') {
            buffer.order(ByteOrder.LITTLE_ENDIAN);
        } else if (tiff[0] == 'M' && tiff[1] == 'M') {
            buffer.order(ByteOrder.BIG_ENDIAN);
        } else {
            return null;
        }

        // TIFF 头：字节序(2) + 固定魔数 0x002A(2) + 第一个 IFD 的偏移(4)
        int magic = buffer.getShort(2) & 0xFFFF;
        if (magic != 0x002A) {
            return null;
        }
        int ifdOffset = buffer.getInt(4);
        if (ifdOffset <= 0 || ifdOffset + 2 > tiff.length) {
            return null;
        }

        int entryCount = buffer.getShort(ifdOffset) & 0xFFFF;
        int firstEntryOffset = ifdOffset + 2;
        for (int i = 0; i < entryCount; i++) {
            int entryOffset = firstEntryOffset + i * 12;
            // 每个 IFD 目录项固定 12 字节，越界说明数据被截断
            if (entryOffset + 12 > tiff.length) {
                break;
            }
            int tag = buffer.getShort(entryOffset) & 0xFFFF;
            if (tag == TAG_ORIENTATION) {
                // Orientation 是 SHORT 类型且只有一个值，直接放在值字段的前两个字节
                return buffer.getShort(entryOffset + 8) & 0xFFFF;
            }
        }
        return null;
    }
}
