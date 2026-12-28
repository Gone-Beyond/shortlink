package com.beyond.shortlink.service.impl;


import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.date.Week;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.ArrayUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.beyond.shortlink.common.constant.RedisKeyConstant;
import com.beyond.shortlink.common.convention.exception.ClientException;
import com.beyond.shortlink.common.convention.exception.ServiceException;
import com.beyond.shortlink.common.enums.ValidDateTypeEnum;
import com.beyond.shortlink.config.GotoDomainWhiteListConfiguration;
import com.beyond.shortlink.dao.entity.*;
import com.beyond.shortlink.dao.mapper.*;
import com.beyond.shortlink.dto.biz.ShortLinkStatsRecordDTO;
import com.beyond.shortlink.dto.req.ShortLinkCreateReqDTO;
import com.beyond.shortlink.dto.req.ShortLinkPageReqDTO;
import com.beyond.shortlink.dto.req.ShortLinkUpdateReqDTO;
import com.beyond.shortlink.dto.resp.ShortLinkCreateRespDTO;
import com.beyond.shortlink.dto.resp.ShortLinkGroupCountQueryRespDTO;
import com.beyond.shortlink.dto.resp.ShortLinkPageRespDTO;
import com.beyond.shortlink.mq.producer.ShortLinkStatsProducer;
import com.beyond.shortlink.service.ShortLinkService;
import com.beyond.shortlink.toolkit.HashUtil;
import com.beyond.shortlink.toolkit.LinkUtil;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.URI;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static com.beyond.shortlink.common.constant.RedisKeyConstant.*;
import static com.beyond.shortlink.common.constant.ShortLinkConstant.AMAP_REMOTE_URL;

