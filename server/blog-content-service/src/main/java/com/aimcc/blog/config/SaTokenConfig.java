package com.aimcc.blog.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 内容域 Sa-Token 拦截器配置：文章后台写接口 + 认证接口上锁。
 *
 * <p>角色图推送域（/admin/push/**）在独立的 push 服务里，由那个服务自己的拦截器负责；
 * 网关按路径前缀分流，请求不会同时经过两个服务。
 */
@Configuration
public class SaTokenConfig implements WebMvcConfigurer {

    /**
     * /admin/** 全部验 token，只有登录接口和接口文档免刷卡。
     * 文档放行是因为 Swagger UI 不会带 token；生产环境用 SPRINGDOC_ENABLED=false 把文档整体关掉。
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handle -> StpUtil.checkLogin()))
                .addPathPatterns("/admin/**")
                .excludePathPatterns(
                        "/admin/login",
                        "/v3/api-docs",
                        "/v3/api-docs/**",
                        "/swagger-ui.html",
                        "/swagger-ui/**");
    }
}
