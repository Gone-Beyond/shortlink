package com.beyond.shortlink;

import com.beyond.shortlink.common.convention.exception.ClientException;
import com.beyond.shortlink.dao.entity.UserDO;
import com.beyond.shortlink.dao.mapper.UserMapper;
import com.beyond.shortlink.dto.req.UserLoginReqDTO;
import com.beyond.shortlink.service.impl.UserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;

import static com.beyond.shortlink.common.constant.RedisCacheConstant.USER_LOGIN_KEY;
import static java.util.concurrent.TimeUnit.DAYS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserLoginTest {
    private final String key = USER_LOGIN_KEY + "alice";
    private final UserMapper mapper = mock(UserMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final HashOperations<String, Object, Object> sessions = mock(HashOperations.class);
    private final UserServiceImpl service = new UserServiceImpl(null, null, redis, null);
    private final UserLoginReqDTO request = new UserLoginReqDTO();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        request.setUsername("alice");
        request.setPassword("example");
        when(redis.opsForHash()).thenReturn(sessions);
    }

    @Test
    void invalidCredentialsCannotReadSession() {
        assertThrows(ClientException.class, () -> service.login(request));
        verifyNoInteractions(redis, sessions);
    }

    @Test
    void existingSessionIsRenewed() {
        when(mapper.selectOne(any())).thenReturn(new UserDO());
        when(sessions.keys(key)).thenReturn(Set.of("existing"));
        when(redis.expire(key, 30L, DAYS)).thenReturn(true);
        assertEquals("existing", service.login(request).getToken());
        verify(redis).expire(key, 30L, DAYS);
        verify(sessions, never()).put(any(), any(), any());
    }

    @Test
    void sessionExpiredDuringRenewalIsReplaced() {
        when(mapper.selectOne(any())).thenReturn(new UserDO());
        when(sessions.keys(key)).thenReturn(Set.of("expired"));
        when(redis.expire(key, 30L, DAYS)).thenReturn(false, true);
        String token = service.login(request).getToken();
        assertNotEquals("expired", token);
        verify(sessions).put(eq(key), eq(token), anyString());
        verify(redis, times(2)).expire(key, 30L, DAYS);
    }
}