/**
 * 短链接接口实现层
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShortLinkServiceImpl extends ServiceImpl<LinkMapper, LinkDO> implements ShortLinkService {

    // ==================== 常量与依赖 ====================



    @Value("${short-link.stats.stream-enabled:false}")
    private boolean statsStreamEnabled;

    /**
     * 原子完成每日去重和过期时间设置，避免只写入集合却未设置过期时间
     */
    private static final DefaultRedisScript<Long> DAILY_STATS_SCRIPT = new DefaultRedisScript<>(
            "local added = redis.call('SADD', KEYS[1], ARGV[1]); " +
                    "redis.call('EXPIREAT', KEYS[1], ARGV[2]); return added", Long.class);

    private final ShortLinkStatsProducer shortLinkStatsSaveProducer;
    private final JdbcTemplate jdbcTemplate;
    private final RBloomFilter<String> shortUriCreateCachePenetrationBloomFilter;
    private final LinkGotoMapper linkGotoMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;
    private final LinkAccessStatsMapper linkAccessStatsMapper;
    private final LinkLocaleStatsMapper linkLocaleStatsMapper;
    private final LinkOsStatsMapper linkOsStatsMapper;
    private final LinkBrowserStatsMapper linkBrowserStatsMapper;
    private final LinkDeviceStatsMapper linkDeviceStatsMapper;
    private final LinkNetworkStatsMapper linkNetworkStatsMapper;
    private final LinkAccessLogsMapper linkAccessLogsMapper;
    private final LinkStatsTodayMapper linkStatsTodayMapper;
    private final TransactionTemplate transactionTemplate;
    private final GotoDomainWhiteListConfiguration gotoDomainWhiteListConfiguration;

    @Value("${short-link.stats.locale.amap-key}")
    private String statsLocaleAmapKey;

    @Value("${short-link.domain.default}")
    private String createShortLinkDefaultDomain;

    // ==================== 1. 创建短链接 ====================

    @Transactional(rollbackFor = Exception.class)
    @Override
    public ShortLinkCreateRespDTO createShortLink(ShortLinkCreateReqDTO requestParam) {

        verifyWhiteList(requestParam.getOriginUrl());
        String shortUri = generateSuffix(requestParam);
        String fullShortUrl = createShortLinkDefaultDomain + "/" + shortUri;

        LinkDO linkDO = BeanUtil.toBean(requestParam, LinkDO.class);
        linkDO.setDomain(createShortLinkDefaultDomain);
        linkDO.setShortUri(shortUri);
        linkDO.setFullShortUrl(fullShortUrl);
        linkDO.setEnableStatus(0);
        linkDO.setFavicon(getFavicon(requestParam.getOriginUrl()));

        LinkGotoDO linkGotoDO = LinkGotoDO.builder()
                .gid(requestParam.getGid())
                .fullShortUrl(fullShortUrl)
                .build();

        try {
            baseMapper.insert(linkDO);
            linkGotoMapper.insert(linkGotoDO);
        } catch (DuplicateKeyException ex) {

            LambdaQueryWrapper<LinkGotoDO> wrapper = Wrappers.lambdaQuery(LinkGotoDO.class)
                    .eq(LinkGotoDO::getFullShortUrl, fullShortUrl);

            if (linkGotoMapper.selectOne(wrapper) != null) {
                // 库里有、布隆里没有：补进布隆，下次生成直接跳过
                shortUriCreateCachePenetrationBloomFilter.add(fullShortUrl);
            }
            log.warn("短链接：{} 重复入库", fullShortUrl);
            throw new ServiceException("短链接生成重复");


        }

        shortUriCreateCachePenetrationBloomFilter.add(fullShortUrl);
        long cacheValidTime = LinkUtil.getLinkCacheValidTime(linkDO.getValidDate());
        if (cacheValidTime > 0) {
            stringRedisTemplate.opsForValue().set(
                    String.format(GOTO_SHORT_LINK_KEY, fullShortUrl),
                    linkDO.getOriginUrl(),
                    cacheValidTime,
                    TimeUnit.MILLISECONDS);
        }
        return ShortLinkCreateRespDTO.builder()
                .gid(requestParam.getGid())
                .originUrl(requestParam.getOriginUrl())
                .fullShortUrl(fullShortUrl)
                .build();
    }

    // ==================== 2. 查询短链接 ====================

    @Override
    public IPage<ShortLinkPageRespDTO> pageShortLink(ShortLinkPageReqDTO requestParam) {
        Page<ShortLinkPageRespDTO> page = new Page<>(requestParam.getCurrent(), requestParam.getSize());
        return baseMapper.selectLinkPage(page, requestParam.getGid(), LocalDate.now(), requestParam.getOrderTag());
    }

    @Override
    public List<ShortLinkGroupCountQueryRespDTO> listGroupShortLinkCount(List<String> requestParam) {
        QueryWrapper<LinkDO> queryWrapper = Wrappers.query(new LinkDO())
                .select("gid as gid, count(*) as shortLinkCount")
                .in("gid", requestParam)
                .eq("enable_status", 0)
                .eq("del_flag", 0)
                .groupBy("gid");
        List<Map<String, Object>> shortLinkList = baseMapper.selectMaps(queryWrapper);
        return BeanUtil.copyToList(shortLinkList, ShortLinkGroupCountQueryRespDTO.class);
    }

    // ==================== 3. 修改短链接 ====================


    //FIXME 个人感悟
    // runner1 ----------
    // runner2 ----------
    //  怎么理解 事务和锁的关系？
    // 1   事务
    // runner1 ---------
    //           \---/   一条直线就是一个线程  事务像是这一部分
    //                   腾空而起  或者说像影子  commit的时候影子
    //                   才覆盖本体  commit之前就相当于没有事务（不包括redis）
    // runner2 ----继续-----
    // 2 锁
    // runner1 --【----】----  直接卡住这里
    // runner2 --等【----】----
    //  很明显  事务是“积攒”而且影响单线  锁直接卡住所有的除了owner
    //   语义就是  要一致性 还是 要不许并发
    //   所以这里有问题  锁【事务】  是最佳组合  锁掩盖了SQL\--- 这一段的数据腾空
    //   不然 事务【锁】  锁 -（这里SQL还没提交 “影子”有问题  锁加了个寂寞）-事务
    @Override
    public void updateShortLink(ShortLinkUpdateReqDTO requestParam) {
        verifyWhiteList(requestParam.getOriginUrl());
        boolean permanent = Objects.equals(requestParam.getValidDateType(), ValidDateTypeEnum.PERMANENT.getType());
        LocalDateTime validDate = permanent ? null : requestParam.getValidDate();
        if (!permanent && validDate == null) {
            throw new ClientException("自定义有效期不能为空");
        }

        LinkDO oldLink;
        if (Objects.equals(requestParam.getOriginGid(), requestParam.getGid())) {
            oldLink = transactionTemplate.execute(status -> doUpdateShortLink(requestParam, validDate));
        } else {
            // 换组时，从读取累计统计到事务结束都要阻止并发的统计更新。
            String key = String.format(LOCK_GID_UPDATE_KEY, requestParam.getFullShortUrl());
            RLock writeLock = redissonClient.getReadWriteLock(key).writeLock();
            if (!writeLock.tryLock()) {
                throw new ClientException("短链接正在被使用，请稍后再试");
            }
            try {
                oldLink = transactionTemplate.execute(status -> doUpdateShortLink(requestParam, validDate));
            } finally {
                writeLock.unlock();
            }
        }
        invalidateShortLinkCache(Objects.requireNonNull(oldLink), requestParam, validDate);
    }

    private void invalidateShortLinkCache(LinkDO oldLink, ShortLinkUpdateReqDTO requestParam, LocalDateTime validDate) {
        // 事务成功后，用本次更新前的记录判断哪些缓存需要失效。
        if (!Objects.equals(oldLink.getOriginUrl(), requestParam.getOriginUrl())
                || !Objects.equals(oldLink.getValidDateType(), requestParam.getValidDateType())
                || !Objects.equals(oldLink.getValidDate(), validDate)) {
            stringRedisTemplate.delete(String.format(GOTO_SHORT_LINK_KEY, requestParam.getFullShortUrl()));
        }

        boolean oldLinkExpired = oldLink.getValidDate() != null
                && LinkUtil.getLinkCacheValidTime(oldLink.getValidDate()) <= 0;
        if (oldLinkExpired && LinkUtil.getLinkCacheValidTime(validDate) > 0) {
            stringRedisTemplate.delete(String.format(IS_NULL_GOTO_SHORT_LINK_KEY, requestParam.getFullShortUrl()));
        }
    }

    private LinkDO doUpdateShortLink(ShortLinkUpdateReqDTO requestParam, LocalDateTime validDate) {
        LambdaQueryWrapper<LinkDO> queryWrapper = Wrappers.lambdaQuery(LinkDO.class)
                .eq(LinkDO::getGid, requestParam.getOriginGid())
                .eq(LinkDO::getFullShortUrl, requestParam.getFullShortUrl())
                .eq(LinkDO::getDelFlag, 0)
                .eq(LinkDO::getEnableStatus, 0);

        LinkDO oldLink = baseMapper.selectOne(queryWrapper);
        if (oldLink == null) {
            throw new ClientException("短链接记录不存在");
        }

        boolean originUrlChanged = !Objects.equals(oldLink.getOriginUrl(), requestParam.getOriginUrl());
        String favicon = originUrlChanged ? getFavicon(requestParam.getOriginUrl()) : oldLink.getFavicon();

        if (Objects.equals(requestParam.getOriginGid(), requestParam.getGid())) {
            LambdaUpdateWrapper<LinkDO> updateWrapper = Wrappers.lambdaUpdate(LinkDO.class)
                    .eq(LinkDO::getId, oldLink.getId())
                    .eq(LinkDO::getGid, requestParam.getOriginGid())
                    .eq(LinkDO::getFullShortUrl, requestParam.getFullShortUrl())
                    .eq(LinkDO::getDelFlag, 0)
                    .eq(LinkDO::getEnableStatus, 0)
                    .set(LinkDO::getValidDate, validDate)
                    .set(originUrlChanged, LinkDO::getFavicon, favicon);
            LinkDO linkDO = LinkDO.builder()
                    .originUrl(requestParam.getOriginUrl())
                    .describe(requestParam.getDescribe())
                    .validDateType(requestParam.getValidDateType())
                    .build();
            if (baseMapper.update(linkDO, updateWrapper) != 1) {
                throw new ServiceException("短链接更新失败");
            }
            return oldLink;
        }

        // 按原分片键删除旧记录，复制到新分组，保留 oldLink 用于判断缓存变化。
        if (baseMapper.delete(queryWrapper.eq(LinkDO::getId, oldLink.getId())) != 1) {
            throw new ServiceException("旧分组短链接删除失败");
        }
        LinkDO newLink = BeanUtil.copyProperties(oldLink, LinkDO.class);
        newLink.setId(null);
        newLink.setGid(requestParam.getGid());
        newLink.setOriginUrl(requestParam.getOriginUrl());
        newLink.setDescribe(requestParam.getDescribe());
        newLink.setValidDateType(requestParam.getValidDateType());
        newLink.setValidDate(validDate);
        newLink.setFavicon(favicon);
        if (baseMapper.insert(newLink) != 1) {
            throw new ServiceException("新分组短链接插入失败");
        }

        LambdaUpdateWrapper<LinkGotoDO> gotoUpdateWrapper = Wrappers.lambdaUpdate(LinkGotoDO.class)
                .eq(LinkGotoDO::getFullShortUrl, requestParam.getFullShortUrl())
                .eq(LinkGotoDO::getGid, requestParam.getOriginGid())
                .set(LinkGotoDO::getGid, requestParam.getGid());
        if (linkGotoMapper.update(null, gotoUpdateWrapper) != 1) {
            throw new ServiceException("短链接路由更新失败");
        }
        return oldLink;
    }

    // ==================== 4. 短链接跳转 ====================

    @Override
    public void restoreUrl(String shortUri, ServletRequest request, ServletResponse response) {


        String serverName = request.getServerName();
        String serverPort = Optional.of(request.getServerPort())
                .filter(each -> !Objects.equals(each, 80))
                .map(String::valueOf)
                .map(each -> ":" + each)
                .orElse("");
        String fullShortUrl = serverName + serverPort + "/" + shortUri;

        String goToShortLinkKey = String.format(GOTO_SHORT_LINK_KEY, fullShortUrl);
        String lockGotoShortLinkKey = String.format(LOCK_GOTO_SHORT_LINK_KEY, fullShortUrl);
        String isNullKey = String.format(IS_NULL_GOTO_SHORT_LINK_KEY, fullShortUrl);


        String originUrlStr = stringRedisTemplate.opsForValue().get(goToShortLinkKey);
        // 只 get 一次，避免 hasKey 和 get 之间 key 过期
        if (StrUtil.isNotBlank(originUrlStr)) {
            shortLinkStats(fullShortUrl, request, response);
            redirect((HttpServletResponse) response, fullShortUrl, originUrlStr);
            return;
        }

        if (!shortUriCreateCachePenetrationBloomFilter.contains(fullShortUrl)) {
            redirect((HttpServletResponse) response, fullShortUrl, "/page/notfound.html");
            return;
        }

        if (StrUtil.isNotBlank(stringRedisTemplate.opsForValue().get(isNullKey))) {
            redirect((HttpServletResponse) response, fullShortUrl, "/page/notfound.html");
            return;
        }


        RLock lock = redissonClient.getLock(lockGotoShortLinkKey);

        lock.lock();
        try {
            originUrlStr = stringRedisTemplate.opsForValue().get(goToShortLinkKey);
            if (StrUtil.isNotBlank(originUrlStr)) {
                shortLinkStats(fullShortUrl, request, response);
                redirect((HttpServletResponse) response, fullShortUrl, originUrlStr);
                return;
            }

            if (StrUtil.isNotBlank(stringRedisTemplate.opsForValue().get(isNullKey))) {
                redirect((HttpServletResponse) response, fullShortUrl, "/page/notfound.html");
                return;
            }


            LambdaQueryWrapper<LinkGotoDO> gotoDOLambdaQueryWrapper = Wrappers.lambdaQuery(LinkGotoDO.class)
                    .eq(LinkGotoDO::getFullShortUrl, fullShortUrl);

            LinkGotoDO linkGotoDO = linkGotoMapper.selectOne(gotoDOLambdaQueryWrapper);

            if (linkGotoDO == null) {
                stringRedisTemplate.opsForValue().set(isNullKey, "-", 30, TimeUnit.MINUTES);
                redirect((HttpServletResponse) response, fullShortUrl, "/page/notfound.html");
                return;
            }

            LambdaQueryWrapper<LinkDO> linkDOLambdaQueryWrapper = Wrappers.lambdaQuery(LinkDO.class)
                    .eq(LinkDO::getGid, linkGotoDO.getGid())
                    .eq(LinkDO::getFullShortUrl, fullShortUrl)
                    .eq(LinkDO::getEnableStatus, 0)
                    .eq(LinkDO::getDelFlag, 0);

            LinkDO linkDO = baseMapper.selectOne(linkDOLambdaQueryWrapper);

            if (linkDO == null) {
                stringRedisTemplate.opsForValue().set(isNullKey, "-", 30, TimeUnit.MINUTES);
                redirect((HttpServletResponse) response, fullShortUrl, "/page/notfound.html");
                return;
            }

            long cacheValidTime = LinkUtil.getLinkCacheValidTime(linkDO.getValidDate());

            if (cacheValidTime <= 0) {
                stringRedisTemplate.opsForValue().set(isNullKey, "-", 30, TimeUnit.MINUTES);
                redirect((HttpServletResponse) response, fullShortUrl, "/page/notfound.html");
                return;
            }

            stringRedisTemplate.opsForValue().set(
                    goToShortLinkKey,
                    linkDO.getOriginUrl(),
                    cacheValidTime,
                    TimeUnit.MILLISECONDS);


            // FIXME 为了GID一致性（不让并发的read统计丢失 所以shortLinkStats
            //  连GID参数都不用了） 也就是说 这里就应该直接跳转没有任何意义让
            //  用户等待统计
            shortLinkStats(fullShortUrl, request, response);
            //FIXME  这里也神了  应该是短暂允许修改了 linkDO SQL的originLink但是我这里依旧可以跳转
            redirect((HttpServletResponse) response, fullShortUrl, linkDO.getOriginUrl());


        } finally {
            lock.unlock();
        }

    }

    // ==================== 5. 网站信息获取 ====================

    @Override
    public String getTitleByUrl(String url) {
        if (StrUtil.isBlank(url)) {
            throw new ClientException("网站地址不能为空");
        }

        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new ClientException("网站地址格式不正确");
        }

        if (!("http".equalsIgnoreCase(uri.getScheme())
                || "https".equalsIgnoreCase(uri.getScheme()))
                || StrUtil.isBlank(uri.getHost())) {
            throw new ClientException("请输入完整的 HTTP 或 HTTPS 网站地址");
        }

        try {
            Document document = Jsoup.connect(url)
                    .timeout(3000)
                    .maxBodySize(1024 * 1024)
                    .get();

            return document.title();
        } catch (IOException e) {
            log.warn("获取网站标题失败，原因：{}", e.getClass().getSimpleName());
            return "";
        }
    }

    // ==================== 6. 访问统计 ====================

    private void shortLinkStats(String fullShortUrl, ServletRequest request, ServletResponse response) {


        AtomicBoolean uvFirstFlag = new AtomicBoolean();
        Cookie[] cookies = ((HttpServletRequest) request).getCookies();
            AtomicReference<String> uv = new AtomicReference<>();
            try {
                String remoteAddr;
                boolean uipFirstFlag;
                ZonedDateTime accessTime = ZonedDateTime.now();
            LocalDate today;
            Long dailyUvAdded;
            Long dailyUipAdded;

            // 2. 总 UV 去重（基于 uv Cookie + Red is Set）
            Runnable addResponseCookieTask = () -> {
                uv.set(UUID.fastUUID().toString());
                Cookie uvCookie = new Cookie("uv", uv.get());
                uvCookie.setMaxAge(60 * 60 * 24 * 30);
                uvCookie.setPath(StrUtil.sub(fullShortUrl, fullShortUrl.indexOf("/"), fullShortUrl.length()));
                ((HttpServletResponse) response).addCookie(uvCookie);
                uvFirstFlag.set(Boolean.TRUE);
                stringRedisTemplate.opsForSet().add(SHORT_LINK_STATS_UV_KEY + fullShortUrl, uv.get());
            };
            if (ArrayUtil.isNotEmpty(cookies)) {
                Arrays.stream(cookies)
                        .filter(each -> Objects.equals(each.getName(), "uv"))
                        .findFirst()
                        .map(Cookie::getValue)
                        .ifPresentOrElse(each -> {
                            uv.set(each);
                            Long uvAdded = stringRedisTemplate.opsForSet().add(SHORT_LINK_STATS_UV_KEY + fullShortUrl, each);
                            uvFirstFlag.set(uvAdded != null && uvAdded > 0L);
                        }, addResponseCookieTask);
            } else {
                addResponseCookieTask.run();
            }

            // 3. 总 UIP 去重（基于真实 IP + Redis Set）
            remoteAddr = LinkUtil.getActualIp((HttpServletRequest) request);
            Long uipAdded = stringRedisTemplate.opsForSet().add(SHORT_LINK_STATS_UIP_KEY + fullShortUrl, remoteAddr);
            uipFirstFlag = uipAdded != null && uipAdded > 0L;


            // 4. 今日 UV / 今日 UIP 去重（Lua 原子执行 SADD + EXPIREAT）

                today = accessTime.toLocalDate();
                // 多保留一天，保证当天内再次访问不会因提前过期而重复计数。
                long expireAt = today.plusDays(2).atStartOfDay(accessTime.getZone()).toEpochSecond();
                dailyUvAdded = stringRedisTemplate.execute(DAILY_STATS_SCRIPT,
                    Collections.singletonList(RedisKeyConstant.SHORT_LINK_STATS_DAILY_UV_KEY + today + ":" + fullShortUrl),
                    uv.get(), String.valueOf(expireAt));
            dailyUipAdded = stringRedisTemplate.execute(DAILY_STATS_SCRIPT,
                    Collections.singletonList(RedisKeyConstant.SHORT_LINK_STATS_DAILY_UIP_KEY + today + ":" + fullShortUrl),
                    remoteAddr, String.valueOf(expireAt));
            if (dailyUvAdded == null || dailyUipAdded == null) {
                throw new IllegalStateException("每日访问统计去重未返回结果");
            }
            // 5. 封装短链接访问统计消息
            HttpServletRequest httpRequest = (HttpServletRequest) request;

            ShortLinkStatsRecordDTO statsRecord = ShortLinkStatsRecordDTO.builder()
                    .eventId(UUID.fastUUID().toString())
                    .fullShortUrl(fullShortUrl)
                    .uv(uv.get())
                    .uvFirstFlag(uvFirstFlag.get())
                    .uipFirstFlag(uipFirstFlag)
                    .dailyUvFirstFlag(Long.valueOf(1L).equals(dailyUvAdded))
                    .dailyUipFirstFlag(Long.valueOf(1L).equals(dailyUipAdded))
                    .remoteAddr(remoteAddr)
                    .os(LinkUtil.getOs(httpRequest))
                    .browser(LinkUtil.getBrowser(httpRequest))
                    .device(LinkUtil.getDevice(httpRequest))
                    .network(LinkUtil.getNetwork(httpRequest))
                    .accessTime(accessTime.toInstant().toEpochMilli())
                    .build();

            // 6. 根据配置选择异步统计或同步统计
            if (statsStreamEnabled) {
                shortLinkStatsSaveProducer.send(statsRecord);
            } else {
                saveShortLinkStats(statsRecord);
            }
        } catch (Throwable ex) {
            log.error("短链接访问量统计异常", ex);
        }
    }


    /**
     * 保存短链接访问统计
     */
    @Override
    public void saveShortLinkStats(ShortLinkStatsRecordDTO statsRecord) {

        String fullShortUrl = statsRecord.getFullShortUrl();

        // 1. 提前获取 IP 归属地，避免网络请求占用数据库事务和读锁
        JSONObject localeResult = queryIpLocale(statsRecord.getRemoteAddr());

        // 2. 获取短链接分组读锁
        String lockKey = String.format(LOCK_GID_UPDATE_KEY, fullShortUrl);

        RLock readLock = redissonClient.getReadWriteLock(lockKey).readLock();

        readLock.lock();

        try {
            // 3. 在同一个事务内执行统计落库
            transactionTemplate.executeWithoutResult(status -> {

                // 消费记录与统计业务共用一个数据库事务
                if (StrUtil.isNotBlank(statsRecord.getEventId())) {

                    try {

                        jdbcTemplate.update(
                                """
                                INSERT INTO t_link_stats_event (event_id)
                                VALUES (?)
                                """,
                                statsRecord.getEventId()
                        );

                    } catch (DuplicateKeyException duplicate) {

                        // 同一次访问事件已经提交成功
                        log.debug(
                                "跳过已提交的访问事件 {}",
                                statsRecord.getEventId()
                        );

                        return;
                    }
                }
                doSaveShortLinkStats(statsRecord, localeResult);
            });
        } finally {
            readLock.unlock();
        }
    }

    // ==================== 7. 私有辅助方法 ====================

    /**
     * 查询 IP 归属地
     */
    private JSONObject queryIpLocale(String remoteAddr) {

        try {
            Map<String, Object> localeParamMap = new HashMap<>();

            localeParamMap.put("key", statsLocaleAmapKey);
            localeParamMap.put("ip", remoteAddr);

            String localeResultStr = HttpUtil.get(
                    AMAP_REMOTE_URL,
                    localeParamMap,
                    3000
            );

            JSONObject result = JSON.parseObject(localeResultStr);

            return result == null ? new JSONObject() : result;

        } catch (Exception ex) {
            log.warn("IP 归属地查询失败", ex);
            return new JSONObject();
        }
    }

    private boolean incrementLinkStats(String fullShortUrl,
                                       boolean uvFirstFlag, boolean uipFirstFlag) {
        LinkGotoDO linkGotoDO = linkGotoMapper.selectOne(
                Wrappers.lambdaQuery(LinkGotoDO.class)
                        .eq(LinkGotoDO::getFullShortUrl,
                                fullShortUrl));
        if (linkGotoDO == null) {
            log.warn("短链接路由不存在，无法记录访问统计：{}",
                    fullShortUrl);
            return false;
        }

        String gid = linkGotoDO.getGid();
        int updated = baseMapper.incrementLinkStats(
                gid, fullShortUrl, uvFirstFlag ? 1 : 0,
                uipFirstFlag ? 1 : 0);
        if (updated == 0) {
            log.warn("短链接记录不存在，无法记录访问统计：{}，分组：{}", fullShortUrl, gid);
            return false;
        }
        return true;
    }



    /**
     * 执行短链接访问统计落库
     */
    private void doSaveShortLinkStats(ShortLinkStatsRecordDTO statsRecord,
                                      JSONObject localeResultObj) {

        // 1. 提取消息中的访问数据
        String fullShortUrl = statsRecord.getFullShortUrl();
        String remoteAddr = statsRecord.getRemoteAddr();

        boolean uvFirstFlag = Boolean.TRUE.equals(statsRecord.getUvFirstFlag());
        boolean uipFirstFlag = Boolean.TRUE.equals(statsRecord.getUipFirstFlag());

        // 2. 使用用户实际访问时间
        ZonedDateTime accessTime = Instant.ofEpochMilli(
                statsRecord.getAccessTime()
        ).atZone(ZoneId.systemDefault());

        LocalDate today = accessTime.toLocalDate();

        Date now = Date.from(accessTime.toInstant());


        // 3. 更新累计 PV、UV、UIP
        if (!incrementLinkStats(fullShortUrl, uvFirstFlag,
                uipFirstFlag)) {
            throw new ServiceException("短链接累计访问统计更新失败");
        }

        // 4. 更新今日统计
        linkStatsTodayMapper.incrementTodayStats(
                fullShortUrl,
                today,
                Boolean.TRUE.equals(statsRecord.getDailyUvFirstFlag()) ? 1 : 0,
                Boolean.TRUE.equals(statsRecord.getDailyUipFirstFlag()) ? 1 : 0
        );

        // 5. 更新按小时、星期统计
        int hour = DateUtil.hour(now, true);
        Week week = DateUtil.dayOfWeekEnum(now);
        int weekValue = week.getIso8601Value();

        LinkAccessStatsDO linkAccessStatsDO = LinkAccessStatsDO.builder()
                .pv(1)
                .uv(uvFirstFlag ? 1 : 0)
                .uip(uipFirstFlag ? 1 : 0)
                .hour(hour)
                .weekday(weekValue)
                .fullShortUrl(fullShortUrl)
                .date(now)
                .build();

        linkAccessStatsMapper.shortLinkStats(linkAccessStatsDO);

        // 6. 更新地区统计
        String infoCode = localeResultObj == null ? null :
                localeResultObj.getString("infocode");
        String actualProvince = "未知";
        String actualCity = "未知";
        String actualAdcode = "未知";

        if (StrUtil.equals(infoCode, "10000")) {
            String province = localeResultObj.getString("province");
            String city = localeResultObj.getString("city");
            String adcode = localeResultObj.getString("adcode");

            if (StrUtil.isNotBlank(province) &&
                    !StrUtil.equals(province, "[]")) {
                actualProvince = province;
            }
            if (StrUtil.isNotBlank(city) && !StrUtil.equals(city,
                    "[]")) {
                actualCity = city;
            }
            if (StrUtil.isNotBlank(adcode) && !StrUtil.equals(adcode,
                    "[]")) {
                actualAdcode = adcode;
            }
        }

        LinkLocaleStatsDO linkLocaleStatsDO =
                LinkLocaleStatsDO.builder()
                        .province(actualProvince)
                        .city(actualCity)
                        .adcode(actualAdcode)
                        .cnt(1)
                        .fullShortUrl(fullShortUrl)
                        .country("中国")
                        .date(now)
                        .build();
        linkLocaleStatsMapper.shortLinkLocaleState(linkLocaleStatsDO);

        // 7. 更新操作系统统计
        String os = statsRecord.getOs();

        LinkOsStatsDO linkOsStatsDO = LinkOsStatsDO.builder()
                .os(os)
                .cnt(1)
                .fullShortUrl(fullShortUrl)
                .date(now)
                .build();

        linkOsStatsMapper.shortLinkOsState(linkOsStatsDO);

        // 8. 更新浏览器统计
        String browser = statsRecord.getBrowser();

        LinkBrowserStatsDO linkBrowserStatsDO = LinkBrowserStatsDO.builder()
                .browser(browser)
                .cnt(1)
                .fullShortUrl(fullShortUrl)
                .date(now)
                .build();

        linkBrowserStatsMapper.shortLinkBrowserState(linkBrowserStatsDO);

        // 9. 更新设备统计
        String device = statsRecord.getDevice();

        LinkDeviceStatsDO linkDeviceStatsDO = LinkDeviceStatsDO.builder()
                .device(device)
                .cnt(1)
                .fullShortUrl(fullShortUrl)
                .date(now)
                .build();

        linkDeviceStatsMapper.shortLinkDeviceState(linkDeviceStatsDO);

        // 10. 更新网络统计
        String network = statsRecord.getNetwork();

        LinkNetworkStatsDO linkNetworkStatsDO = LinkNetworkStatsDO.builder()
                .network(network)
                .cnt(1)
                .fullShortUrl(fullShortUrl)
                .date(now)
                .build();

        linkNetworkStatsMapper.shortLinkNetworkState(linkNetworkStatsDO);

        // 11. 保存访问明细
        LinkAccessLogsDO linkAccessLogsDO = LinkAccessLogsDO.builder()
                .user(statsRecord.getUv())
                .ip(remoteAddr)
                .browser(browser)
                .os(os)
                .network(network)
                .device(device)
                .locale(StrUtil.join("-", "中国", actualProvince, actualCity))
                .fullShortUrl(fullShortUrl)
                .build();

        // 使用实际访问时间，避免消息积压导致日志时间错误
        linkAccessLogsDO.setCreateTime(accessTime.toLocalDateTime());

        linkAccessLogsMapper.insert(linkAccessLogsDO);
    }

    /**
     * 获取网站图标地址；获取失败时返回 null
     */
    private String getFavicon(String originUrl) {
        if (StrUtil.isBlank(originUrl)) {
            return null;
        }

        try {
            URI uri = URI.create(originUrl);
            if (!("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()))
                    || StrUtil.isBlank(uri.getHost())) {
                return null;
            }

            Document document = Jsoup.connect(originUrl)
                    .timeout(3000)
                    .maxBodySize(1024 * 1024)
                    .get();

            for (Element icon : document.select(
                    "link[rel=icon], link[rel='shortcut icon']")) {
                String favicon = icon.absUrl("href");

                if (StrUtil.isBlank(favicon) || favicon.length() > 512) {
                    continue;
                }

                URI iconUri = URI.create(favicon);
                if (("http".equalsIgnoreCase(iconUri.getScheme())
                        || "https".equalsIgnoreCase(iconUri.getScheme()))
                        && StrUtil.isNotBlank(iconUri.getHost())) {
                    return favicon;
                }
            }

            return null;
        } catch (IOException | IllegalArgumentException e) {
            log.warn("获取网站图标失败，原因：{}", e.getClass().getSimpleName());
            return null;
        }
    }


    private static void redirect(HttpServletResponse response, String fullShortUrl, String originUrl) {
        try {
            response.sendRedirect(originUrl);
        } catch (IOException e) {
            log.error("短链接跳转失败：{}", fullShortUrl, e);
            throw new ServiceException("短链接跳转失败");
        }
    }


    private String generateSuffix(ShortLinkCreateReqDTO requestParam) {
        int retryCount = 0;
        while (retryCount < 10) {
            String salted = requestParam.getOriginUrl() + UUID.fastUUID();
            String shortUri = HashUtil.hashToBase62(salted);
            if (!shortUriCreateCachePenetrationBloomFilter.contains(
                    createShortLinkDefaultDomain + "/" + shortUri
            )) {
                return shortUri;
            }
            retryCount++;
        }
        throw new ServiceException("短链接频繁生成，请稍后再试");
        //这里就是只是 生成短链接的短码 没有过Bloom 所以会重复
        // 怎么重复？ 1 真重复 （并发撞码 ） A， B base62 之后还就是一样的 2 假重复bloom要满了
        // bloom说没有那是真没有 因为属于自己的部分空位还在  但是说有
        // 那就不一定了  也许已经满了 那不管那个也是重复了的结果
        // 2 ---->  后台任务解决
        // 1-----> SQL DB  看看有没有  由于加盐了  只要只1不2（即bloom容量OK）那么
        // 攻击者想1-----> SQL DB 打崩 基本不可能  因为 + UUID.fastUUID();
    }

    /**
     * 校验原始链接域名白名单
     */
    private void verifyWhiteList(String originUrl) {

        String domain = LinkUtil.extractDomain(originUrl);

        if (StrUtil.isBlank(domain)) {
            throw new ClientException("原始链接格式错误");
        }

        // 未开启白名单，跳过域名限制
        if (!gotoDomainWhiteListConfiguration.isEnable()) {
            return;
        }

        List<String> details = gotoDomainWhiteListConfiguration.getDetails();

        if (!details.contains(domain)) {
            throw new ClientException(
                    "暂不支持该网站，仅支持："
                            + gotoDomainWhiteListConfiguration.getNames());
        }
    }
}
