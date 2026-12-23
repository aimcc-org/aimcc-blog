package com.aimcc.blog.task;

import com.aimcc.blog.config.PushFetchTriggerProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/**
 * 按北京时间尝试触发 GitHub Actions；共享 Redis 锁保证同一个时间槽最多只有一台发起请求。
 * 实际抓图仍由 GitHub 海外 runner 执行。
 * GitHub token 只从服务器环境配置读取。
 */
@Slf4j
@Component
@EnableScheduling
@Conditional(PushFetchTriggerTask.GitHubTokenConfiguredCondition.class)
@RequiredArgsConstructor
public class PushFetchTriggerTask {

    /**
     * 自定义加载条件：只有配了非空的 github-token 才启用本定时任务（本地未配时直接跳过）。
     * 不能用 @ConditionalOnProperty 是因为未配环境变量时该项值为空字符串 ""，需要用 hasText 判非空；
     * 声明为 static 是因为 Spring 判断条件时外部类还没实例化。
     */
    public static class GitHubTokenConfiguredCondition implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return StringUtils.hasText(context.getEnvironment().getProperty("push.fetch-trigger.github-token"));
        }
    }

    private static final String LOCK_KEY_PREFIX = "push:fetch:dispatch:";
    private static final Duration LOCK_TTL = Duration.ofHours(26);
    private static final int MAX_ATTEMPTS = 3;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter SLOT_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HH");
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final PushFetchTriggerProperties properties;

    /** 每天北京时间 06:30、10:30、17:30 触发；cron 可通过环境变量调整 */
    @Scheduled(cron = "${push.fetch-trigger.cron:0 30 6,10,17 * * *}", zone = "Asia/Shanghai")
    public void trigger() {
        String githubToken = properties.getGithubToken();
        if (githubToken == null || githubToken.isBlank()) {
            log.warn("未配置 PUSH_FETCH_GITHUB_TOKEN，跳过本次 GitHub 抓图触发");
            return;
        }

        String slot = LocalDateTime.now(ZONE).format(SLOT_FORMAT);
        String lockKey = LOCK_KEY_PREFIX + slot;
        String lockToken = UUID.randomUUID().toString();
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(lockKey, lockToken, LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            log.info("抓图时间槽 {} 已触发过，本次跳过", slot);
            return;
        }

        boolean accepted = false;
        try {
            accepted = dispatchWithRetry(githubToken, slot);
        } catch (Exception e) {
            log.error("触发 GitHub 抓图 workflow 失败，时间槽 {}", slot, e);
        } finally {
            if (!accepted) {
                releaseLock(lockKey, lockToken);
            }
        }
    }

    private boolean dispatchWithRetry(String githubToken, String slot) {
        HttpRequest request;
        try {
            request = buildRequest(githubToken);
        } catch (JacksonException e) {
            log.error("生成 GitHub workflow_dispatch 请求失败", e);
            return false;
        }

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
                int statusCode = response.statusCode();
                if (statusCode >= 200 && statusCode < 300) {
                    log.info("已触发 GitHub 抓图 workflow，时间槽 {}，HTTP {}，响应 {}",
                            slot, statusCode, abbreviate(response.body()));
                    return true;
                }

                log.warn("GitHub workflow_dispatch 返回 HTTP {}，第 {}/{} 次，响应 {}",
                        statusCode, attempt, MAX_ATTEMPTS, abbreviate(response.body()));
                if (statusCode < 500 && statusCode != 429) {
                    return false;
                }
            } catch (IOException e) {
                log.warn("调用 GitHub workflow_dispatch 失败，第 {}/{} 次：{}",
                        attempt, MAX_ATTEMPTS, e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("调用 GitHub workflow_dispatch 被中断", e);
                return false;
            }

            if (attempt < MAX_ATTEMPTS && !pauseBeforeRetry(attempt)) {
                return false;
            }
        }
        return false;
    }

    private HttpRequest buildRequest(String githubToken) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("ref", properties.getRef());
        ObjectNode inputs = body.putObject("inputs");
        inputs.put("dry_run", false);
        body.put("return_run_details", true);

        String repository = properties.getRepo().trim();
        String workflow = properties.getWorkflow().trim();
        String url = "https://api.github.com/repos/" + repository
                + "/actions/workflows/" + workflow + "/dispatches";

        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", "Bearer " + githubToken)
                .header("X-GitHub-Api-Version", "2026-03-10")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
    }

    private boolean pauseBeforeRetry(int attempt) {
        try {
            Thread.sleep(1000L * attempt);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("等待 GitHub workflow_dispatch 重试时被中断", e);
            return false;
        }
    }

    private void releaseLock(String lockKey, String lockToken) {
        redisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey), lockToken);
    }

    private String abbreviate(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return "<empty>";
        }
        if (responseBody.length() <= 500) {
            return responseBody;
        }
        return responseBody.substring(0, 500);
    }
}
