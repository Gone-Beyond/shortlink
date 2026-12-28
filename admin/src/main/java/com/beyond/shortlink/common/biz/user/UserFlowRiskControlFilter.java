package com.beyond.shortlink.common.biz.user;

import cn.hutool.json.JSONUtil;
import com.beyond.shortlink.common.convention.result.Results;
import com.beyond.shortlink.config.UserFlowRiskControlConfiguration;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.Collections;
import java.util.Optional;

import static com.beyond.shortlink.common.constant.RedisCacheConstant.USER_FLOW_RISK_CONTROL_KEY;
import static com.beyond.shortlink.common.enums.UserErrorCodeEnum.FLOW_LIMIT_ERROR;

@Slf4j
@RequiredArgsConstructor
public class UserFlowRiskControlFilter implements Filter {

    private final StringRedisTemplate stringRedisTemplate;

    private final UserFlowRiskControlConfiguration userFlowRiskControlConfiguration;

    /*用户请求限流lua脚本
    * */
    private static final DefaultRedisScript<Long> FLOW_LIMIT_SCRIPT;

    static {
        FLOW_LIMIT_SCRIPT = new DefaultRedisScript<>();
        FLOW_LIMIT_SCRIPT.setLocation(
                new ClassPathResource("lua/user_flow_risk_control.lua")
        );
        FLOW_LIMIT_SCRIPT.setResultType(Long.class);
    }


    @Override
    public void doFilter(ServletRequest servletRequest,
                         ServletResponse servletResponse,
                         FilterChain filterChain) throws IOException, ServletException {

        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse httpResponse = (HttpServletResponse) servletResponse;

        String clientIp = request.getHeader("X-Client-Ip");
        if (!StringUtils.hasText(clientIp)) {
            clientIp = request.getRemoteAddr();
        }

        String identity = Optional.ofNullable(UserContext.getUsername())
                .map(username -> "user:" + username)
                .orElse("ip:" + clientIp);

        String key = String.format(USER_FLOW_RISK_CONTROL_KEY, identity);

        Long count;

        try {
            count = stringRedisTemplate.execute(
                    FLOW_LIMIT_SCRIPT,
                    Collections.singletonList(key),
                    userFlowRiskControlConfiguration.getTimeWindow().toString()
            );
        } catch (DataAccessException e) {
           log.error("执行用户请求限流失败", e);
           httpResponse.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
           return;
        }


        // 5. Redis 未返回有效结果
        if (count == null) {
            httpResponse.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return;
        }

        // 6. 判断是否超过访问次数限制
        if (count > userFlowRiskControlConfiguration.getMaxAccessCount()) {
            returnJson(httpResponse);
            return;
        }

        // 7. 放行
        filterChain.doFilter(servletRequest, servletResponse);

    }

    /**
     * 返回限流异常信息
     */
    private void returnJson(HttpServletResponse response) throws IOException {
        response.setStatus(429);
        response.setContentType("application/json;charset=UTF-8");

        response.getWriter().write(
                JSONUtil.toJsonStr(
                        Results.failure(
                                FLOW_LIMIT_ERROR.code(),
                                FLOW_LIMIT_ERROR.message()
                        )
                )
        );
    }
}
