package com.beyond.shortlink.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.beyond.shortlink.common.convention.exception.RemoteException;
import com.beyond.shortlink.common.convention.result.Result;
import com.beyond.shortlink.remote.ShortLinkRemoteService;
import com.beyond.shortlink.remote.dto.req.ShortLinkBatchCreateReqDTO;
import com.beyond.shortlink.remote.dto.req.ShortLinkCreateReqDTO;
import com.beyond.shortlink.remote.dto.req.ShortLinkPageReqDTO;
import com.beyond.shortlink.remote.dto.req.ShortLinkUpdateReqDTO;
import com.beyond.shortlink.remote.dto.resp.ShortLinkBaseInfoRespDTO;
import com.beyond.shortlink.remote.dto.resp.ShortLinkBatchCreateRespDTO;
import com.beyond.shortlink.remote.dto.resp.ShortLinkCreateRespDTO;
import com.beyond.shortlink.remote.dto.resp.ShortLinkPageRespDTO;
import com.beyond.shortlink.service.GroupService;
import com.beyond.shortlink.toolkit.EasyExcelWebUtil;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

/**
 * 短链接后管控制层
 */
@RestController
@RequiredArgsConstructor
public class ShortLinkController {


    private final GroupService groupService;

    /**
     * 后续重构为 SpringCloud Feign 调用
     */
    ShortLinkRemoteService shortLinkRemoteService = new ShortLinkRemoteService() {
    };

    /**
     * 创建短链接
     */
    @PostMapping("/api/short-link/admin/v1/create")
    public Result<ShortLinkCreateRespDTO> createShortLink(@RequestBody ShortLinkCreateReqDTO requestParam) {
        groupService.checkGroupBelongToUser(requestParam.getGid());
        return shortLinkRemoteService.createShortLink(requestParam);
    }

    /**
     * 批量创建短链接并下载成功结果
     */
    @PostMapping("/api/short-link/admin/v1/create/batch")
    public Result<ShortLinkBatchCreateRespDTO> batchCreateShortLink(
            @RequestBody ShortLinkBatchCreateReqDTO requestParam, HttpServletResponse response) throws IOException {
        groupService.checkGroupBelongToUser(requestParam.getGid());
        Result<ShortLinkBatchCreateRespDTO> result = shortLinkRemoteService.batchCreateShortLink(requestParam);
        if (result == null) {
            throw new RemoteException("中台未返回批量创建结果");
        }
        if (!result.isSuccess()) {
            return result;
        }
        if (result.getData() == null || result.getData().getBaseLinkInfos() == null) {
            throw new RemoteException("中台返回的批量创建结果不完整");
        }
        // 中台沿用单条接口的短链格式，导出时补上浏览器访问所需的协议。
        for (ShortLinkBaseInfoRespDTO item : result.getData().getBaseLinkInfos()) {
            String fullShortUrl = item.getFullShortUrl();
            if (!fullShortUrl.startsWith("http://") && !fullShortUrl.startsWith("https://")) {
                item.setFullShortUrl("http://" + fullShortUrl);
            }
        }
        EasyExcelWebUtil.write(response, "批量创建短链接", ShortLinkBaseInfoRespDTO.class,
                result.getData().getBaseLinkInfos());
        return null;
    }

    /**
     * 分页查询短链接
     */
    @GetMapping("/api/short-link/admin/v1/page")
    public Result<Page<ShortLinkPageRespDTO>> pageShortLink(ShortLinkPageReqDTO requestParam) {
        groupService.checkGroupBelongToUser(requestParam.getGid());
        return shortLinkRemoteService.pageShortLink(requestParam);
    }

    /**
     * 修改短链接
     */
    @PostMapping("/api/short-link/admin/v1/update")
    public Result<Void> updateShortLink(@RequestBody ShortLinkUpdateReqDTO requestParam) {
        groupService.checkGroupBelongToUser(requestParam.getOriginGid());
        groupService.checkGroupBelongToUser(requestParam.getGid());
        return shortLinkRemoteService.updateShortLink(requestParam);
    }

    /**
     * 获取目标网站标题
     */
    @GetMapping("/api/short-link/admin/v1/title")
    public Result<String> getTitleByUrl(@RequestParam("url") String url) {
        return shortLinkRemoteService.getTitleByUrl(url);
    }
}
