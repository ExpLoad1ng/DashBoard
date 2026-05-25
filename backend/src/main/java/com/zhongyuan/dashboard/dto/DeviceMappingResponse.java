package com.zhongyuan.dashboard.dto;

import java.util.List;

public record DeviceMappingResponse(
    int received,
    int upserted,
    int failed,
    List<String> errors
) {
}
