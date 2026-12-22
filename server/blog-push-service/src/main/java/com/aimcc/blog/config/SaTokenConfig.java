package com.aimcc.blog.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 推送域 Sa-Token 拦截器配置：/admin/push/** 管理接口上锁。
 *
 * <p>登录接口本身在内容域服务，本服务只通过共享 Redis 校验内容域签发的 token。
 */
@Configuration
public class SaTokenConfig implements WebMvcConfigurer {

    /** 启用中的角色清单，免登录 */
    private static final String PUBLIC_CHARACTERS_PATH = "/admin/push/characters/public";

    /** 已推送作品编号查询，只有只读查询，供 GitHub 抓图任务免登录调用 */
    private static final String PUBLIC_PUSHED_CHECK_PATH = "/admin/push/pushed/check";

    /** 抓图批次直传接口，供 GitHub 抓图任务直接上传图包 */
    private static final String BATCH_UPLOAD_PATH = "/admin/push/batches/upload";

    /**
     * /admin/** 全部验 token，约定的公开只读路径、图片静态资源和接口文档免刷卡。
     * 文档放行是因为 Swagger UI 不会带 token；生产环境用 SPRINGDOC_ENABLED=false 把文档整体关掉。
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handle -> StpUtil.checkLogin()))
                .addPathPatterns("/admin/**")
                .excludePathPatterns(
                        // 角色图推送的图片：页面用 <img> 显示，这类请求带不上登录凭证，按约定允许不登录访问
                        PushImageConfig.IMAGE_PATH_PATTERN,
                        // 启用中的角色清单：抓图任务（GitHub 海外机器）和手机页面要用，按约定允许不登录
                        PUBLIC_CHARACTERS_PATH,
                        // 作品历史编号查询：只返回编号是否已存在，不包含写操作
                        PUBLIC_PUSHED_CHECK_PATH,
                        // 抓图任务直传图包：供 GitHub Actions 直接上传入库
                        BATCH_UPLOAD_PATH,
                        "/admin/v3/api-docs",
                        "/admin/v3/api-docs/**",
                        "/admin/swagger-ui.html",
                        "/admin/swagger-ui/**");
    }
}
