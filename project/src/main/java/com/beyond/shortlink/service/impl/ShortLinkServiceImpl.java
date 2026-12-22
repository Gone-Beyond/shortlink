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
import com.beyond.shortlink.common.convention.exception.ClientException;
import com.beyond.shortlink.common.convention.exception.ServiceException;
import com.beyond.shortlink.common.enums.ValidDateTypeEnum;
import com.beyond.shortlink.dao.entity.*;
import com.beyond.shortlink.dao.mapper.*;
import com.beyond.shortlink.dto.req.ShortLinkCreateReqDTO;
import com.beyond.shortlink.dto.req.ShortLinkPageReqDTO;
import com.beyond.shortlink.dto.req.ShortLinkUpdateReqDTO;
import com.beyond.shortlink.dto.resp.ShortLinkCreateRespDTO;
import com.beyond.shortlink.dto.resp.ShortLinkGroupCountQueryRespDTO;
import com.beyond.shortlink.dto.resp.ShortLinkPageRespDTO;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.time.ZonedDateTime;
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

    /**
     * 原子完成每日去重和过期时间设置，避免只写入集合却未设置过期时间
     */
    private static final DefaultRedisScript<Long> DAILY_STATS_SCRIPT = new DefaultRedisScript<>(
            "local added = redis.call('SADD', KEYS[1], ARGV[1]); " +
                    "redis.call('EXPIREAT', KEYS[1], ARGV[2]); return added", Long.class);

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

    @Value("${short-link.stats.locale.amap-key}")
    private String statsLocaleAmapKey;

    @Value("${short-link.domain.default}")
    private String createShortLinkDefaultDomain;

    @Transactional(rollbackFor = Exception.class)
    @Override
    public ShortLinkCreateRespDTO createShortLink(ShortLinkCreateReqDTO requestParam) {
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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateShortLink(ShortLinkUpdateReqDTO requestParam) {

        LambdaQueryWrapper<LinkDO> queryWrapper = Wrappers.lambdaQuery(LinkDO.class)
                .eq(LinkDO::getGid, requestParam.getOriginGid())
                .eq(LinkDO::getFullShortUrl, requestParam.getFullShortUrl())
                .eq(LinkDO::getDelFlag, 0)
                .eq(LinkDO::getEnableStatus, 0);

        LinkDO hasLinkDO = baseMapper.selectOne(queryWrapper);

        if (hasLinkDO == null) {
            throw new ClientException("短链接记录不存在");

        }

        boolean originUrlChanged = !Objects.equals(
                hasLinkDO.getOriginUrl(),
                requestParam.getOriginUrl());



        // 判断有效期类型是否发生变化
        boolean validDateTypeChanged = !Objects.equals(
                hasLinkDO.getValidDateType(),
                requestParam.getValidDateType());

        // 判断有效期时间是否发生变化
        boolean validDateChanged = !Objects.equals(
                hasLinkDO.getValidDate(),
                requestParam.getValidDate());

        // 判断原短链接是否已经过期
        boolean oldLinkExpired = hasLinkDO.getValidDate() != null
                && LinkUtil.getLinkCacheValidTime(hasLinkDO.getValidDate()) <= 0;

        // 判断是否为永久有效
        boolean permanent = Objects.equals(
                requestParam.getValidDateType(),
                ValidDateTypeEnum.PERMANENT.getType());

        // 判断修改后的短链接是否有效
        boolean newLinkValid = permanent
                || (requestParam.getValidDate() != null
                && LinkUtil.getLinkCacheValidTime(requestParam.getValidDate()) > 0);


        String favicon = originUrlChanged
                ? getFavicon(requestParam.getOriginUrl())
                : hasLinkDO.getFavicon();

        if (Objects.equals(requestParam.getOriginGid(), requestParam.getGid())) {
            // 2. 不换分组：在原表里直接 UPDATE
            LambdaUpdateWrapper<LinkDO> updateWrapper = Wrappers.lambdaUpdate(LinkDO.class)
                    .eq(LinkDO::getGid, requestParam.getOriginGid())
                    .eq(LinkDO::getFullShortUrl, requestParam.getFullShortUrl())
                    .eq(LinkDO::getDelFlag, 0)
                    .eq(LinkDO::getEnableStatus, 0)
                    .set(permanent, LinkDO::getValidDate, null)
                    .set(!permanent && requestParam.getValidDate() != null, LinkDO::getValidDate, requestParam.getValidDate())
                    .set(originUrlChanged, LinkDO::getFavicon, favicon);
            LinkDO linkDO = LinkDO.builder()
                    .originUrl(requestParam.getOriginUrl())
                    .describe(requestParam.getDescribe())
                    .validDateType(requestParam.getValidDateType())
                    .build();
            baseMapper.update(linkDO, updateWrapper);
        } else {
            // 3. 换分组：先删旧表，再插新表
            LambdaQueryWrapper<LinkDO> deleteWrapper = Wrappers.lambdaQuery(LinkDO.class)
                    .eq(LinkDO::getGid, requestParam.getOriginGid())
                    .eq(LinkDO::getFullShortUrl, requestParam.getFullShortUrl());
            baseMapper.delete(deleteWrapper);

            hasLinkDO.setId(null);
            hasLinkDO.setGid(requestParam.getGid());
            hasLinkDO.setOriginUrl(requestParam.getOriginUrl());
            hasLinkDO.setDescribe(requestParam.getDescribe());
            hasLinkDO.setValidDateType(requestParam.getValidDateType());
            hasLinkDO.setValidDate(permanent ? null : requestParam.getValidDate());
            hasLinkDO.setFavicon(favicon);

            baseMapper.insert(hasLinkDO);

            // 4. 路由表改 gid（按 full_short_url 分表，短码没变，不用搬家）
            LambdaUpdateWrapper<LinkGotoDO> gotoUpdateWrapper = Wrappers.lambdaUpdate(LinkGotoDO.class)
                    .eq(LinkGotoDO::getFullShortUrl, requestParam.getFullShortUrl())
                    .eq(LinkGotoDO::getGid, requestParam.getOriginGid())
                    .set(LinkGotoDO::getGid, requestParam.getGid());
            linkGotoMapper.update(null, gotoUpdateWrapper);


        }

        // 原始链接、有效期类型、有效期时间发生变化，删除短链接跳转缓存
        if (originUrlChanged || validDateTypeChanged || validDateChanged) {
            stringRedisTemplate.delete(
                    String.format(GOTO_SHORT_LINK_KEY, requestParam.getFullShortUrl()));
        }

    // 原短链接已过期，修改后重新生效，删除空值缓存
        if (oldLinkExpired && newLinkValid) {
            stringRedisTemplate.delete(
                    String.format(IS_NULL_GOTO_SHORT_LINK_KEY, requestParam.getFullShortUrl()));
        }

    }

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
            shortLinkStats(fullShortUrl, null, request, response);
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
                shortLinkStats(fullShortUrl, null, request, response);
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
            shortLinkStats(fullShortUrl, linkGotoDO.getGid(), request, response);
            redirect((HttpServletResponse) response, fullShortUrl, linkDO.getOriginUrl());

        } finally {
            lock.unlock();
        }

    }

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

    private void shortLinkStats(String fullShortUrl, String gid, ServletRequest request, ServletResponse response) {
        AtomicBoolean uvFirstFlag = new AtomicBoolean();
        Cookie[] cookies = ((HttpServletRequest) request).getCookies();
        AtomicReference<String> uv = new AtomicReference<>();
        try {
            if (StrUtil.isBlank(gid)) {
                LinkGotoDO linkGoto = linkGotoMapper.selectOne(Wrappers.lambdaQuery(LinkGotoDO.class)
                        .eq(LinkGotoDO::getFullShortUrl, fullShortUrl));
                if (linkGoto == null) {
                    log.warn("短链接路由不存在，无法记录访问统计：{}", fullShortUrl);
                    return;
                }
                gid = linkGoto.getGid();
            }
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

            String remoteAddr = LinkUtil.getActualIp((HttpServletRequest) request);
            Long uipAdded = stringRedisTemplate.opsForSet().add(SHORT_LINK_STATS_UIP_KEY + fullShortUrl, remoteAddr);
            boolean uipFirstFlag = uipAdded != null && uipAdded > 0L;

            ZonedDateTime accessTime = ZonedDateTime.now();
            LocalDate today = accessTime.toLocalDate();
            // 多保留一天，保证当天内再次访问不会因提前过期而重复计数。
            long expireAt = today.plusDays(2).atStartOfDay(accessTime.getZone()).toEpochSecond();
            Long dailyUvAdded = stringRedisTemplate.execute(DAILY_STATS_SCRIPT,
                    Collections.singletonList(SHORT_LINK_STATS_DAILY_UV_KEY + today + ":" + fullShortUrl),
                    uv.get(), String.valueOf(expireAt));
            Long dailyUipAdded = stringRedisTemplate.execute(DAILY_STATS_SCRIPT,
                    Collections.singletonList(SHORT_LINK_STATS_DAILY_UIP_KEY + today + ":" + fullShortUrl),
                    remoteAddr, String.valueOf(expireAt));
            if (dailyUvAdded == null || dailyUipAdded == null) {
                throw new IllegalStateException("每日访问统计去重未返回结果");
            }
            int updated = baseMapper.incrementLinkStats(gid, fullShortUrl,
                    uvFirstFlag.get() ? 1 : 0, uipFirstFlag ? 1 : 0);
            if (updated == 0) {
                log.warn("短链接记录不存在，无法记录访问统计：{}，分组：{}", fullShortUrl, gid);
                return;
            }
            linkStatsTodayMapper.incrementTodayStats(fullShortUrl, today,
                    Long.valueOf(1L).equals(dailyUvAdded) ? 1 : 0,
                    Long.valueOf(1L).equals(dailyUipAdded) ? 1 : 0);

            Date now = Date.from(accessTime.toInstant());
            int hour = DateUtil.hour(now, true);
            Week week = DateUtil.dayOfWeekEnum(now);
            int weekValue = week.getIso8601Value();
            LinkAccessStatsDO linkAccessStatsDO = LinkAccessStatsDO.builder()
                    .pv(1)
                    .uv(uvFirstFlag.get() ? 1 : 0)
                    .uip(uipFirstFlag ? 1 : 0)
                    .hour(hour)
                    .weekday(weekValue)
                    .fullShortUrl(fullShortUrl)
                    .date(now)
                    .build();
            linkAccessStatsMapper.shortLinkStats(linkAccessStatsDO);
            Map<String, Object> localeParamMap = new HashMap<>();
            localeParamMap.put("key", statsLocaleAmapKey);
            localeParamMap.put("ip", remoteAddr);
            String localeResultStr = HttpUtil.get(AMAP_REMOTE_URL, localeParamMap);
            JSONObject localeResultObj = JSON.parseObject(localeResultStr);
            String infoCode = localeResultObj.getString("infocode");
            String actualProvince = "未知";
            String actualCity = "未知";
            if (StrUtil.isNotBlank(infoCode) && StrUtil.equals(infoCode, "10000")) {
                String province = localeResultObj.getString("province");
                boolean unknownFlag = StrUtil.equals(province, "[]");
                LinkLocaleStatsDO linkLocaleStatsDO = LinkLocaleStatsDO.builder()
                        .province(actualProvince = unknownFlag ? actualProvince : province)
                        .city(actualCity = unknownFlag ? actualCity : localeResultObj.getString("city"))
                        .adcode(unknownFlag ? "未知" : localeResultObj.getString("adcode"))
                        .cnt(1)
                        .fullShortUrl(fullShortUrl)
                        .country("中国")
                        .date(now)
                        .build();
                linkLocaleStatsMapper.shortLinkLocaleState(linkLocaleStatsDO);
            }
            String os = LinkUtil.getOs((HttpServletRequest) request);
            LinkOsStatsDO linkOsStatsDO = LinkOsStatsDO.builder()
                    .os(os)
                    .cnt(1)
                    .fullShortUrl(fullShortUrl)
                    .date(now)
                    .build();
            linkOsStatsMapper.shortLinkOsState(linkOsStatsDO);
            String browser = LinkUtil.getBrowser((HttpServletRequest) request);
            LinkBrowserStatsDO linkBrowserStatsDO = LinkBrowserStatsDO.builder()
                    .browser(browser)
                    .cnt(1)
                    .fullShortUrl(fullShortUrl)
                    .date(now)
                    .build();
            linkBrowserStatsMapper.shortLinkBrowserState(linkBrowserStatsDO);
            String device = LinkUtil.getDevice((HttpServletRequest) request);
            LinkDeviceStatsDO linkDeviceStatsDO = LinkDeviceStatsDO.builder()
                    .device(device)
                    .cnt(1)
                    .fullShortUrl(fullShortUrl)
                    .date(now)
                    .build();
            linkDeviceStatsMapper.shortLinkDeviceState(linkDeviceStatsDO);
            String network = LinkUtil.getNetwork((HttpServletRequest) request);
            LinkNetworkStatsDO linkNetworkStatsDO = LinkNetworkStatsDO.builder()
                    .network(network)
                    .cnt(1)
                    .fullShortUrl(fullShortUrl)
                    .date(now)
                    .build();
            linkNetworkStatsMapper.shortLinkNetworkState(linkNetworkStatsDO);

            LinkAccessLogsDO linkAccessLogsDO = LinkAccessLogsDO.builder()
                    .user(uv.get())
                    .ip(remoteAddr)
                    .browser(browser)
                    .os(os)
                    .network(network)
                    .device(device)
                    .locale(StrUtil.join("-", "中国", actualProvince, actualCity))
                    .fullShortUrl(fullShortUrl)
                    .build();
            linkAccessLogsMapper.insert(linkAccessLogsDO);
        } catch (Throwable ex) {
            log.error("短链接访问量统计异常", ex);
        }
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
        // 怎么重复？ 1 真重复 （并发撞码  我知道什么意思  不要在这里废话） A， B base62 之后还就是一样的 2 假重复bloom要满了
        // bloom说没有那是真没有 因为属于自己的部分空位还在  但是说有
        // 那就不一定了  也许已经满了 那不管那个也是重复了的结果
        // 2 ---->  后台任务解决
        // 1-----> SQL DB  看看有没有  由于加盐了  只要只1不2（即bloom容量OK）那么
        // 攻击者想1-----> SQL DB 打崩 基本不可能  因为 + UUID.fastUUID();
    }
}
