package com.beyond.shortlink.remote.dto.resp;

import com.alibaba.excel.annotation.ExcelProperty;
import lombok.Data;

/**
 * 批量创建成功的条目，也是 Excel 的数据行。
 */
@Data
public class ShortLinkBaseInfoRespDTO {

    @ExcelProperty(value = "标题", index = 0)
    private String describe;

    @ExcelProperty(value = "短链接", index = 1)
    private String fullShortUrl;

    @ExcelProperty(value = "原始链接", index = 2)
    private String originUrl;
}
