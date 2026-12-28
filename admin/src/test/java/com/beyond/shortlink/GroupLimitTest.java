package com.beyond.shortlink;

import com.beyond.shortlink.common.convention.exception.ClientException;
import com.beyond.shortlink.dao.entity.GroupDO;
import com.beyond.shortlink.dao.mapper.GroupMapper;
import com.beyond.shortlink.remote.ShortLinkRemoteService;
import com.beyond.shortlink.service.impl.GroupServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.test.util.ReflectionTestUtils;

import static com.beyond.shortlink.common.constant.RedisCacheConstant.LOCK_GROUP_CREATE_KEY;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class GroupLimitTest {
    private final GroupMapper mapper = mock(GroupMapper.class);
    private final RedissonClient client = mock(RedissonClient.class);
    private final RLock lock = mock(RLock.class);
    private final ShortLinkRemoteService shortLinkRemoteService = mock(ShortLinkRemoteService.class);
    private final GroupServiceImpl service = new GroupServiceImpl(client, shortLinkRemoteService);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "groupMaxNum", 20);
        when(client.getLock(String.format(LOCK_GROUP_CREATE_KEY, "alice"))).thenReturn(lock);
    }

    @Test
    void createsTwentiethGroupInsideUserLock() {
        when(mapper.selectCount(any())).thenReturn(19L);
        service.saveGroup("alice", "last");
        var order = inOrder(lock, mapper);
        order.verify(lock).lock();
        order.verify(mapper).selectCount(any());
        order.verify(mapper).insert(any(GroupDO.class));
        order.verify(lock).unlock();
    }

    @Test
    void rejectsAtOrAboveLimitAndReleasesLock() {
        when(mapper.selectCount(any())).thenReturn(20L, 21L);
        assertThrows(ClientException.class, () -> service.saveGroup("alice", "extra"));
        assertThrows(ClientException.class, () -> service.saveGroup("alice", "extra"));
        verify(mapper, never()).insert(any(GroupDO.class));
        verify(lock, times(2)).unlock();
    }
}
