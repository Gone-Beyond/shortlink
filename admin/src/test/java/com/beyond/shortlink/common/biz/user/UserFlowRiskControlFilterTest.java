package com.beyond.shortlink.common.biz.user;

import com.beyond.shortlink.config.UserFlowRiskControlConfiguration;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserFlowRiskControlFilterTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final UserFlowRiskControlFilter filter;

    UserFlowRiskControlFilterTest() {
        var config = new UserFlowRiskControlConfiguration();
        config.setTimeWindow(10);
        config.setMaxAccessCount(20L);
        filter = new UserFlowRiskControlFilter(redis, config);
    }

    @AfterEach
    void clearContext() {
        UserContext.removeUser();
    }

    private void countFor(String identity, Long count) {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(),
                eq(List.of("short-link:user-flow-risk-control:" + identity)), eq("10")))
                .thenReturn(count);
    }

    @Test
    void allowsTwentiethRequestForLoggedInUser() throws Exception {
        var user = new UserInfoDTO();
        user.setUsername("alice");
        UserContext.setUser(user);
        countFor("user:alice", 20L);
        filter.doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
    }

    @Test
    void rejectsTwentyFirstRequestByAnonymousIp() throws Exception {
        request.setRemoteAddr("192.0.2.1");
        countFor("ip:192.0.2.1", 21L);
        filter.doFilter(request, response, chain);
        assertEquals(429, response.getStatus());
        assertTrue(response.getContentAsString().contains("A000300"));
        verifyNoInteractions(chain);
    }

    @Test
    void missingCounterStopsRequest() throws Exception {
        countFor("ip:127.0.0.1", null);
        filter.doFilter(request, response, chain);
        assertEquals(503, response.getStatus());
        verifyNoInteractions(chain);
    }
}
