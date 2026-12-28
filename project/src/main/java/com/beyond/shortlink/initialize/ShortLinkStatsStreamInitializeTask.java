package com.beyond.shortlink.initialize;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_GROUP_KEY;
import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_TOPIC_KEY;

/**
 * 初始化短链接访问统计 Stream 和消费者组
 */
@Slf4j
@Profile("!rocketmq")
@Component
@RequiredArgsConstructor
public class ShortLinkStatsStreamInitializeTask implements InitializingBean {

    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public void afterPropertiesSet() {

        try {
            stringRedisTemplate.opsForStream().createGroup(
                    SHORT_LINK_STATS_STREAM_TOPIC_KEY,
                    ReadOffset.from("0"),
                    SHORT_LINK_STATS_STREAM_GROUP_KEY
            );

            log.info("短链接访问统计消费者组创建成功");

        } catch (DataAccessException ex) {

            String message = ex.getMostSpecificCause().getMessage();

            // 消费者组已经存在，无需重复创建
            if (message != null && message.contains("BUSYGROUP")) {
                log.info("短链接访问统计消费者组已存在");
                return;
            }

            throw ex;
        }
    }
}