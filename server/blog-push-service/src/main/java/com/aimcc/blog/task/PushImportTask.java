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
 * 取图任务的定时入口。
 *
 * 开关：只有配置了 PUSH_IMPORT_ENABLED=true 的机器才会加载这个类。
 *       图片文件落在哪台机器，就只在那一台打开，其余副本里这个类根本不存在。
 *
 * 锁：同一台机器上如果有多个 admin 副本，它们会同时触发这个任务。
 *     大家先去 Redis 里抢同一个名额，抢到的那个才干活，其余的直接结束。
 *
 * 检查间隔是 10 分钟一次，而不是固定在几个时间点：
 *     GitHub 的定时器经常晚启动，固定时间点容易扑空；隔一会儿再看一次，图包什么时候到都能取回。
 *     平时没有新图包时，每次检查只向 GitHub 发一次查询。
 */
@Slf4j
@Component
@EnableScheduling
@ConditionalOnProperty(name = "push.import.enabled", havingValue = "true")
@RequiredArgsConstructor
public class PushImportTask {

    private static final String LOCK_KEY = "push:import:lock";

    /** 下载 76MB 的图包可能要几分钟，所以名额保留 10 分钟；任务正常结束时会更早释放 */
    private static final Duration LOCK_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;

    private final PushImportService pushImportService;

    // 服务启动 30 秒后开始，之后每次结束隔 10 分钟再跑下一次
    @Scheduled(initialDelay = 30_000, fixedDelay = 600_000)
    public void run() {
        String token = UUID.randomUUID().toString();
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(LOCK_KEY, token, LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            log.info("别的副本正在取图，本次跳过");
            return;
        }
        try {
            pushImportService.importNewReleases();
            pushImportService.expireOldCandidates();
        } catch (Exception e) {
            log.error("取图任务执行失败", e);
        } finally {
            releaseLock(token);
        }
    }

    /**
     * 只释放自己抢到的名额：如果任务跑得太久、名额已经过期并被别的副本拿走，不能把人家的删掉
     */
    private void releaseLock(String token) {
        String currentValue = redisTemplate.opsForValue().get(LOCK_KEY);
        if (token.equals(currentValue)) {
            redisTemplate.delete(LOCK_KEY);
        }
    }
}
