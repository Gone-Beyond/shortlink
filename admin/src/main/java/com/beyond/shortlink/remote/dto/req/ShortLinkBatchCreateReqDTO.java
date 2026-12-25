package com.beyond.shortlink.remote.dto.req;

import com.alibaba.fastjson2.annotation.JSONField;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 批量创建短链接请求。原始链接与描述按下标一一对应。
 */
@Data
public class ShortLinkBatchCreateReqDTO {

    private List<String> originUrls;
    private List<String> describes;
    private String gid;
    private Integer createdType;
    private Integer validDateType;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    @JSONField(format = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime validDate;
}
