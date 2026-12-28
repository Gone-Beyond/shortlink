package com.beyond.shortlink;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 短链接网关服务启动类
 */
@SpringBootApplication
public class ShortLinkGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(ShortLinkGatewayApplication.class, args);
    }
}