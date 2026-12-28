package com.beyond.shortlink.config;

import com.beyond.shortlink.common.biz.user.UserFlowRiskControlFilter;
import com.beyond.shortlink.common.biz.user.UserTransmitFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 用户配置自动装配
 */
@Configuration
public class UserConfiguration {

    @Bean
    public FilterRegistrationBean<UserTransmitFilter> globalUserTransmitFilter(
            @Value("${short-link.gateway.secret}") String gatewaySecret) {
        FilterRegistrationBean<UserTransmitFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new UserTransmitFilter(gatewaySecret));
        registration.addUrlPatterns("/*");
        registration.setOrder(0);
        return registration;
    }

    /**
     * 用户请求流量风控过滤器
     */
    @Bean
    @ConditionalOnProperty(
            name = "short-link.flow-limit.enable",
            havingValue = "true"
    )
    public FilterRegistrationBean<UserFlowRiskControlFilter>
    globalUserFlowRiskControlFilter(
            StringRedisTemplate stringRedisTemplate,
            UserFlowRiskControlConfiguration userFlowRiskControlConfiguration) {

        FilterRegistrationBean<UserFlowRiskControlFilter> registration =
                new FilterRegistrationBean<>();

        registration.setFilter(
                new UserFlowRiskControlFilter(
                        stringRedisTemplate,
                        userFlowRiskControlConfiguration
                )
        );

        registration.addUrlPatterns("/*");
        registration.setOrder(10);

        return registration;
    }
}