package com.beyond.shortlink.dto.resp;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

/**
 * 批量创建结果，只包含成功创建的条目。
 */
@Data
@AllArgsConstructor
public class ShortLinkBatchCreateRespDTO {

    private Integer total;
    private List<ShortLinkBaseInfoRespDTO> baseLinkInfos;
}
