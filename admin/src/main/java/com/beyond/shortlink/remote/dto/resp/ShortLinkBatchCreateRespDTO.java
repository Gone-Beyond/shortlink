package com.beyond.shortlink.remote.dto.resp;

import lombok.Data;

import java.util.List;

/**
 * 批量创建结果，只包含成功创建的条目。
 */
@Data
public class ShortLinkBatchCreateRespDTO {

    private Integer total;
    private List<ShortLinkBaseInfoRespDTO> baseLinkInfos;
}
