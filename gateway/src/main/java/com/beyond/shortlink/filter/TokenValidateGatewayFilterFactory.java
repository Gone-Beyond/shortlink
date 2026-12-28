package com.beyond.shortlink.filter;

import com.beyond.shortlink.dto.UserInfoDTO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static com.beyond.shortlink.common.constant.RedisCacheConstant.USER_LOGIN_KEY;

/**
 * 短链接后管服务登录鉴权过滤器
 */
@Component
public class TokenValidateGatewayFilterFactory
        extends AbstractGatewayFilterFactory<TokenValidateGatewayFilterFactory.Config> {

    private final ReactiveStringRedisTemplate redisTemplate;

    private final ObjectMapper objectMapper;

    private final String gatewaySecret;

    private static final String USER_ID_HEADER = "X-User-Id";

    private static final String USER_NAME_HEADER = "X-User-Name";

    private static final String CLIENT_IP_HEADER = "X-Client-Ip";

    private static final String GATEWAY_SECRET_HEADER = "X-Gateway-Secret";

    public TokenValidateGatewayFilterFactory(
            ReactiveStringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${short-link.gateway.secret}") String gatewaySecret) {

        super(Config.class);

        if (!StringUtils.hasText(gatewaySecret)) {
            throw new IllegalArgumentException("网关内部凭据不能为空");
        }

        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.gatewaySecret = gatewaySecret;
    }

    /**
     * 创建路由鉴权过滤器
     */
    @Override
    public GatewayFilter apply(Config config) {

        return (exchange, chain) -> {

            ServerHttpRequest request = exchange.getRequest();

            String path = request.getURI().getRawPath();

            HttpMethod method = request.getMethod();

            // 公开接口无需查询登录信息
            if (isWhiteList(path, method)) {
                return forward(exchange, chain, null);
            }

            String username = getSingleHeader(
                    request.getHeaders(),
                    "username"
            );

            String token = getSingleHeader(
                    request.getHeaders(),
                    "token"
            );

            // 缺少登录凭证，直接拒绝
            if (!StringUtils.hasText(username)
                    || !StringUtils.hasText(token)) {
                return unauthorized(exchange);
            }

            String loginKey = USER_LOGIN_KEY + username;

            // Redis Hash 查询登录信息
            return redisTemplate
                    .<String, String>opsForHash()
                    .get(loginKey, token)

                    // 将 Redis JSON 转换为用户身份
                    .map(this::parseUserInfo)

                    // 校验缓存中的身份与请求一致
                    .filter(user -> user.id() != null
                            && username.equals(user.username()))

                    // 将查询不到的情况显式转换为空身份
                    .map(Optional::of)
                    .defaultIfEmpty(Optional.empty())

                    // Redis 故障或缓存格式异常时拒绝请求
                    .onErrorMap(AuthServiceException::new)

                    .flatMap(user -> {

                        if (user.isEmpty()) {
                            return unauthorized(exchange);
                        }

                        return forward(exchange, chain, user.get());
                    })

                    .onErrorResume(
                            AuthServiceException.class,
                            e -> serviceUnavailable(exchange)
                    );
        };
    }

    /**
     * 精确匹配公开接口
     */
    private boolean isWhiteList(String path, HttpMethod method) {

        return (HttpMethod.POST.equals(method)
                && "/api/short-link/admin/v1/user/login".equals(path))

                || (HttpMethod.GET.equals(method)
                && "/api/short-link/admin/v1/user/has-username".equals(path))

                || (HttpMethod.POST.equals(method)
                && "/api/short-link/admin/v1/user".equals(path));
    }

    /**
     * 一个登录凭证只允许出现一次
     */
    private String getSingleHeader(HttpHeaders headers, String name) {

        List<String> values = headers.get(name);

        if (values == null || values.size() != 1) {
            return null;
        }

        return values.get(0);
    }

    /**
     * 解析 Redis 中的登录身份
     */
    private UserInfoDTO parseUserInfo(String json) {

        try {
            return objectMapper.readValue(json, UserInfoDTO.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("登录缓存数据格式异常", e);
        }
    }

    /**
     * 构建可信内部请求并转发
     */
    private Mono<Void> forward(
            ServerWebExchange exchange,
            GatewayFilterChain chain,
            UserInfoDTO userInfo) {

        ServerHttpRequest request = exchange.getRequest();

        InetSocketAddress remoteAddress = request.getRemoteAddress();

        if (remoteAddress == null || remoteAddress.getAddress() == null) {
            return serviceUnavailable(exchange);
        }

        String clientIp = remoteAddress.getAddress().getHostAddress();

        ServerHttpRequest newRequest = request.mutate()
                .headers(headers -> {

                    // 清除客户端可能传入的内部身份信息
                    headers.remove(USER_ID_HEADER);
                    headers.remove(USER_NAME_HEADER);
                    headers.remove(CLIENT_IP_HEADER);
                    headers.remove(GATEWAY_SECRET_HEADER);

                    // 登录凭证已由网关校验，下游不再使用
                    headers.remove("username");
                    headers.remove("token");

                    // 所有请求都携带网关内部凭据和客户端 IP
                    headers.set(GATEWAY_SECRET_HEADER, gatewaySecret);
                    headers.set(CLIENT_IP_HEADER, clientIp);

                    // 认证通过后注入用户身份
                    if (userInfo != null) {

                        headers.set(
                                USER_ID_HEADER,
                                userInfo.id().toString()
                        );

                        headers.set(
                                USER_NAME_HEADER,
                                URLEncoder.encode(
                                        userInfo.username(),
                                        StandardCharsets.UTF_8
                                )
                        );
                    }
                })
                .build();

        ServerWebExchange newExchange = exchange.mutate()
                .request(newRequest)
                .build();

        return chain.filter(newExchange);
    }

    /**
     * 登录凭证无效
     */
    private Mono<Void> unauthorized(ServerWebExchange exchange) {

        return writeJson(
                exchange,
                HttpStatus.UNAUTHORIZED,
                """
                {"code":"A000200","message":"用户Token验证失败"}
                """
        );
    }

    /**
     * 鉴权服务异常
     */
    private Mono<Void> serviceUnavailable(ServerWebExchange exchange) {

        return writeJson(
                exchange,
                HttpStatus.SERVICE_UNAVAILABLE,
                """
                {"code":"B000001","message":"鉴权服务暂时不可用"}
                """
        );
    }

    /**
     * 写入统一 JSON 响应
     */
    private Mono<Void> writeJson(
            ServerWebExchange exchange,
            HttpStatus status,
            String json) {

        ServerHttpResponse response = exchange.getResponse();

        response.setStatusCode(status);

        response.getHeaders().setContentType(
                MediaType.APPLICATION_JSON
        );

        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);

        return response.writeWith(
                Mono.just(response.bufferFactory().wrap(bytes))
        );
    }

    /**
     * 网关过滤器配置
     */
    public static class Config {
    }

    /**
     * 区分鉴权阶段异常和下游业务异常
     */
    private static class AuthServiceException extends RuntimeException {

        public AuthServiceException(Throwable cause) {
            super(cause);
        }
    }
}
