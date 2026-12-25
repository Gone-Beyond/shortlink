package com.beyond.shortlink.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.RandomUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.beyond.shortlink.common.biz.user.UserContext;
import com.beyond.shortlink.common.convention.exception.ClientException;
import com.beyond.shortlink.common.convention.result.Result;
import com.beyond.shortlink.dao.entity.BaseDO;
import com.beyond.shortlink.dao.entity.GroupDO;
import com.beyond.shortlink.dao.mapper.GroupMapper;
import com.beyond.shortlink.dto.req.ShortLinkGroupSortReqDTO;
import com.beyond.shortlink.dto.req.ShortLinkGroupUpdateReqDTO;
import com.beyond.shortlink.dto.resp.ShortLinkGroupRespDTO;
import com.beyond.shortlink.remote.ShortLinkRemoteService;
import com.beyond.shortlink.remote.dto.resp.ShortLinkGroupCountQueryRespDTO;
import com.beyond.shortlink.service.GroupService;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.beyond.shortlink.common.constant.RedisCacheConstant.LOCK_GROUP_CREATE_KEY;

/**
 * 短链接分组接口实现层
 */
@Service
@RequiredArgsConstructor
public class GroupServiceImpl extends ServiceImpl<GroupMapper, GroupDO> implements GroupService {

    private final RedissonClient redissonClient;

    @Value("${short-link.group.max-num}")
    private Integer groupMaxNum;


    /**
     * 后续重构为 SpringCloud Feign 调用
     */
    ShortLinkRemoteService shortLinkRemoteService = new ShortLinkRemoteService() {
    };

    @Override
    public void saveGroup(String groupName) {
        saveGroup(UserContext.getUsername(), groupName);
    }

    @Override
    public void saveGroup(String username, String groupName) {

        // 1. 获取用户维度分布式锁
        RLock lock = redissonClient.getLock(
                String.format(LOCK_GROUP_CREATE_KEY, username));

        lock.lock();

        try {
            // 2. 查询当前用户未删除的分组数量
            LambdaQueryWrapper<GroupDO> queryWrapper = Wrappers.lambdaQuery(GroupDO.class)
                    .eq(GroupDO::getUsername, username)
                    .eq(GroupDO::getDelFlag, 0);

            Long groupCount = baseMapper.selectCount(queryWrapper);

            // 3. 判断是否达到分组数量上限
            if (groupCount >= groupMaxNum) {
                throw new ClientException(
                        String.format("已达到最大分组数量：%d", groupMaxNum));
            }

            // 4. 生成唯一分组标识
            String gid;

            do {
                gid = RandomUtil.randomString(6);
            } while (hasGid(username, gid));

            // 5. 创建分组
            GroupDO groupDO = GroupDO.builder()
                    .username(username)
                    .gid(gid)
                    .name(groupName)
                    .sortOrder(0)
                    .build();

            baseMapper.insert(groupDO);

        } finally {
            lock.unlock();
        }
    }



    @Override
    public List<ShortLinkGroupRespDTO> listGroup() {
        LambdaQueryWrapper<GroupDO> wrapper = Wrappers.lambdaQuery(GroupDO.class)
                .eq(GroupDO::getUsername, UserContext.getUsername())
                .eq(GroupDO::getDelFlag, 0)
                .orderByAsc(GroupDO::getSortOrder)
                .orderByDesc(BaseDO::getUpdateTime);

        List<GroupDO> groupDOList = baseMapper.selectList(wrapper);

        List<ShortLinkGroupRespDTO> result = BeanUtil.copyToList(groupDOList,
                ShortLinkGroupRespDTO.class);

        if (result.isEmpty()) {
            return result;
        }


        List<String> gidList = result.stream().map(ShortLinkGroupRespDTO::getGid).toList();

        Result<List<ShortLinkGroupCountQueryRespDTO>> countResult = shortLinkRemoteService.listGroupShortLinkCount(gidList);

        Map<String, Integer> countMap = countResult.getData().stream()
                .collect(Collectors.toMap(ShortLinkGroupCountQueryRespDTO::getGid,
                        ShortLinkGroupCountQueryRespDTO::getShortLinkCount));

        result.forEach(each ->
                each.setShortLinkCount(countMap.getOrDefault(each.getGid(), 0)
                ));


        return result;

    }

    @Override
    public void updateGroup(ShortLinkGroupUpdateReqDTO requestParam) {
        LambdaUpdateWrapper<GroupDO> wrapper = Wrappers.lambdaUpdate(GroupDO.class)
                .eq(GroupDO::getUsername, UserContext.getUsername())
                .eq(GroupDO::getGid, requestParam.getGid())
                .eq(GroupDO::getDelFlag, 0);

        GroupDO groupDO = GroupDO.builder()
                .name(requestParam.getName())
                .build();

        int updated = baseMapper.update(groupDO, wrapper);
        if (updated < 1) {
            throw new ClientException("短链接分组不存在");
        }
    }

    @Override
    public void deleteGroup(String gid) {
        LambdaUpdateWrapper<GroupDO> updateWrapper = Wrappers.lambdaUpdate(GroupDO.class)
                .eq(GroupDO::getUsername, UserContext.getUsername())
                .eq(GroupDO::getGid, gid)
                .eq(GroupDO::getDelFlag, 0);

        GroupDO groupDO = new GroupDO();
        groupDO.setDelFlag(1);

        int updated = baseMapper.update(groupDO, updateWrapper);
        if (updated < 1) {
            throw new ClientException("短链接分组不存在");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void sortGroup(List<ShortLinkGroupSortReqDTO> requestParam) {
        String username = UserContext.getUsername();

        requestParam.forEach(each -> {

            LambdaUpdateWrapper<GroupDO> wrapper = Wrappers.lambdaUpdate(GroupDO.class)
                    .eq(GroupDO::getDelFlag, 0)
                    .eq(GroupDO::getGid, each.getGid())
                    .eq(GroupDO::getUsername, username);

            GroupDO groupDO = GroupDO.builder().sortOrder(each.getSortOrder()).build();

            int updated = baseMapper.update(groupDO, wrapper);

            if (updated < 1) {
                throw new ClientException("短链接分组不存在");
            }


        });


    }

    @Override
    public void checkGroupBelongToUser(String gid) {
        boolean exists = baseMapper.exists(Wrappers.lambdaQuery(GroupDO.class)
                .eq(GroupDO::getGid, gid)
                .eq(GroupDO::getUsername, UserContext.getUsername())
                .eq(GroupDO::getDelFlag, 0));
        if (!exists) {
            throw new ClientException("短链接分组不存在");
        }
    }

    @Override
    public List<String> listGroupIds() {
        return baseMapper.selectList(
                        Wrappers.lambdaQuery(GroupDO.class)
                                .select(GroupDO::getGid)
                                .eq(GroupDO::getUsername,
                                        UserContext.getUsername())
                                .eq(GroupDO::getDelFlag, 0))
                .stream()
                .map(GroupDO::getGid)
                .toList();
    }

    private boolean hasGid(String username, String gid) {
        return baseMapper
                .exists(Wrappers.lambdaQuery(GroupDO.class)
                        .eq(GroupDO::getUsername, username)
                        .eq(GroupDO::getGid, gid));
    }


}

