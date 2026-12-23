package com.beyond.shortlink.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 用户请求流量风控配置
 */
@Data
@Component
@ConfigurationProperties(prefix = "short-link.flow-limit")
public class UserFlowRiskControlConfiguration {

    /**
     * 是否开启流量控制
     */
    private boolean enable;

    /**
     * 限流时间窗口，单位秒
     */
    private Integer timeWindow;

    /**
     * 时间窗口内最大访问次数
     */
    private Long maxAccessCount;
}