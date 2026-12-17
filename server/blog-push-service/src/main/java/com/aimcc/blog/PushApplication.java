package com.aimcc.blog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 角色图推送域服务启动类：候选图抓取/导入、收藏、角色管理
 *
 * 端口 8082，context-path 仍是 /api，对外路径形如 /api/admin/push/**。
 * 登录由内容域服务（blog-content-service）签发，本服务通过 Redis 共享 Sa-Token 会话做校验。
 */
@SpringBootApplication
public class PushApplication {

    public static void main(String[] args) {
        SpringApplication.run(PushApplication.class, args);
    }

}
