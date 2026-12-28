package com.beyond.shortlink.common.biz.user;

import cn.hutool.json.JSONUtil;
import com.beyond.shortlink.common.convention.result.Results;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static com.beyond.shortlink.common.enums.UserErrorCodeEnum.USER_TOKEN_FAIL;

/**
 * 网关用户身份传递过滤器
 */
public class UserTransmitFilter implements Filter {

    private final String gatewaySecret;

    public UserTransmitFilter(String gatewaySecret) {

        if (!StringUtils.hasText(gatewaySecret)) {
            throw new IllegalArgumentException("网关内部凭据不能为空");
        }

        this.gatewaySecret = gatewaySecret;
    }

    @Override
    public void doFilter(
            ServletRequest servletRequest,
            ServletResponse servletResponse,
            FilterChain filterChain
    ) throws IOException, ServletException {

        HttpServletRequest request =
                (HttpServletRequest) servletRequest;

        HttpServletResponse response =
                (HttpServletResponse) servletResponse;

        try {

            // 校验请求是否持有网关内部凭据
            String secret = request.getHeader("X-Gateway-Secret");

            if (!isValidSecret(secret)) {
                reject(response, HttpServletResponse.SC_FORBIDDEN);
                return;
            }

            // 公开接口不需要设置用户上下文
            if (!isIgnore(request.getRequestURI(), request.getMethod())) {

                String userId = request.getHeader("X-User-Id");

                String username = request.getHeader("X-User-Name");

                if (!StringUtils.hasText(userId)
                        || !StringUtils.hasText(username)) {

                    reject(response, HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }

                UserInfoDTO userInfo = new UserInfoDTO();

                try {

                    userInfo.setId(Long.valueOf(userId));

                    userInfo.setUsername(
                            URLDecoder.decode(
                                    username,
                                    StandardCharsets.UTF_8
                            )
                    );

                } catch (IllegalArgumentException e) {

                    reject(response, HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }

                if (!StringUtils.hasText(userInfo.getUsername())) {
                    reject(response, HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }

                UserContext.setUser(userInfo);
            }

            filterChain.doFilter(servletRequest, servletResponse);

        } finally {

            UserContext.removeUser();
        }
    }

    /**
     * 校验网关内部凭据
     */
    private boolean isValidSecret(String secret) {

        if (!StringUtils.hasText(secret)) {
            return false;
        }

        return MessageDigest.isEqual(
                gatewaySecret.getBytes(StandardCharsets.UTF_8),
                secret.getBytes(StandardCharsets.UTF_8)
        );
    }

    /**
     * 精确匹配无需登录的公开接口
     */
    private boolean isIgnore(String requestURI, String method) {

        return ("POST".equals(method)
                && "/api/short-link/admin/v1/user/login".equals(requestURI))

                || ("GET".equals(method)
                && "/api/short-link/admin/v1/user/has-username".equals(requestURI))

                || ("POST".equals(method)
                && "/api/short-link/admin/v1/user".equals(requestURI));
    }

    /**
     * 拒绝未经验证的请求
     */
    private void reject(
            HttpServletResponse response,
            int status
    ) throws IOException {

        response.setStatus(status);

        response.setCharacterEncoding("UTF-8");

        response.setContentType("application/json;charset=UTF-8");

        response.getWriter().write(
                JSONUtil.toJsonStr(
                        Results.failure(
                                USER_TOKEN_FAIL.code(),
                                USER_TOKEN_FAIL.message()
                        )
                )
        );
    }
}
