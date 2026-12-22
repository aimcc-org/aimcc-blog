package com.aimcc.blog.task;

import com.aimcc.blog.service.PushImportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * 定时清理超过保留天数的未收藏候选图（每天北京时间 03:30 执行一次）。
 */
@Slf4j
@Component
@EnableScheduling
@ConditionalOnProperty(name = "push.import.enabled", havingValue = "true")
@RequiredArgsConstructor
public class PushImportTask {

    private static final String LOCK_KEY = "push:expire:lock";

    private static final Duration LOCK_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;

    private final PushImportService pushImportService;

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Shanghai")
    public void expireOldCandidates() {
        String token = UUID.randomUUID().toString();
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(LOCK_KEY, token, LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            return;
        }
        try {
            pushImportService.expireOldCandidates();
        } catch (Exception e) {
            log.error("清理过期候选图失败", e);
        } finally {
            String currentValue = redisTemplate.opsForValue().get(LOCK_KEY);
            if (token.equals(currentValue)) {
                redisTemplate.delete(LOCK_KEY);
            }
        }
    }
}
