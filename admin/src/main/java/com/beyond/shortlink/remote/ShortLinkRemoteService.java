package com.beyond.shortlink.remote;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.beyond.shortlink.common.convention.result.Result;
import com.beyond.shortlink.remote.dto.req.*;
import com.beyond.shortlink.remote.dto.resp.*;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.cloud.openfeign.SpringQueryMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * 短链接项目远程调用服务
 */
@FeignClient(
        name = "short-link-project",
        path = "/api/short-link/v1"
)
public interface ShortLinkRemoteService {

    /**
     * 创建短链接
     */
    @PostMapping("/create")
    Result<ShortLinkCreateRespDTO> createShortLink(
            @RequestBody ShortLinkCreateReqDTO requestParam);

    /**
     * 批量创建短链接
     */
    @PostMapping("/create/batch")
    Result<ShortLinkBatchCreateRespDTO> batchCreateShortLink(
            @RequestBody ShortLinkBatchCreateReqDTO requestParam);

    /**
     * 分页查询短链接
     */
    @GetMapping("/page")
    Result<Page<ShortLinkPageRespDTO>> pageShortLink(
            @RequestParam("gid") String gid,
            @RequestParam(value = "orderTag", required = false)
            String orderTag,
            @RequestParam("current") long current,
            @RequestParam("size") long size);

    default Result<Page<ShortLinkPageRespDTO>> pageShortLink(
            ShortLinkPageReqDTO requestParam) {

        return pageShortLink(
                requestParam.getGid(),
                requestParam.getOrderTag(),
                requestParam.getCurrent(),
                requestParam.getSize()
        );
    }

    /**
     * 查询分组下的短链接数量
     */
    @GetMapping("/count")
    Result<List<ShortLinkGroupCountQueryRespDTO>> listGroupShortLinkCount(
            @RequestParam("requestParam") List<String> requestParam);

    /**
     * 修改短链接
     */
    @PostMapping("/update")
    Result<Void> updateShortLink(
            @RequestBody ShortLinkUpdateReqDTO requestParam);

    /**
     * 根据原始链接获取网站标题
     */
    @GetMapping("/title")
    Result<String> getTitleByUrl(
            @RequestParam("url") String url);

    /**
     * 移入回收站
     */
    @PostMapping("/recycle-bin/save")
    Result<Void> saveRecycleBin(
            @RequestBody RecycleBinSaveReqDTO requestParam);

    /**
     * 分页查询回收站
     */
    @GetMapping("/recycle-bin/page")
    Result<Page<ShortLinkPageRespDTO>> pageRecycleBin(
            @RequestParam("gidList") List<String> gidList,
            @RequestParam("current") long current,
            @RequestParam("size") long size);

    default Result<Page<ShortLinkPageRespDTO>> pageRecycleBin(
            RecycleBinPageReqDTO requestParam) {

        return pageRecycleBin(
                requestParam.getGidList(),
                requestParam.getCurrent(),
                requestParam.getSize()
        );
    }

    /**
     * 从回收站恢复短链接
     */
    @PostMapping("/recycle-bin/recover")
    Result<Void> recoverRecycleBin(
            @RequestBody RecycleBinRecoverReqDTO requestParam);

    /**
     * 从回收站彻底删除短链接
     */
    @PostMapping("/recycle-bin/remove")
    Result<Void> removeRecycleBin(
            @RequestBody RecycleBinRemoveReqDTO requestParam);

    /**
     * 查询单个短链接统计数据
     */
    @GetMapping("/stats")
    Result<ShortLinkStatsRespDTO> oneShortLinkStats(
            @SpringQueryMap ShortLinkStatsReqDTO requestParam);

    /**
     * 查询分组统计数据
     */
    @GetMapping("/stats/group")
    Result<ShortLinkStatsRespDTO> groupShortLinkStats(
            @SpringQueryMap ShortLinkGroupStatsReqDTO requestParam);

    /**
     * 分页查询分组访问记录
     */
    @GetMapping("/stats/access-record/group")
    Result<Page<ShortLinkStatsAccessRecordRespDTO>>
    groupShortLinkStatsAccessRecord(
            @RequestParam("gid") String gid,
            @RequestParam("startDate") String startDate,
            @RequestParam("endDate") String endDate,
            @RequestParam("current") long current,
            @RequestParam("size") long size);

    default Result<Page<ShortLinkStatsAccessRecordRespDTO>>
    groupShortLinkStatsAccessRecord(
            ShortLinkGroupStatsAccessRecordReqDTO requestParam) {

        return groupShortLinkStatsAccessRecord(
                requestParam.getGid(),
                requestParam.getStartDate(),
                requestParam.getEndDate(),
                requestParam.getCurrent(),
                requestParam.getSize()
        );
    }

    /**
     * 分页查询单个短链接访问记录
     */
    @GetMapping("/stats/access-record")
    Result<Page<ShortLinkStatsAccessRecordRespDTO>>
    shortLinkStatsAccessRecord(
            @RequestParam("fullShortUrl") String fullShortUrl,
            @RequestParam("gid") String gid,
            @RequestParam("startDate") String startDate,
            @RequestParam("endDate") String endDate,
            @RequestParam("current") long current,
            @RequestParam("size") long size);

    default Result<Page<ShortLinkStatsAccessRecordRespDTO>>
    shortLinkStatsAccessRecord(
            ShortLinkStatsAccessRecordReqDTO requestParam) {

        return shortLinkStatsAccessRecord(
                requestParam.getFullShortUrl(),
                requestParam.getGid(),
                requestParam.getStartDate(),
                requestParam.getEndDate(),
                requestParam.getCurrent(),
                requestParam.getSize()
        );
    }
}