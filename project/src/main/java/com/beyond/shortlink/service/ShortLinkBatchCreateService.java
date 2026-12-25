package com.beyond.shortlink.service;

import cn.hutool.core.util.StrUtil;
import com.beyond.shortlink.common.convention.exception.ClientException;
import com.beyond.shortlink.dto.req.ShortLinkBatchCreateReqDTO;
import com.beyond.shortlink.dto.req.ShortLinkCreateReqDTO;
import com.beyond.shortlink.dto.resp.ShortLinkBaseInfoRespDTO;
import com.beyond.shortlink.dto.resp.ShortLinkBatchCreateRespDTO;
import com.beyond.shortlink.dto.resp.ShortLinkCreateRespDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 将批量请求拆为独立的单条创建操作。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShortLinkBatchCreateService {

    private final ShortLinkService shortLinkService;

    public ShortLinkBatchCreateRespDTO batchCreateShortLink(ShortLinkBatchCreateReqDTO requestParam) {
        List<String> originUrls = requestParam.getOriginUrls();
        List<String> describes = requestParam.getDescribes();
        if (originUrls == null || originUrls.isEmpty() || describes == null || describes.isEmpty()) {
            throw new ClientException("原始链接列表和描述列表不能为空");
        }
        if (originUrls.size() != describes.size()) {
            throw new ClientException("原始链接和描述的数量必须一致");
        }

        List<ShortLinkBaseInfoRespDTO> successes = new ArrayList<>(originUrls.size());
        for (int i = 0; i < originUrls.size(); i++) {
            String originUrl = originUrls.get(i);
            if (StrUtil.isBlank(originUrl)) {
                log.warn("批量创建短链接第 {} 条失败：原始链接为空", i + 1);
                continue;
            }
            ShortLinkCreateReqDTO item = new ShortLinkCreateReqDTO();
            item.setOriginUrl(originUrl);
            item.setDescribe(describes.get(i));
            item.setGid(requestParam.getGid());
            item.setCreatedType(requestParam.getCreatedType());
            item.setValidDateType(requestParam.getValidDateType());
            item.setValidDate(requestParam.getValidDate());

            ShortLinkCreateRespDTO created;
            try {
                // 通过另一个 Spring Bean 调用，单条创建的事务在这里提交或回滚。
                created = shortLinkService.createShortLink(item);
            } catch (RuntimeException ex) {
                log.warn("批量创建短链接第 {} 条失败", i + 1, ex);
                continue;
            }
            successes.add(new ShortLinkBaseInfoRespDTO(
                    item.getDescribe(), created.getFullShortUrl(), created.getOriginUrl()));
        }
        return new ShortLinkBatchCreateRespDTO(successes.size(), successes);
    }
}
