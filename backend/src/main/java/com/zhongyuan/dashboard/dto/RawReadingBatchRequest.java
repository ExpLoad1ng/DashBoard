package com.zhongyuan.dashboard.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record RawReadingBatchRequest(
    @NotBlank
    @Size(max = 64)
    String sourceSystem,

    @NotEmpty
    @Size(max = 5000)
    List<@Valid RawReadingItem> readings
) {

    public record RawReadingItem(
        @Size(max = 128)
        String externalEventId,

        @NotNull
        OffsetDateTime sampleTime,

        @Size(max = 32)
        String buildingId,

        @Size(max = 64)
        String deviceId,

        @Size(max = 128)
        String externalDeviceId,

        Double electricityKwh,
        Double waterTon,
        Double cumulativeElectricityKwh,
        Double cumulativeWaterTon,
        Double voltage,
        Double temperatureC,
        Double powerFactor,
        Boolean online,

        @Size(max = 64)
        String sourceStatus,

        Map<String, Object> payload
    ) {
        @JsonIgnore
        @AssertTrue(message = "deviceId or externalDeviceId is required")
        public boolean isDeviceIdentityPresent() {
            return hasText(deviceId) || hasText(externalDeviceId);
        }

        private static boolean hasText(String value) {
            return value != null && !value.trim().isEmpty();
        }
    }
}
