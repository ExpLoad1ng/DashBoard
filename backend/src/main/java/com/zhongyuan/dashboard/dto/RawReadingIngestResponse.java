package com.zhongyuan.dashboard.dto;

import java.util.List;

public record RawReadingIngestResponse(
    int received,
    int inserted,
    int skipped,
    int failed,
    List<String> errors
) {
}
