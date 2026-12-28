package com.beyond.shortlink.mq.consumer;

import cn.hutool.json.JSONUtil;
import com.beyond.shortlink.dto.biz.ShortLinkStatsRecordDTO;
import com.beyond.shortlink.mq.idempotent.MessageQueueIdempotentHandler;
import com.beyond.shortlink.service.ShortLinkService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_GROUP_KEY;
import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_TOPIC_KEY;

/**
 * 短链接访问统计消息消费者
 */
@Slf4j
@Profile("!rocketmq")
@Component
@RequiredArgsConstructor
public class ShortLinkStatsSaveConsumer
        implements StreamListener<String, MapRecord<String, String, String>> {

    private final ShortLinkService shortLinkService;

    private final StringRedisTemplate stringRedisTemplate;

    private final MessageQueueIdempotentHandler messageQueueIdempotentHandler;

    @Override

    public void onMessage(MapRecord<String, String, String> message) {

        String messageId = message.getId().getValue();

        try {
            // 1. 尝试获取消息消费资格
            if (!messageQueueIdempotentHandler.tryAcquire(messageId)) {

                // 2. 已经消费完成，跳过业务，直接 ACK
                if (messageQueueIdempotentHandler.isCompleted(messageId)) {
                    log.info("消息已消费完成，跳过重复消费，消息 ID：{}", messageId);

                    acknowledge(message);
                    return;
                }

                // 3. 消息正在处理中，暂不 ACK
                log.warn("消息正在处理中，消息 ID：{}", messageId);
                return;
            }

            // 4. 获取消息内容
            String json = message.getValue().get("statsRecord");

            // 5. 反序列化
            ShortLinkStatsRecordDTO statsRecord =
                    JSONUtil.toBean(json, ShortLinkStatsRecordDTO.class);

            // 6. 执行统计落库
            shortLinkService.saveShortLinkStats(statsRecord);

            // 7. 标记消费完成
            messageQueueIdempotentHandler.markCompleted(messageId);

            // 8. 确认消息
            acknowledge(message);

        } catch (Exception ex) {
            log.error("短链接统计消息消费失败，消息 ID：{}", messageId, ex);
            // 不 ACK，保留 Pending 状态
        }
    }

    /**
     * 确认消息消费完成
     */
    private void acknowledge(MapRecord<String, String, String> message) {

        Long acknowledged = stringRedisTemplate.opsForStream()
                .acknowledge(
                        SHORT_LINK_STATS_STREAM_TOPIC_KEY,
                        SHORT_LINK_STATS_STREAM_GROUP_KEY,
                        message.getId()
                );

        if (!Long.valueOf(1L).equals(acknowledged)) {
            log.warn("消息 ACK 未确认，消息 ID：{}", message.getId());
            return;
        }

        log.debug("消息 ACK 成功，消息 ID：{}", message.getId());
    }

}