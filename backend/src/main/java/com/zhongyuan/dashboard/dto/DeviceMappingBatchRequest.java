package com.zhongyuan.dashboard.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record DeviceMappingBatchRequest(
    @NotBlank
    @Size(max = 64)
    String sourceSystem,

    @NotEmpty
    @Size(max = 5000)
    List<@Valid DeviceMappingItem> mappings
) {

    public record DeviceMappingItem(
        @NotBlank
        @Size(max = 128)
        String externalDeviceId,

        @NotBlank
        @Size(max = 64)
        String deviceId,

        Boolean enabled
    ) {
    }
}
