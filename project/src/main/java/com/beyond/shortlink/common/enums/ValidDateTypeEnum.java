package com.beyond.shortlink.common.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;



@Getter
@RequiredArgsConstructor
public enum ValidDateTypeEnum {


    PERMANENT(0),

    CUSTOM(1);

    private final Integer type;


}
