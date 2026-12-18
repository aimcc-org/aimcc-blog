package com.aimcc.blog.util;

/**
 * 图片显示尺寸。
 *
 * <p>宽高已经按 EXIF 旋转方向交换过，表示浏览器最终显示时的比例，
 * 而不是图片文件里编码的原始像素方向。
 */
public class ImageSize {

    private final int width;

    private final int height;

    public ImageSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }
}
