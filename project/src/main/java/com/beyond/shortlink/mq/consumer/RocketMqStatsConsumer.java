package com.beyond.shortlink.mq.consumer;

import cn.hutool.json.JSONUtil;
import com.beyond.shortlink.dto.biz.ShortLinkStatsRecordDTO;
import com.beyond.shortlink.service.ShortLinkService;
import lombok.RequiredArgsConstructor;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@Profile("rocketmq")
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = "${short-link.stats.topic}",
        consumerGroup = "${short-link.stats.consumer-group}",
        maxReconsumeTimes = 3,
        consumeThreadNumber = 4,
        consumeThreadMax = 4
)
public class RocketMqStatsConsumer
        implements RocketMQListener<String> {

    private final ShortLinkService shortLinkService;

    /**
     * 消费短链接访问统计事件
     *
     * @param json 访问统计消息
     */
    @Override
    public void onMessage(String json) {

        ShortLinkStatsRecordDTO event = JSONUtil.toBean(
                json,
                ShortLinkStatsRecordDTO.class
        );

        if (event == null
                || !StringUtils.hasText(event.getEventId())
                || !StringUtils.hasText(event.getFullShortUrl())
                || event.getAccessTime() == null) {

            throw new IllegalArgumentException(
                    "统计事件缺少必填字段"
            );
        }

        shortLinkService.saveShortLinkStats(event);
    }
}