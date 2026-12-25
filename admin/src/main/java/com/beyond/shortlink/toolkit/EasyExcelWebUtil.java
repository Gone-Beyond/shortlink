package com.beyond.shortlink.toolkit;

import com.alibaba.excel.EasyExcel;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 将 Excel 工作簿写入下载响应。
 */
public final class EasyExcelWebUtil {

    private EasyExcelWebUtil() {
    }

    public static <T> void write(HttpServletResponse response, String filename, Class<T> head, List<T> rows)
            throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(filename + ".xlsx", StandardCharsets.UTF_8)
                .build()
                .toString());
        EasyExcel.write(response.getOutputStream(), head)
                .autoCloseStream(false)
                .sheet("批量创建结果")
                .doWrite(rows);
        response.flushBuffer();
    }
}
