package com.beyond.shortlink.mq.producer;

import com.beyond.shortlink.dto.biz.ShortLinkStatsRecordDTO;

public interface ShortLinkStatsProducer {

    /**
     * 发送短链接访问统计事件
     *
     * @param record 用户访问短链接产生的统计事件
     */
    void send(ShortLinkStatsRecordDTO record);
}
