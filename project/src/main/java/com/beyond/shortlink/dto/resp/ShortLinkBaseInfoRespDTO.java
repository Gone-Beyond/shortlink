package com.beyond.shortlink.dto.resp;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 成功创建的短链接。
 */
@Data
@AllArgsConstructor
public class ShortLinkBaseInfoRespDTO {

    private String describe;
    private String fullShortUrl;
    private String originUrl;
}
