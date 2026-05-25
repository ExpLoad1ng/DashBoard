package com.zhongyuan.dashboard.controller;

import com.zhongyuan.dashboard.dto.DeviceMappingBatchRequest;
import com.zhongyuan.dashboard.dto.DeviceMappingResponse;
import com.zhongyuan.dashboard.dto.RawReadingBatchRequest;
import com.zhongyuan.dashboard.dto.RawReadingIngestResponse;
import com.zhongyuan.dashboard.service.RawReadingIngestService;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/ingest")
public class IngestController {

    private final RawReadingIngestService rawReadingIngestService;
    private final String apiKey;

    public IngestController(
        RawReadingIngestService rawReadingIngestService,
        @Value("${dashboard.ingest.api-key:}") String apiKey
    ) {
        this.rawReadingIngestService = rawReadingIngestService;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ready");
    }

    @PostMapping("/readings")
    public RawReadingIngestResponse ingestReadings(
        @RequestHeader(value = "X-Api-Key", required = false) String providedApiKey,
        @Valid @RequestBody RawReadingBatchRequest request
    ) {
        requireApiKey(providedApiKey);
        return rawReadingIngestService.ingest(request);
    }

    @PostMapping("/device-mappings")
    public DeviceMappingResponse upsertDeviceMappings(
        @RequestHeader(value = "X-Api-Key", required = false) String providedApiKey,
        @Valid @RequestBody DeviceMappingBatchRequest request
    ) {
        requireApiKey(providedApiKey);
        return rawReadingIngestService.upsertDeviceMappings(request);
    }

    private void requireApiKey(String providedApiKey) {
        if (apiKey.isEmpty()) {
            return;
        }
        if (!apiKey.equals(providedApiKey == null ? "" : providedApiKey.trim())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid ingest API key");
        }
    }
}
