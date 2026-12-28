package com.beyond.shortlink.mq.producer;

import cn.hutool.json.JSONUtil;
import com.beyond.shortlink.dto.biz.ShortLinkStatsRecordDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;

import static com.beyond.shortlink.common.constant.RedisKeyConstant.SHORT_LINK_STATS_STREAM_TOPIC_KEY;


@Slf4j
@Profile("!rocketmq")
@Component
@RequiredArgsConstructor
public class ShortLinkStatsSaveProducer implements ShortLinkStatsProducer {

    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public void send(ShortLinkStatsRecordDTO statsRecord){

        String json = JSONUtil.toJsonStr(statsRecord);

        Map<String, String> message = Map.of("statsRecord", json);

        RecordId recordId = stringRedisTemplate.opsForStream()
                .add(SHORT_LINK_STATS_STREAM_TOPIC_KEY, message);

        // 4. 判断消息是否发送成功
        if (recordId == null) {
            throw new IllegalStateException("短链接访问统计消息发送失败");
        }

        log.debug("短链接访问统计消息发送成功，消息 ID：{}", recordId);
    }




}
