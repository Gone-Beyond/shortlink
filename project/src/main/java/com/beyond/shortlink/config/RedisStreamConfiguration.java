package com.beyond.shortlink.config;

import com.beyond.shortlink.mq.consumer.ShortLinkStatsSaveConsumer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Duration;
import java.util.UUID;

import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_GROUP_KEY;
import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_TOPIC_KEY;

/**
 * Redis Stream 消息监听配置
 */
@Profile("!rocketmq")
@Configuration
@EnableScheduling
public class RedisStreamConfiguration {

    @Bean(initMethod = "start", destroyMethod = "stop")
    @DependsOn("shortLinkStatsStreamInitializeTask")
    @ConditionalOnProperty(
            name = "short-link.stats.stream-enabled",
            havingValue = "true"
    )
    public StreamMessageListenerContainer<String, MapRecord<String, String, String>>
    streamMessageListenerContainer(
            RedisConnectionFactory redisConnectionFactory,
            ShortLinkStatsSaveConsumer shortLinkStatsSaveConsumer) {

        // 1. 配置监听容器参数
        var options = StreamMessageListenerContainer
                .StreamMessageListenerContainerOptions
                .builder()
                .pollTimeout(Duration.ofSeconds(2))
                .batchSize(10)
                .build();

        // 2. 创建监听容器
        var container = StreamMessageListenerContainer.create(
                redisConnectionFactory,
                options
        );

        // 3. 为当前服务实例生成消费者名称
        String consumerName = "stats-consumer-" + UUID.randomUUID();

        // 4. 注册消费者，使用手动 ACK
        container.receive(
                Consumer.from(
                        SHORT_LINK_STATS_STREAM_GROUP_KEY,
                        consumerName
                ),
                StreamOffset.create(
                        SHORT_LINK_STATS_STREAM_TOPIC_KEY,
                        ReadOffset.lastConsumed()
                ),
                shortLinkStatsSaveConsumer
        );

        return container;
    }
}