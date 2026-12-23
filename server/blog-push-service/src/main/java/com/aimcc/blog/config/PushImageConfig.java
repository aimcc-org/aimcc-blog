package com.aimcc.blog.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.concurrent.TimeUnit;

/**
 * 角色图推送：让图片可以通过网址访问。
 *
 * 做法：把图片根目录交给 Spring 的静态文件功能。请求地址以 /admin/push/images/ 开头时，
 *       Spring 会到图片根目录里找同名的文件，边读边发给浏览器，不会把整张图读进内存。
 *
 * 例如请求 /api/admin/push/images/candidate/20261209-1/152972148.jpg
 *     实际读取的是 <图片根目录>/candidate/20261209-1/152972148.jpg
 *
 * 安全性由 Spring 的静态文件功能保证：地址里带「..」想访问目录之外的文件，会被直接拒绝。
 * 登录检查在 SaTokenConfig 里对这个地址单独放行，所以图片不用登录就能看。
 */
@Configuration
@RequiredArgsConstructor
public class PushImageConfig implements WebMvcConfigurer {

    /** 图片访问地址的前缀（不含 context-path /api） */
    public static final String IMAGE_PATH_PATTERN = "/admin/push/images/**";

    /** 页面上使用的图片地址前缀（含 context-path）：加上图片相对路径就是完整的访问地址 */
    public static final String IMAGE_URL_PREFIX = "/api/admin/push/images/";

    private final PushImportProperties pushImportProperties;

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String imageDir = pushImportProperties.getImageDir();
        // 目录地址必须以 / 结尾，否则 Spring 会把它当成一个文件名
        if (!imageDir.endsWith("/")) {
            imageDir = imageDir + "/";
        }
        // 图片文件名唯一且内容不变，配 30 天强缓存，手机二次查看 0 流量秒出
        CacheControl cacheControl = CacheControl.maxAge(30, TimeUnit.DAYS).cachePublic().immutable();
        registry.addResourceHandler(IMAGE_PATH_PATTERN)
                .addResourceLocations("file:" + imageDir)
                .setCacheControl(cacheControl);
    }
}
