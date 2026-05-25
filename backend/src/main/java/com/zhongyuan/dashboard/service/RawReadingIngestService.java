package com.zhongyuan.dashboard.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhongyuan.dashboard.dto.DeviceMappingBatchRequest;
import com.zhongyuan.dashboard.dto.DeviceMappingResponse;
import com.zhongyuan.dashboard.dto.RawReadingBatchRequest;
import com.zhongyuan.dashboard.dto.RawReadingIngestResponse;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RawReadingIngestService {

    private static final DateTimeFormatter MYSQL_DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_REPORTED_ERRORS = 20;

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    public RawReadingIngestService(
        JdbcTemplate jdbcTemplate,
        TransactionTemplate transactionTemplate,
        ObjectMapper objectMapper
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
    }

    public RawReadingIngestResponse ingest(RawReadingBatchRequest request) {
        String sourceSystem = normalizeRequired(request.sourceSystem(), "sourceSystem");
        List<String> errors = new ArrayList<>();
        IngestCounters counters = transactionTemplate.execute(status -> {
            IngestCounters result = new IngestCounters();
            for (RawReadingBatchRequest.RawReadingItem item : request.readings()) {
                result.received++;
                try {
                    ResolvedDevice device = resolveDevice(sourceSystem, item);
                    int affectedRows = insertRawReading(sourceSystem, item, device);
                    if (affectedRows > 0) {
                        result.inserted++;
                    } else {
                        result.skipped++;
                    }
                } catch (RuntimeException ex) {
                    result.failed++;
                    rememberError(errors, item, ex.getMessage());
                    persistIngestError(sourceSystem, item, ex.getMessage());
                }
            }
            return result;
        });

        IngestCounters safeCounters = counters == null ? new IngestCounters() : counters;
        return new RawReadingIngestResponse(
            safeCounters.received,
            safeCounters.inserted,
            safeCounters.skipped,
            safeCounters.failed,
            errors
        );
    }

    public DeviceMappingResponse upsertDeviceMappings(DeviceMappingBatchRequest request) {
        String sourceSystem = normalizeRequired(request.sourceSystem(), "sourceSystem");
        List<String> errors = new ArrayList<>();
        MappingCounters counters = transactionTemplate.execute(status -> {
            MappingCounters result = new MappingCounters();
            for (DeviceMappingBatchRequest.DeviceMappingItem item : request.mappings()) {
                result.received++;
                try {
                    String externalDeviceId = normalizeRequired(item.externalDeviceId(), "externalDeviceId");
                    String deviceId = normalizeRequired(item.deviceId(), "deviceId");
                    if (findDevice(deviceId) == null) {
                        throw new IllegalArgumentException("Unknown deviceId: " + deviceId);
                    }
                    jdbcTemplate.update("""
                        INSERT INTO source_device_mappings (
                          source_system, external_device_id, device_id, enabled, created_at, updated_at
                        )
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON DUPLICATE KEY UPDATE
                          device_id=VALUES(device_id),
                          enabled=VALUES(enabled),
                          updated_at=VALUES(updated_at)
                        """,
                        sourceSystem,
                        externalDeviceId,
                        deviceId,
                        Boolean.FALSE.equals(item.enabled()) ? 0 : 1,
                        now(),
                        now()
                    );
                    result.upserted++;
                } catch (RuntimeException ex) {
                    result.failed++;
                    rememberError(errors, item.externalDeviceId(), ex.getMessage());
                }
            }
            return result;
        });

        MappingCounters safeCounters = counters == null ? new MappingCounters() : counters;
        return new DeviceMappingResponse(
            safeCounters.received,
            safeCounters.upserted,
            safeCounters.failed,
            errors
        );
    }

    private ResolvedDevice resolveDevice(String sourceSystem, RawReadingBatchRequest.RawReadingItem item) {
        String directDeviceId = trimToNull(item.deviceId());
        if (directDeviceId != null) {
            ResolvedDevice device = findDevice(directDeviceId);
            if (device == null) {
                throw new IllegalArgumentException("Unknown deviceId: " + directDeviceId);
            }
            assertBuildingMatches(item.buildingId(), device);
            return device;
        }

        String externalDeviceId = normalizeRequired(item.externalDeviceId(), "externalDeviceId");
        List<ResolvedDevice> mappedDevices = jdbcTemplate.query("""
            SELECT d.id, d.building_id
            FROM source_device_mappings m
            JOIN devices d ON d.id = m.device_id
            WHERE m.source_system = ?
              AND m.external_device_id = ?
              AND m.enabled = 1
            LIMIT 1
            """, (rs, rowNum) -> new ResolvedDevice(
            rs.getString("id"),
            rs.getString("building_id")
        ), sourceSystem, externalDeviceId);

        ResolvedDevice device = mappedDevices.isEmpty() ? findDevice(externalDeviceId) : mappedDevices.get(0);
        if (device == null) {
            throw new IllegalArgumentException("No enabled mapping for externalDeviceId: " + externalDeviceId);
        }
        assertBuildingMatches(item.buildingId(), device);
        return device;
    }

    private ResolvedDevice findDevice(String deviceId) {
        List<ResolvedDevice> devices = jdbcTemplate.query("""
            SELECT id, building_id
            FROM devices
            WHERE id = ?
            LIMIT 1
            """, (rs, rowNum) -> new ResolvedDevice(
            rs.getString("id"),
            rs.getString("building_id")
        ), deviceId);
        return devices.isEmpty() ? null : devices.get(0);
    }

    private void assertBuildingMatches(String requestedBuildingId, ResolvedDevice device) {
        String buildingId = trimToNull(requestedBuildingId);
        if (buildingId != null && !buildingId.equals(device.buildingId())) {
            throw new IllegalArgumentException(
                "buildingId " + buildingId + " does not match device " + device.deviceId()
            );
        }
    }

    private int insertRawReading(
        String sourceSystem,
        RawReadingBatchRequest.RawReadingItem item,
        ResolvedDevice device
    ) {
        boolean online = item.online() == null || item.online();
        NormalizedReading normalized = normalizeReading(sourceSystem, item, device, online);
        return jdbcTemplate.update("""
            INSERT INTO raw_sensor_readings (
              sample_time, building_id, device_id, electricity_kwh, water_ton,
              voltage, temperature_c, power_factor, online_status, source_status,
              created_at, source_system, external_event_id, payload_json
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE id = id
            """,
            normalized.sampleTimeText(),
            device.buildingId(),
            device.deviceId(),
            normalized.electricityKwh(),
            normalized.waterTon(),
            item.voltage(),
            item.temperatureC(),
            item.powerFactor(),
            online ? 1 : 0,
            normalized.sourceStatus(),
            now(),
            sourceSystem,
            trimToNull(item.externalEventId()),
            payloadJson(item)
        );
    }

    private NormalizedReading normalizeReading(
        String sourceSystem,
        RawReadingBatchRequest.RawReadingItem item,
        ResolvedDevice device,
        boolean online
    ) {
        LocalDateTime sampleTime = toBusinessTime(item.sampleTime());
        List<String> flags = new ArrayList<>();
        MeterState previousState = findMeterState(sourceSystem, device.deviceId());
        double maxReasonableFutureSeconds = 600;
        if (sampleTime.isAfter(LocalDateTime.now(BUSINESS_ZONE).plusSeconds((long) maxReasonableFutureSeconds))) {
            flags.add("FUTURE_SAMPLE");
        }

        Double electricity = normalizeCounter(
            item.electricityKwh(),
            item.cumulativeElectricityKwh(),
            previousState == null ? null : previousState.cumulativeElectricityKwh(),
            previousState,
            sampleTime,
            "ELECTRICITY",
            flags
        );
        Double water = normalizeCounter(
            item.waterTon(),
            item.cumulativeWaterTon(),
            previousState == null ? null : previousState.cumulativeWaterTon(),
            previousState,
            sampleTime,
            "WATER",
            flags
        );
        updateMeterState(sourceSystem, device.deviceId(), item, previousState, sampleTime);

        return new NormalizedReading(
            sampleTime.format(MYSQL_DATETIME),
            electricity,
            water,
            sourceStatus(item, online, flags)
        );
    }

    private Double normalizeCounter(
        Double periodValue,
        Double cumulativeValue,
        Double previousCumulativeValue,
        MeterState previousState,
        LocalDateTime sampleTime,
        String field,
        List<String> flags
    ) {
        if (periodValue != null) {
            return periodValue;
        }
        if (cumulativeValue == null) {
            return null;
        }
        if (previousState == null || previousCumulativeValue == null) {
            flags.add(field + "_COUNTER_BASELINE");
            return null;
        }
        if (!sampleTime.isAfter(previousState.sampleTime())) {
            flags.add(field + "_COUNTER_STALE");
            return null;
        }
        if (cumulativeValue + 0.0001 < previousCumulativeValue) {
            flags.add(field + "_COUNTER_RESET");
            return null;
        }
        return Math.round((cumulativeValue - previousCumulativeValue) * 1000.0) / 1000.0;
    }

    private MeterState findMeterState(String sourceSystem, String deviceId) {
        List<MeterState> states = jdbcTemplate.query("""
            SELECT sample_time, cumulative_electricity_kwh, cumulative_water_ton
            FROM source_device_meter_states
            WHERE source_system = ?
              AND device_id = ?
            LIMIT 1
            """, (rs, rowNum) -> new MeterState(
            rs.getTimestamp("sample_time").toLocalDateTime(),
            nullableDouble(rs, "cumulative_electricity_kwh"),
            nullableDouble(rs, "cumulative_water_ton")
        ), sourceSystem, deviceId);
        return states.isEmpty() ? null : states.get(0);
    }

    private void updateMeterState(
        String sourceSystem,
        String deviceId,
        RawReadingBatchRequest.RawReadingItem item,
        MeterState previousState,
        LocalDateTime sampleTime
    ) {
        if (item.cumulativeElectricityKwh() == null && item.cumulativeWaterTon() == null) {
            return;
        }
        if (previousState != null && !sampleTime.isAfter(previousState.sampleTime())) {
            return;
        }
        Double nextElectricity = item.cumulativeElectricityKwh() == null && previousState != null
            ? previousState.cumulativeElectricityKwh()
            : item.cumulativeElectricityKwh();
        Double nextWater = item.cumulativeWaterTon() == null && previousState != null
            ? previousState.cumulativeWaterTon()
            : item.cumulativeWaterTon();
        jdbcTemplate.update("""
            INSERT INTO source_device_meter_states (
              source_system, device_id, sample_time, cumulative_electricity_kwh,
              cumulative_water_ton, updated_at
            )
            VALUES (?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
              sample_time=VALUES(sample_time),
              cumulative_electricity_kwh=VALUES(cumulative_electricity_kwh),
              cumulative_water_ton=VALUES(cumulative_water_ton),
              updated_at=VALUES(updated_at)
            """,
            sourceSystem,
            deviceId,
            sampleTime.format(MYSQL_DATETIME),
            nextElectricity,
            nextWater,
            now()
        );
    }

    private void persistIngestError(
        String sourceSystem,
        RawReadingBatchRequest.RawReadingItem item,
        String errorMessage
    ) {
        jdbcTemplate.update("""
            INSERT INTO ingest_errors (
              source_system, external_event_id, error_message, payload_json, created_at
            )
            VALUES (?, ?, ?, ?, ?)
            """,
            sourceSystem,
            trimToNull(item.externalEventId()),
            truncate(errorMessage, 500),
            payloadJson(item),
            now()
        );
    }

    private String sourceStatus(RawReadingBatchRequest.RawReadingItem item, boolean online, List<String> flags) {
        String sourceStatus = trimToNull(item.sourceStatus());
        String baseStatus = sourceStatus == null ? online ? "NORMAL" : "OFFLINE" : sourceStatus;
        if (flags.isEmpty()) {
            return baseStatus;
        }
        return truncate(baseStatus + "," + String.join(",", flags), 64);
    }

    private LocalDateTime toBusinessTime(OffsetDateTime sampleTime) {
        return sampleTime.atZoneSameInstant(BUSINESS_ZONE).toLocalDateTime();
    }

    private Double nullableDouble(java.sql.ResultSet rs, String columnName) throws java.sql.SQLException {
        double value = rs.getDouble(columnName);
        return rs.wasNull() ? null : value;
    }

    private String payloadJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Cannot serialize payload", ex);
        }
    }

    private String now() {
        return LocalDateTime.now(BUSINESS_ZONE).format(MYSQL_DATETIME);
    }

    private String normalizeRequired(String value, String label) {
        String normalized = trimToNull(value);
        if (normalized == null) {
            throw new IllegalArgumentException(label + " is required");
        }
        return normalized;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private void rememberError(List<String> errors, Object item, String message) {
        if (errors.size() >= MAX_REPORTED_ERRORS) {
            return;
        }
        errors.add(String.valueOf(item) + ": " + message);
    }

    private record ResolvedDevice(String deviceId, String buildingId) {
    }

    private record MeterState(
        LocalDateTime sampleTime,
        Double cumulativeElectricityKwh,
        Double cumulativeWaterTon
    ) {
    }

    private record NormalizedReading(
        String sampleTimeText,
        Double electricityKwh,
        Double waterTon,
        String sourceStatus
    ) {
    }

    private static class IngestCounters {
        private int received;
        private int inserted;
        private int skipped;
        private int failed;
    }

    private static class MappingCounters {
        private int received;
        private int upserted;
        private int failed;
    }
}
