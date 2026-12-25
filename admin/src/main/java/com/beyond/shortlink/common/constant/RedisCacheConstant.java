

package com.beyond.shortlink.common.constant;

/**
 * 短链接后管 Redis 缓存常量类
 */
public class RedisCacheConstant {

    /**
     * 用户注册分布式锁
     */
    public static final String LOCK_USER_REGISTER_KEY = "short-link:lock:user-register:%s";

    /**
     * 分组创建分布式锁
     */
    public static final String LOCK_GROUP_CREATE_KEY = "short-link:lock:group-create:%s";

    /**
     * 用户登录缓存标识
     */
    public static final String USER_LOGIN_KEY = "short-link:login:";

    /**
     * 用户请求流量限制计数器
     */
    public static final String USER_FLOW_RISK_CONTROL_KEY =
            "short-link:user-flow-risk-control:%s";
}
