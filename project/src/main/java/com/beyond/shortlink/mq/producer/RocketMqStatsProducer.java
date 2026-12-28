package com.beyond.shortlink.mq.producer;

import cn.hutool.json.JSONUtil;
import com.beyond.shortlink.dto.biz.ShortLinkStatsRecordDTO;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

@Component
@Profile("rocketmq")
public class RocketMqStatsProducer implements ShortLinkStatsProducer {

    private final RocketMQTemplate template;

    private final String topic;

    public RocketMqStatsProducer(
            RocketMQTemplate template,
            @Value("${short-link.stats.topic}") String topic) {

        this.template = template;
        this.topic = topic;
    }

    /**
     * 将访问统计事件发送至 RocketMQ
     *
     * @param record 短链接访问统计事件
     */
    @Override
    public void send(ShortLinkStatsRecordDTO record) {

        var message = MessageBuilder
                .withPayload(JSONUtil.toJsonStr(record))
                .setHeader(
                        RocketMQHeaders.KEYS,
                        record.getEventId()
                )
                .build();

        SendResult result = template.syncSend(topic, message);

        if (result == null
                || result.getSendStatus() != SendStatus.SEND_OK) {

            throw new IllegalStateException(
                    "统计消息发送未确认 " + record.getEventId()
            );
        }
    }
}