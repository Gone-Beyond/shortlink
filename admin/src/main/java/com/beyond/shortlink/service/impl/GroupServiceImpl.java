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
import org.springframework.dao.DuplicateKeyException;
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

    /**
     * 随机生成分组标识的最大尝试次数
     */
    private static final int GID_MAX_RETRY = 5;

    private final RedissonClient redissonClient;
    private final ShortLinkRemoteService shortLinkRemoteService;

    @Value("${short-link.group.max-num}")
    private Integer groupMaxNum;

    @Override
    public void saveGroup(String groupName) {
        saveGroup(UserContext.getUsername(), groupName);
    }

    /**
     * 为指定用户创建短链接分组。
     *
     * @param username  用户名
     * @param groupName 分组名称
     */
    @Override
    public void saveGroup(String username, String groupName) {

        // 同一个用户串行创建分组，防止并发突破数量上限
        RLock lock = redissonClient.getLock(
                String.format(LOCK_GROUP_CREATE_KEY, username)
        );

        lock.lock();

        try {

            // 1. 查询当前用户有效分组数量
            LambdaQueryWrapper<GroupDO> queryWrapper =
                    Wrappers.lambdaQuery(GroupDO.class)
                            .eq(GroupDO::getUsername, username)
                            .eq(GroupDO::getDelFlag, 0);

            Long groupCount = baseMapper.selectCount(queryWrapper);

            // 2. 校验分组数量上限
            if (groupCount >= groupMaxNum) {
                throw new ClientException(
                        String.format(
                                "已达到最大分组数量：%d",
                                groupMaxNum
                        )
                );
            }

            // 3. 生成随机 gid，交给数据库唯一索引处理并发冲突
            for (int i = 0; i < GID_MAX_RETRY; i++) {

                String gid = RandomUtil.randomString(6);

                GroupDO groupDO = GroupDO.builder()
                        .username(username)
                        .gid(gid)
                        .name(groupName)
                        .sortOrder(0)
                        .build();

                try {

                    baseMapper.insert(groupDO);

                    // 创建成功，结束重试
                    return;

                } catch (DuplicateKeyException ex) {

                    // 只对 gid 冲突进行重试
                    // 其他唯一约束冲突应当保留原始异常
                    if (!isGidConflict(ex)) {
                        throw ex;
                    }
                }
            }

            // 4. 多次生成失败，避免无限循环
            throw new ClientException(
                    "分组标识生成失败，请稍后重试"
            );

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


    /**
     * 判断数据库唯一约束冲突是否来自 gid 唯一索引。
     *
     * @param ex 数据库重复键异常
     * @return 是否为 gid 冲突
     */
    private boolean isGidConflict(DuplicateKeyException ex) {

        String message = ex.getMostSpecificCause().getMessage();

        return message != null && message.contains("uk_gid");
    }


}

