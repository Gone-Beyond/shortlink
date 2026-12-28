package com.beyond.shortlink.dto.biz;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 短链接访问统计消息
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShortLinkStatsRecordDTO {

    /**
     * 访问事件唯一标识
     * 同一次访问产生的消息在重复投递时保持不变
     */
    private String eventId;

    /**
     * 完整短链接
     */
    private String fullShortUrl;

    /**
     * 用户唯一访问标识
     */
    private String uv;

    /**
     * 是否首次访问
     */
    private Boolean uvFirstFlag;

    /**
     * IP 是否首次访问
     */
    private Boolean uipFirstFlag;

    /**
     * 当日用户是否首次访问
     */
    private Boolean dailyUvFirstFlag;

    /**
     * 当日 IP 是否首次访问
     */
    private Boolean dailyUipFirstFlag;

    /**
     * 用户真实 IP
     */
    private String remoteAddr;

    /**
     * 操作系统
     */
    private String os;

    /**
     * 浏览器
     */
    private String browser;

    /**
     * 设备类型
     */
    private String device;

    /**
     * 网络类型
     */
    private String network;

    /**
     * 实际访问时间戳（毫秒）
     */
    private Long accessTime;
}