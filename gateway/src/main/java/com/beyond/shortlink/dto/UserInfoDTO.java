package com.beyond.shortlink.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 网关认证通过后的用户身份
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UserInfoDTO(
        Long id,
        String username
) {
}
