package com.beyond.shortlink.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.data.redis.core.ReactiveHashOperations;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TokenValidateGatewayFilterFactoryTest {

    private ReactiveStringRedisTemplate redisTemplate;

    private ReactiveHashOperations<String, String, String> hashOperations;

    private GatewayFilter filter;

    private GatewayFilterChain chain;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {

        redisTemplate = mock(ReactiveStringRedisTemplate.class);

        hashOperations = mock(ReactiveHashOperations.class);

        when(redisTemplate.<String, String>opsForHash())
                .thenReturn(hashOperations);

        TokenValidateGatewayFilterFactory factory =
                new TokenValidateGatewayFilterFactory(
                        redisTemplate,
                        new ObjectMapper(),
                        "test-gateway-secret"
                );

        filter = factory.apply(
                new TokenValidateGatewayFilterFactory.Config()
        );

        chain = mock(GatewayFilterChain.class);

        when(chain.filter(any())).thenReturn(Mono.empty());
    }

    @Test
    void missingTokenIsRejected() {

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest
                        .get("/api/short-link/admin/v1/group")
                        .build()
        );

        filter.filter(exchange, chain)
                .block(Duration.ofSeconds(2));

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode()
        );

        verifyNoInteractions(hashOperations);

        verifyNoInteractions(chain);
    }

    @Test
    void expiredTokenIsRejected() {

        when(hashOperations.get("short-link:login:alice", "token"))
                .thenReturn(Mono.empty());

        var exchange = authenticatedExchange();

        filter.filter(exchange, chain)
                .block(Duration.ofSeconds(2));

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode()
        );

        verifyNoInteractions(chain);
    }

    @Test
    void validTokenInjectsTrustedIdentity() {

        when(hashOperations.get("short-link:login:alice", "token"))
                .thenReturn(Mono.just(
                        """
                        {"id":123,"username":"alice"}
                        """
                ));

        var exchange = authenticatedExchange();

        GatewayFilterChain downstream = forwarded -> {

            var headers = forwarded.getRequest().getHeaders();

            assertEquals("123", headers.getFirst("X-User-Id"));

            assertEquals("alice", headers.getFirst("X-User-Name"));

            assertEquals(
                    "test-gateway-secret",
                    headers.getFirst("X-Gateway-Secret")
            );

            assertEquals(
                    "127.0.0.1",
                    headers.getFirst("X-Client-Ip")
            );

            assertNull(headers.getFirst("token"));

            return Mono.empty();
        };

        filter.filter(exchange, downstream)
                .block(Duration.ofSeconds(2));

        assertNull(exchange.getResponse().getStatusCode());
    }

    @Test
    void redisFailureReturns503() {

        when(hashOperations.get("short-link:login:alice", "token"))
                .thenReturn(Mono.error(
                        new IllegalStateException("模拟Redis异常")
                ));

        var exchange = authenticatedExchange();

        filter.filter(exchange, chain)
                .block(Duration.ofSeconds(2));

        assertEquals(
                HttpStatus.SERVICE_UNAVAILABLE,
                exchange.getResponse().getStatusCode()
        );

        verifyNoInteractions(chain);
    }

    @Test
    void publicEndpointDoesNotQueryRedis() {

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest
                        .post("/api/short-link/admin/v1/user/login")
                        .remoteAddress(
                                new InetSocketAddress("127.0.0.1", 12345)
                        )
                        .header("X-User-Id", "999")
                        .build()
        );

        GatewayFilterChain downstream = forwarded -> {

            assertNull(
                    forwarded.getRequest()
                            .getHeaders()
                            .getFirst("X-User-Id")
            );

            return Mono.empty();
        };

        filter.filter(exchange, downstream)
                .block(Duration.ofSeconds(2));

        verifyNoInteractions(hashOperations);

        assertNull(exchange.getResponse().getStatusCode());
    }

    private MockServerWebExchange authenticatedExchange() {

        return MockServerWebExchange.from(
                MockServerHttpRequest
                        .get("/api/short-link/admin/v1/group")
                        .remoteAddress(
                                new InetSocketAddress("127.0.0.1", 12345)
                        )
                        .header("username", "alice")
                        .header("token", "token")
                        .header("X-User-Id", "999")
                        .header("X-User-Name", "other")
                        .build()
        );
    }
}
