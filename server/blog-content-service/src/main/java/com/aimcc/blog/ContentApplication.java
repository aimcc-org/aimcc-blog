package com.aimcc.blog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 内容域服务启动类：博客公开读接口 + 文章后台写接口 + 登录鉴权
 *
 * 端口 8081，context-path 仍是 /api，对外路径形如 /api/articles、/api/admin/articles。
 * 角色图推送域在独立的 blog-push-service（8082），两个服务共用 Redis 里的 Sa-Token 会话。
 */
@SpringBootApplication
public class ContentApplication {

    public static void main(String[] args) {
        SpringApplication.run(ContentApplication.class, args);
    }

}
