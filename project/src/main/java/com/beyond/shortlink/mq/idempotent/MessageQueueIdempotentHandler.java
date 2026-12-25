package com.beyond.shortlink.mq.idempotent;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_IDEMPOTENT_KEY;

/**
 * 消息队列消费者幂等处理器
 */
@Component
@RequiredArgsConstructor
public class MessageQueueIdempotentHandler {

    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 消息消费中
     */
    private static final String PROCESSING = "0";

    /**
     * 消息消费完成
     */
    private static final String COMPLETED = "1";

    /**
     * 消费中标识有效期，单位分钟
     */
    private static final long PROCESSING_EXPIRE_MINUTES = 2L;

    /**
     * 消费完成标识有效期，单位小时
     */
    private static final long COMPLETED_EXPIRE_HOURS = 24L;

    /**
     * 尝试获取消息消费资格
     *
     * @return true 表示获取成功，可以执行业务
     */
    public boolean tryAcquire(String messageId) {

        String key = String.format(
                SHORT_LINK_STATS_IDEMPOTENT_KEY, messageId);

        return Boolean.TRUE.equals(
                stringRedisTemplate.opsForValue().setIfAbsent(
                        key,
                        PROCESSING,
                        PROCESSING_EXPIRE_MINUTES,
                        TimeUnit.MINUTES
                )
        );
    }

    /**
     * 判断消息是否已经消费完成
     */
    public boolean isCompleted(String messageId) {

        String key = String.format(
                SHORT_LINK_STATS_IDEMPOTENT_KEY, messageId);

        return Objects.equals(
                stringRedisTemplate.opsForValue().get(key),
                COMPLETED
        );
    }

    /**
     * 标记消息消费完成
     */
    public void markCompleted(String messageId) {

        String key = String.format(
                SHORT_LINK_STATS_IDEMPOTENT_KEY, messageId);

        stringRedisTemplate.opsForValue().set(
                key,
                COMPLETED,
                COMPLETED_EXPIRE_HOURS,
                TimeUnit.HOURS
        );
    }
}