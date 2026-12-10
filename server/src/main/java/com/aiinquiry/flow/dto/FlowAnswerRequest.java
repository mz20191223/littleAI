package com.aiinquiry.flow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class FlowAnswerRequest {

    @Schema(description = "单选：选项 key，如 o1 / o5（都不是）/ o6（说不好）", example = "o1")
    private String pick;

    @Schema(description = "多选：勾中的选项 key 列表，一屏可以勾好几条。层二（辨证型）用这个")
    private List<String> picks = new ArrayList<>();

    @Schema(description = "患者自己说的话，可空。传了就以它为准")
    private String text;
}
