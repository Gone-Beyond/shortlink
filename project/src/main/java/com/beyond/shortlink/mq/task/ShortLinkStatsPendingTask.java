package com.beyond.shortlink.mq.task;

import com.beyond.shortlink.mq.consumer.ShortLinkStatsSaveConsumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.AutoClaimResult;
import org.redisson.api.RStream;
import org.redisson.api.RedissonClient;
import org.redisson.api.StreamMessageId;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_GROUP_KEY;
import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_TOPIC_KEY;

/**
 * 短链接访问统计未确认消息恢复任务
 */
@Slf4j
@Profile("!rocketmq")
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "short-link.stats.stream-enabled",
        havingValue = "true"
)
public class ShortLinkStatsPendingTask {

    private final RedissonClient redissonClient;

    private final ShortLinkStatsSaveConsumer shortLinkStatsSaveConsumer;

    /**
     * 当前实例的恢复消费者名称
     */
    private final String consumerName =
            "stats-retry-" + UUID.randomUUID();

    /**
     * 最小空闲时间，单位秒
     */
    private static final long MIN_IDLE_SECONDS = 150L;

    /**
     * 每批最多接管的消息数量
     */
    private static final int BATCH_SIZE = 10;

    /**
     * 每轮任务最多扫描的批次数
     */
    private static final int MAX_BATCHES = 10;

    /**
     * 扫描游标
     */
    private StreamMessageId cursor = new StreamMessageId(0, 0);

    /**
     * 每次执行结束后等待 30 秒
     */
    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    public void recoverPendingMessages() {

        try {
            // 1. 获取 Redis Stream
            RStream<String, String> stream = redissonClient.getStream(
                    SHORT_LINK_STATS_STREAM_TOPIC_KEY,
                    StringCodec.INSTANCE
            );

            // 2. 分批扫描超时未确认消息
            for (int i = 0; i < MAX_BATCHES; i++) {

                AutoClaimResult<String, String> result = stream.autoClaim(
                        SHORT_LINK_STATS_STREAM_GROUP_KEY,
                        consumerName,
                        MIN_IDLE_SECONDS,
                        TimeUnit.SECONDS,
                        cursor,
                        BATCH_SIZE
                );

                // 3. 保存下一次扫描位置
                cursor = result.getNextId();

                // 4. 处理接管到的消息
                for (Map.Entry<StreamMessageId, Map<String, String>> entry
                        : result.getMessages().entrySet()) {

                    StreamMessageId messageId = entry.getKey();

                    Map<String, String> body = entry.getValue();

                    // 5. 转换为原消费者使用的消息类型
                    MapRecord<String, String, String> message =
                            StreamRecords.mapBacked(body)
                                    .withStreamKey(SHORT_LINK_STATS_STREAM_TOPIC_KEY)
                                    .withId(RecordId.of(messageId.toString()));

                    log.info("开始恢复短链接统计消息，消息 ID：{}", messageId);

                    // 6. 复用已有的幂等、统计落库和 ACK 逻辑
                    shortLinkStatsSaveConsumer.onMessage(message);
                }

                // 7. 游标回到 0-0，说明本轮扫描结束
                if ("0-0".equals(cursor.toString())) {
                    break;
                }
            }

        } catch (Exception ex) {
            log.error("恢复短链接统计 Pending 消息失败", ex);
        }
    }
}