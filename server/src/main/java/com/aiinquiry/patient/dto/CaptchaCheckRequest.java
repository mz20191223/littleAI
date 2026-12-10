package com.aiinquiry.patient.dto;

import lombok.Data;

/** 校验时上报的字符。code 是用户照图输进来的 4 位字符。 */
@Data
public class CaptchaCheckRequest {

    private String id;

    private String code;
}
