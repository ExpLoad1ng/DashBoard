package com.zhongyuan.dashboard.service;

import com.zhongyuan.dashboard.dto.BuildingDetailResponse;
import com.zhongyuan.dashboard.dto.DashboardSnapshotResponse;
import com.zhongyuan.dashboard.model.BuildingProfile;
import jakarta.annotation.PostConstruct;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * 校园能耗大屏的核心业务服务。
 *
 * 数据链路为：Python 模拟传感器写入 raw_sensor_readings -> 本服务定时清洗成
 * cleaned_sensor_readings -> 聚合成大屏快照 -> REST 接口返回，同时通过 WebSocket 主动推送。
 *
 * 任务书中的“数据采集、预处理、聚合计算、实时驱动和下钻查询”主要落在这个服务中。
 * 服务层只向前端暴露清洗后的业务快照，避免前端直接依赖 raw 原始表，
 * 后续如果把 Python 模拟数据源替换成真实物联网平台，也不需要改动前端展示逻辑。
 */
@Service
public class CampusEnergyService {

    private static final DateTimeFormatter SNAPSHOT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int TREND_LIMIT = 30;
    // 只有采样点覆盖绝大多数设备时才进入趋势图，避免“只到一台设备数据”导致图表跳 0。
    private static final double COMPLETE_SAMPLE_RATIO = 0.95;

    private final SimpMessagingTemplate messagingTemplate;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final int maxRawRowsPerCycle;
    private final int startupMaxRawRows;
    // 楼栋静态底表：包含 SVG 绑定、所属区域、基准能耗和设备规模，是聚合计算的基线。
    private final List<BuildingProfile> profiles = List.of(
        new BuildingProfile("D01", "南1宿舍", "南苑宿舍区", "学生宿舍", "svg_21", 0.473, 0.706, 15.2, 2.4, 30),
        new BuildingProfile("D02", "南2宿舍", "南苑宿舍区", "学生宿舍", "svg_20", 0.474, 0.750, 15.5, 2.5, 30),
        new BuildingProfile("D03", "南3宿舍", "南苑宿舍区", "学生宿舍", "svg_19", 0.474, 0.792, 15.8, 2.6, 31),
        new BuildingProfile("D04", "南4宿舍", "南苑宿舍区", "学生宿舍", "svg_18", 0.474, 0.837, 16.1, 2.7, 31),
        new BuildingProfile("D05", "南5宿舍", "南苑宿舍区", "学生宿舍", "svg_17", 0.474, 0.881, 16.3, 2.7, 32),
        new BuildingProfile("D06", "南6宿舍", "南苑宿舍区", "学生宿舍", "svg_16", 0.474, 0.927, 16.6, 2.8, 32),
        new BuildingProfile("D07", "南7宿舍", "南苑宿舍区", "学生宿舍", "svg_32", 0.587, 0.473, 15.6, 2.4, 29),
        new BuildingProfile("D08", "南8宿舍", "南苑宿舍区", "学生宿舍", "svg_33", 0.585, 0.427, 15.4, 2.3, 29),
        new BuildingProfile("D09", "南9宿舍", "南苑宿舍区", "学生宿舍", "svg_34", 0.585, 0.383, 15.1, 2.3, 28),
        new BuildingProfile("D10", "南10宿舍", "南苑宿舍区", "学生宿舍", "svg_15", 0.393, 0.973, 16.8, 2.8, 33),
        new BuildingProfile("D11", "南11宿舍", "南苑宿舍区", "学生宿舍", "svg_14", 0.317, 0.973, 16.5, 2.7, 33),
        new BuildingProfile("D12", "南12宿舍", "南苑宿舍区", "学生宿舍", "svg_1", 0.211, 0.973, 16.2, 2.6, 32),
        new BuildingProfile("B01", "图书馆", "核心教学区", "公共服务", "svg_39", 0.060, 0.231, 12.8, 1.8, 48),
        new BuildingProfile("B02", "行政楼", "核心教学区", "管理办公", "svg_38", 0.184, 0.343, 8.6, 1.1, 36),
        new BuildingProfile("B03", "训练中心", "南区", "体育场馆", "svg_24", 0.262, 0.829, 10.5, 1.2, 28),
        new BuildingProfile("B04", "8-11号教学楼", "南区", "教学楼宇", "svg_28", 0.312, 0.650, 18.2, 2.2, 64),
        new BuildingProfile("B05", "3号教学楼", "中区", "教学楼宇", "svg_30", 0.350, 0.450, 11.9, 1.4, 44),
        new BuildingProfile("B06", "4号教学楼", "中区", "教学楼宇", "svg_29", 0.350, 0.548, 12.6, 1.5, 46),
        new BuildingProfile("B07", "2号实验楼", "中区", "实验科研", "svg_35", 0.337, 0.306, 15.4, 1.8, 52),
        new BuildingProfile("B08", "南苑餐厅", "生活服务区", "后勤保障", "svg_27", 0.463, 0.579, 9.2, 2.6, 31),
        new BuildingProfile("B09", "新苑餐厅", "生活服务区", "后勤保障", "svg_69", 0.586, 0.521, 10.1, 2.9, 33),
        new BuildingProfile("B10", "商务中心", "东区", "综合服务", "svg_25", 0.463, 0.639, 11.8, 1.7, 41),
        new BuildingProfile("B11", "2号组团楼", "东区", "综合服务", "svg_31", 0.460, 0.418, 9.8, 1.2, 34),
        new BuildingProfile("B12", "3号组团楼", "东区", "综合服务", "svg_36", 0.456, 0.231, 10.9, 1.3, 38),
        new BuildingProfile("B13", "教师公寓", "东区", "生活服务", "svg_37", 0.581, 0.200, 13.4, 1.7, 36)
    );

    private DashboardSnapshotResponse snapshot;

    public CampusEnergyService(
        SimpMessagingTemplate messagingTemplate,
        JdbcTemplate jdbcTemplate,
        TransactionTemplate transactionTemplate,
        @Value("${dashboard.ingest.max-raw-rows-per-cycle:6000}") int maxRawRowsPerCycle,
        @Value("${dashboard.ingest.startup-max-raw-rows:60000}") int startupMaxRawRows
    ) {
        this.messagingTemplate = messagingTemplate;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
        this.maxRawRowsPerCycle = Math.max(1, maxRawRowsPerCycle);
        this.startupMaxRawRows = Math.max(this.maxRawRowsPerCycle, startupMaxRawRows);
    }

    @PostConstruct
    public synchronized void initialize() {
        // 启动时先补齐库表和目录，再追赶历史原始数据，保证页面首次打开就有趋势数据。
        // 对应任务书中的“系统总体架构设计”和“数据库结构设计”：
        // 后端启动时自动完成表结构、楼栋目录和设备目录初始化，减少手工建库步骤。
        ensureDataDirectory();
        initializeDatabase();
        seedCatalog();
        catchUpRawDataOnStartup();
        rebuildSnapshot();
    }

    @Scheduled(initialDelay = 1500L, fixedDelay = 1500L)
    public synchronized void refreshCampusMetrics() {
        // 定时任务是实时链路的驱动器：每轮清洗新数据、重建快照、主动推送给前端。
        // 这就是任务书里“后端数据变化后低延迟推送到前端”的实现方式。
        // fixedDelay=1500L 表示上一轮完成 1.5 秒后再执行下一轮，避免清洗任务并发重叠。
        ingestAndCleanRawData();
        rebuildSnapshot();
        messagingTemplate.convertAndSend("/topic/campus-energy", snapshot);
    }

    public synchronized DashboardSnapshotResponse getSnapshot() {
        return snapshot;
    }

    public synchronized List<DashboardSnapshotResponse.BuildingCard> getBuildings() {
        return buildBuildingCards();
    }

    public synchronized List<DashboardSnapshotResponse.AlarmItem> getAlarms() {
        return buildAlarmItems();
    }

    public synchronized BuildingDetailResponse getBuildingDetail(String buildingId) {
        // 楼栋详情用于地图/排行榜下钻：聚合指标 + 趋势 + 设备清单一次性返回。
        BuildingAggregate aggregate = buildAggregates().get(buildingId);
        BuildingProfile profile = findProfile(buildingId);
        if (profile == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown building id: " + buildingId);
        }
        if (aggregate == null) {
            aggregate = BuildingAggregate.empty(profile);
        }

        List<DeviceReading> devices = latestDeviceReadings().stream()
            .filter(reading -> buildingId.equals(reading.buildingId()))
            .sorted(Comparator.comparing(DeviceReading::deviceName))
            .toList();

        List<BuildingDetailResponse.DeviceItem> offlineDevices = devices.stream()
            .filter(reading -> !reading.online())
            .map(this::toDeviceItem)
            .toList();
        List<BuildingDetailResponse.DeviceItem> alertDevices = devices.stream()
            .filter(reading -> reading.online() && !"NORMAL".equals(reading.detectedIssue()))
            .map(this::toDeviceItem)
            .toList();
        List<BuildingDetailResponse.DeviceItem> onlineDevices = devices.stream()
            .filter(DeviceReading::online)
            .map(this::toDeviceItem)
            .toList();

        Map<String, Integer> deviceStatus = new LinkedHashMap<>();
        deviceStatus.put("离线", offlineDevices.size());
        deviceStatus.put("在线", onlineDevices.size());
        deviceStatus.put("告警", alertDevices.size());

        return new BuildingDetailResponse(
            profile.id(),
            profile.name(),
            profile.area(),
            profile.category(),
            profile.svgId(),
            round(aggregate.electricityKwh()),
            round(aggregate.waterTon()),
            round(aggregate.onlineRate()),
            alertDevices.size(),
            round(aggregate.loadRate()),
            round(aggregate.temperatureC()),
            buildBuildingTrend(buildingId),
            deviceStatus,
            onlineDevices,
            offlineDevices,
            alertDevices
        );
    }

    private void ensureDataDirectory() {
        try {
            Files.createDirectories(Path.of("data"));
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot create backend data directory", ex);
        }
    }

    private void initializeDatabase() {
        // 后端和 Python 数据源都能创建同一套表结构，方便单独启动任一端进行调试。
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS buildings (
              id VARCHAR(32) PRIMARY KEY,
              name VARCHAR(100) NOT NULL,
              area VARCHAR(100) NOT NULL,
              category VARCHAR(100) NOT NULL,
              svg_id VARCHAR(32) NOT NULL,
              label_x DOUBLE NOT NULL,
              label_y DOUBLE NOT NULL,
              base_electricity DOUBLE NOT NULL,
              base_water DOUBLE NOT NULL,
              device_total INT NOT NULL
            )
            """);
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS devices (
              id VARCHAR(64) PRIMARY KEY,
              building_id VARCHAR(32) NOT NULL,
              name VARCHAR(160) NOT NULL,
              type VARCHAR(80) NOT NULL,
              rated_power DOUBLE NOT NULL
            )
            """);
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS raw_sensor_readings (
              id BIGINT PRIMARY KEY AUTO_INCREMENT,
              sample_time DATETIME NOT NULL,
              building_id VARCHAR(32) NOT NULL,
              device_id VARCHAR(64) NOT NULL,
              electricity_kwh DOUBLE,
              water_ton DOUBLE,
              voltage DOUBLE,
              temperature_c DOUBLE,
              power_factor DOUBLE,
              online_status TINYINT NOT NULL,
              source_status VARCHAR(64) NOT NULL,
              created_at DATETIME NOT NULL,
              source_system VARCHAR(64) NOT NULL DEFAULT 'simulator',
              external_event_id VARCHAR(128),
              payload_json JSON
            )
            """);
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS cleaned_sensor_readings (
              raw_id BIGINT PRIMARY KEY,
              sample_time DATETIME NOT NULL,
              building_id VARCHAR(32) NOT NULL,
              device_id VARCHAR(64) NOT NULL,
              electricity_kwh DOUBLE NOT NULL,
              water_ton DOUBLE NOT NULL,
              voltage DOUBLE NOT NULL,
              temperature_c DOUBLE NOT NULL,
              power_factor DOUBLE NOT NULL,
              online_status TINYINT NOT NULL,
              cleaning_action VARCHAR(255) NOT NULL,
              detected_issue VARCHAR(64) NOT NULL,
              cleaned_at DATETIME NOT NULL
            )
            """);
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS source_device_mappings (
              id BIGINT PRIMARY KEY AUTO_INCREMENT,
              source_system VARCHAR(64) NOT NULL,
              external_device_id VARCHAR(128) NOT NULL,
              device_id VARCHAR(64) NOT NULL,
              enabled TINYINT NOT NULL DEFAULT 1,
              created_at DATETIME NOT NULL,
              updated_at DATETIME NOT NULL,
              UNIQUE KEY uk_source_device (source_system, external_device_id),
              INDEX idx_mapping_device (device_id)
            )
            """);
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS ingest_errors (
              id BIGINT PRIMARY KEY AUTO_INCREMENT,
              source_system VARCHAR(64) NOT NULL,
              external_event_id VARCHAR(128),
              error_message VARCHAR(500) NOT NULL,
              payload_json JSON,
              created_at DATETIME NOT NULL,
              INDEX idx_ingest_errors_created (created_at),
              INDEX idx_ingest_errors_source (source_system)
            )
            """);
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS source_device_meter_states (
              source_system VARCHAR(64) NOT NULL,
              device_id VARCHAR(64) NOT NULL,
              sample_time DATETIME NOT NULL,
              cumulative_electricity_kwh DOUBLE,
              cumulative_water_ton DOUBLE,
              updated_at DATETIME NOT NULL,
              PRIMARY KEY (source_system, device_id),
              INDEX idx_meter_states_sample (sample_time)
            )
            """);
        addColumnIfMissing("raw_sensor_readings", "source_system", "VARCHAR(64) NOT NULL DEFAULT 'simulator'");
        addColumnIfMissing("raw_sensor_readings", "external_event_id", "VARCHAR(128)");
        addColumnIfMissing("raw_sensor_readings", "payload_json", "JSON");
        createIndexIfMissing("raw_sensor_readings", "idx_raw_sample", "sample_time");
        createIndexIfMissing("raw_sensor_readings", "idx_raw_device", "device_id, id");
        createUniqueIndexIfMissing("raw_sensor_readings", "uk_raw_source_event", "source_system, external_event_id");
        createIndexIfMissing("cleaned_sensor_readings", "idx_clean_sample", "sample_time");
        createIndexIfMissing("cleaned_sensor_readings", "idx_clean_building", "building_id");
        createIndexIfMissing("cleaned_sensor_readings", "idx_clean_device", "device_id, raw_id");
    }

    private void seedCatalog() {
        // 使用 ON DUPLICATE KEY UPDATE 让楼栋配置可重复同步，不会因为重启而产生重复数据。
        for (BuildingProfile profile : profiles) {
            jdbcTemplate.update("""
                INSERT INTO buildings (
                  id, name, area, category, svg_id, label_x, label_y,
                  base_electricity, base_water, device_total
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                  name=VALUES(name),
                  area=VALUES(area),
                  category=VALUES(category),
                  svg_id=VALUES(svg_id),
                  label_x=VALUES(label_x),
                  label_y=VALUES(label_y),
                  base_electricity=VALUES(base_electricity),
                  base_water=VALUES(base_water),
                  device_total=VALUES(device_total)
                """,
                profile.id(),
                profile.name(),
                profile.area(),
                profile.category(),
                profile.svgId(),
                profile.labelX(),
                profile.labelY(),
                profile.baseElectricity(),
                profile.baseWater(),
                profile.deviceTotal()
            );

            int existingDevices = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM devices WHERE building_id = ?",
                Integer.class,
                profile.id()
            );
            if (existingDevices == 0) {
                seedDevices(profile);
            }
        }
    }

    private void seedDevices(BuildingProfile profile) {
        String[] types = {"智能电表", "采集终端", "照明回路", "空调主机", "配电柜", "水泵", "风机盘管"};
        // 设备目录只在缺失时补种；真实项目中这一部分通常来自资产台账或物联网平台。
        for (int index = 1; index <= profile.deviceTotal(); index++) {
            String type = types[(Math.abs(profile.id().hashCode()) + index) % types.length];
            jdbcTemplate.update("""
                INSERT INTO devices (id, building_id, name, type, rated_power)
                VALUES (?, ?, ?, ?, ?)
                """,
                profile.id() + "-DEV-" + String.format("%03d", index),
                profile.id(),
                profile.name() + "-" + type + String.format("%02d", index),
                type,
                round(0.8 + (index % 7) * 0.18)
            );
        }
    }

    private void catchUpRawDataOnStartup() {
        // 服务停过一段时间后，MySQL 里可能已经积压了原始数据；启动时先批量追赶清洗。
        int cleanedRows = 0;
        while (cleanedRows < startupMaxRawRows) {
            int batchCount = ingestAndCleanRawData();
            cleanedRows += batchCount;
            if (batchCount < maxRawRowsPerCycle) {
                break;
            }
        }
    }

    private void createIndexIfMissing(String tableName, String indexName, String columns) {
        // MySQL 没有通用的 CREATE INDEX IF NOT EXISTS，因此先查 information_schema 再创建。
        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM information_schema.statistics
            WHERE table_schema = DATABASE()
              AND table_name = ?
              AND index_name = ?
            """, Integer.class, tableName, indexName);
        if (count == null || count > 0) {
            return;
        }
        jdbcTemplate.execute("CREATE INDEX " + indexName + " ON " + tableName + " (" + columns + ")");
    }

    private void createUniqueIndexIfMissing(String tableName, String indexName, String columns) {
        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM information_schema.statistics
            WHERE table_schema = DATABASE()
              AND table_name = ?
              AND index_name = ?
            """, Integer.class, tableName, indexName);
        if (count == null || count > 0) {
            return;
        }
        jdbcTemplate.execute("CREATE UNIQUE INDEX " + indexName + " ON " + tableName + " (" + columns + ")");
    }

    private void addColumnIfMissing(String tableName, String columnName, String definition) {
        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = ?
              AND column_name = ?
            """, Integer.class, tableName, columnName);
        if (count == null || count > 0) {
            return;
        }
        jdbcTemplate.execute("ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + definition);
    }

    private int ingestAndCleanRawData() {
        // 只拉取尚未清洗的原始行，按 id 顺序批处理，避免重复清洗和长事务。
        // LEFT JOIN cleaned_sensor_readings 用来找出“raw 表有、cleaned 表没有”的数据，
        // 相当于增量消费原始采样。Python 数据源可以持续写 raw，后端可以持续追赶处理。
        List<RawReading> rawReadings = jdbcTemplate.query("""
            SELECT r.*
            FROM raw_sensor_readings r
            LEFT JOIN cleaned_sensor_readings c ON c.raw_id = r.id
            WHERE c.raw_id IS NULL
            ORDER BY r.id
            LIMIT ?
            """, this::mapRawReading, maxRawRowsPerCycle);

        if (rawReadings.isEmpty()) {
            return 0;
        }

        Map<String, PreviousReading> previousCache = new LinkedHashMap<>();
        List<Object[]> cleanedRows = new ArrayList<>();
        for (RawReading raw : rawReadings) {
            // 坏值修正需要参考同设备上一条清洗值，缓存可减少同一批次里的重复查询。
            // previousCache 是清洗质量的关键：同设备连续出现缺失、负数或尖峰时，
            // 系统优先使用上一条可信值兜底，而不是把异常值直接带入展示层。
            PreviousReading previous = previousCache.computeIfAbsent(raw.deviceId(), this::previousReading);
            CleanedReading cleaned = clean(raw, previous);
            cleanedRows.add(new Object[] {
                cleaned.rawId(),
                cleaned.sampleTime(),
                cleaned.buildingId(),
                cleaned.deviceId(),
                cleaned.electricityKwh(),
                cleaned.waterTon(),
                cleaned.voltage(),
                cleaned.temperatureC(),
                cleaned.powerFactor(),
                cleaned.online() ? 1 : 0,
                cleaned.cleaningAction(),
                cleaned.detectedIssue(),
                LocalDateTime.now().format(SNAPSHOT_TIME)
            });
            previousCache.put(raw.deviceId(), cleaned.toPreviousReading());
        }

        // 批量写入 cleaned_sensor_readings，raw_id 作为主键。
        // ON DUPLICATE KEY UPDATE 保证重复执行清洗任务时不会产生重复记录，
        // 这也是系统稳定性测试中防止清洗表数据膨胀的重要处理。
        transactionTemplate.executeWithoutResult(status -> jdbcTemplate.batchUpdate("""
            INSERT INTO cleaned_sensor_readings (
              raw_id, sample_time, building_id, device_id, electricity_kwh,
              water_ton, voltage, temperature_c, power_factor, online_status,
              cleaning_action, detected_issue, cleaned_at
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
              sample_time=VALUES(sample_time),
              building_id=VALUES(building_id),
              device_id=VALUES(device_id),
              electricity_kwh=VALUES(electricity_kwh),
              water_ton=VALUES(water_ton),
              voltage=VALUES(voltage),
              temperature_c=VALUES(temperature_c),
              power_factor=VALUES(power_factor),
              online_status=VALUES(online_status),
              cleaning_action=VALUES(cleaning_action),
              detected_issue=VALUES(detected_issue),
              cleaned_at=VALUES(cleaned_at)
            """, cleanedRows));

        return rawReadings.size();
    }

    private CleanedReading clean(RawReading raw, PreviousReading previous) {
        // 清洗策略：离线设备归零；缺失/负数/尖峰使用上一有效值或同楼栋基线回填。
        // 任务书要求“剔除异常值，并在后端完成复杂聚合计算”。
        // 本项目没有简单删除异常行，而是保留 raw 原始记录，再生成 cleaned 清洗记录：
        // raw 表保证可追溯，cleaned 表保证前端展示稳定可信。
        BuildingProfile profile = findProfile(raw.buildingId());
        int deviceTotal = profile == null ? 30 : profile.deviceTotal();
        double expectedElectricity = (profile == null ? 12.0 : profile.baseElectricity()) / Math.max(1, deviceTotal);
        double expectedWater = (profile == null ? 1.8 : profile.baseWater()) / Math.max(1, deviceTotal);
        List<String> actions = new ArrayList<>();

        if (!raw.online()) {
            // 离线设备没有可靠能耗读数，因此电、水、电压、功率因数归零，
            // detected_issue 标记为 OFFLINE，前端会把它归入离线设备清单和异常统计。
            String issue = "OFFLINE";
            return new CleanedReading(raw.id(), raw.sampleTime(), raw.buildingId(), raw.deviceId(), 0, 0, 0, previous.temperatureC(), 0, false, "OFFLINE_ZEROED", issue);
        }

        double electricity = fixEnergyValue(raw.electricityKwh(), previous.electricityKwh(), expectedElectricity, "electricity", actions);
        double water = fixEnergyValue(raw.waterTon(), previous.waterTon(), expectedWater, "water", actions);
        double voltage = fixRangeValue(raw.voltage(), previous.voltage(), 150, 280, 220, "voltage", actions);
        double temperature = fixRangeValue(raw.temperatureC(), previous.temperatureC(), -10, 60, 24.5, "temperature", actions);
        double powerFactor = fixRangeValue(raw.powerFactor(), previous.powerFactor(), 0.1, 1.0, 0.9, "power_factor", actions);
        String issue = detectIssue(electricity, expectedElectricity, voltage, temperature, powerFactor);
        String cleaningAction = actions.isEmpty() ? "PASS" : String.join(",", actions);

        return new CleanedReading(
            raw.id(),
            raw.sampleTime(),
            raw.buildingId(),
            raw.deviceId(),
            round(electricity),
            round(water),
            round(voltage),
            round(temperature),
            round(powerFactor),
            true,
            cleaningAction,
            issue
        );
    }

    private double fixEnergyValue(Double value, double previous, double expected, String field, List<String> actions) {
        // 能耗类字段的清洗规则：
        // 缺失值、负数、超过楼栋基线 4 倍的尖峰值都不直接进入展示，
        // 优先使用上一条有效清洗值，没有历史值时再回退到同楼栋基线 expected。
        // actions 会记录修正原因，写入 cleaned_sensor_readings.cleaning_action。
        if (value == null || Double.isNaN(value) || Double.isInfinite(value)) {
            actions.add(field + "_MISSING_FILLED");
            return previous > 0 ? previous : expected;
        }
        if (value < 0) {
            actions.add(field + "_NEGATIVE_FIXED");
            return previous > 0 ? previous : expected;
        }
        if (value > expected * 4.0) {
            actions.add(field + "_SPIKE_CAPPED");
            return previous > 0 ? previous : expected;
        }
        return value;
    }

    private double fixRangeValue(Double value, double previous, double min, double max, double fallback, String field, List<String> actions) {
        // 电压、温度、功率因数这类状态字段先用安全范围清洗。
        // 例如电压小于 150 或大于 280 属于明显坏值，先修正；
        // 修正之后再由 detectIssue 按业务阈值判断是否需要告警。
        if (value == null || Double.isNaN(value) || Double.isInfinite(value)) {
            actions.add(field + "_MISSING_FILLED");
            return previous > 0 ? previous : fallback;
        }
        if (value < min || value > max) {
            actions.add(field + "_BAD_VALUE_FIXED");
            return previous > 0 ? previous : fallback;
        }
        return value;
    }

    private String detectIssue(double electricity, double expectedElectricity, double voltage, double temperature, double powerFactor) {
        // 异常不是随机文案，而是根据清洗后的电压、温度、功率因数和电耗阈值检测出来的。
        // 这个方法对应任务书中的“设备故障率、异常值剔除和告警判断”。
        // 返回值会进入 DashboardSnapshotResponse.AlarmItem，并最终显示到前端告警列表和设备侧边栏。
        if (voltage < 200) {
            return "VOLTAGE_LOW";
        }
        if (voltage > 242) {
            return "VOLTAGE_HIGH";
        }
        if (temperature > 31.5) {
            return "TEMPERATURE_HIGH";
        }
        if (powerFactor < 0.76) {
            return "POWER_FACTOR_LOW";
        }
        if (electricity > expectedElectricity * 1.65) {
            return "ELECTRICITY_OVERLOAD";
        }
        return "NORMAL";
    }

    private void rebuildSnapshot() {
        // 快照是前端大屏的主数据包，包含顶部指标、趋势、排行、区域在线率、告警和地图热力。
        // 任务书要求“后端完成聚合计算，减轻前端计算压力”。
        // 因此这里把前端需要的所有结构一次性组装成 DashboardSnapshotResponse：
        // 前端只负责渲染，不再重复计算总能耗、在线率、排行、热力和告警。
        List<DashboardSnapshotResponse.BuildingCard> buildingCards = buildBuildingCards();
        double totalElectricity = buildingCards.stream().mapToDouble(DashboardSnapshotResponse.BuildingCard::electricityKwh).sum();
        double totalWater = buildingCards.stream().mapToDouble(DashboardSnapshotResponse.BuildingCard::waterTon).sum();
        int totalDevices = buildingCards.stream().mapToInt(DashboardSnapshotResponse.BuildingCard::deviceTotal).sum();
        int totalOnline = buildingCards.stream().mapToInt(DashboardSnapshotResponse.BuildingCard::deviceOnline).sum();
        int totalAlerts = buildingCards.stream().mapToInt(DashboardSnapshotResponse.BuildingCard::alertCount).sum();

        snapshot = new DashboardSnapshotResponse(
            LocalDateTime.now().format(SNAPSHOT_TIME),
            new DashboardSnapshotResponse.SummaryMetrics(
                round(totalElectricity),
                round(totalWater),
                totalAlerts,
                totalDevices,
                round(percent(totalOnline, totalDevices)),
                round(totalElectricity * 0.57)
            ),
            buildCampusTrend(),
            buildingCards,
            buildAreaRates(buildingCards),
            buildAlarmItems(),
            buildMapHeat(buildingCards)
        );
    }

    private List<DashboardSnapshotResponse.BuildingCard> buildBuildingCards() {
        Map<String, BuildingAggregate> aggregateMap = buildAggregates();
        return profiles.stream()
            .map(profile -> {
                BuildingAggregate aggregate = aggregateMap.getOrDefault(profile.id(), BuildingAggregate.empty(profile));
                return new DashboardSnapshotResponse.BuildingCard(
                    profile.id(),
                    profile.name(),
                    profile.area(),
                    profile.category(),
                    profile.svgId(),
                    round(aggregate.electricityKwh()),
                    round(aggregate.waterTon()),
                    aggregate.alertCount(),
                    aggregate.onlineCount(),
                    aggregate.deviceTotal(),
                    round(aggregate.onlineRate()),
                    round(aggregate.loadRate()),
                    round(aggregate.temperatureC())
                );
            })
            .sorted(Comparator.comparingDouble(DashboardSnapshotResponse.BuildingCard::electricityKwh).reversed())
            .toList();
    }

    private Map<String, BuildingAggregate> buildAggregates() {
        // 所有楼栋指标都基于“最新完整采样点”的设备读数聚合，避免局部新数据造成在线率闪动。
        Map<String, List<DeviceReading>> grouped = latestDeviceReadings().stream()
            .collect(Collectors.groupingBy(DeviceReading::buildingId, LinkedHashMap::new, Collectors.toList()));
        Map<String, BuildingAggregate> result = new LinkedHashMap<>();

        for (BuildingProfile profile : profiles) {
            List<DeviceReading> readings = grouped.getOrDefault(profile.id(), List.of());
            int deviceTotal = Math.max(profile.deviceTotal(), readings.size());
            int onlineCount = (int) readings.stream().filter(DeviceReading::online).count();
            int alertCount = (int) readings.stream()
                .filter(reading -> reading.online() && !"NORMAL".equals(reading.detectedIssue()))
                .count();
            double electricity = readings.stream().mapToDouble(DeviceReading::electricityKwh).sum();
            double water = readings.stream().mapToDouble(DeviceReading::waterTon).sum();
            double temperature = readings.stream()
                .filter(DeviceReading::online)
                .mapToDouble(DeviceReading::temperatureC)
                .average()
                .orElse(24.5);
            double baselineRatio = profile.baseElectricity() <= 0 ? 0 : electricity / profile.baseElectricity();
            double loadRate = clampDouble(36 + baselineRatio * 30 + alertCount * 2.6, 30, 88);

            result.put(profile.id(), new BuildingAggregate(
                profile,
                electricity,
                water,
                deviceTotal,
                onlineCount,
                alertCount,
                percent(onlineCount, deviceTotal),
                loadRate,
                temperature
            ));
        }
        return result;
    }

    private List<DeviceReading> latestDeviceReadings() {
        // 优先使用最新完整采样点；若数据库刚初始化尚无完整点，则回退到每台设备最新读数。
        String sampleTime = latestCompleteSampleTime();
        if (sampleTime != null) {
            return jdbcTemplate.query("""
                SELECT c.*, d.name AS device_name, d.type AS device_type, b.name AS building_name
                FROM cleaned_sensor_readings c
                JOIN devices d ON d.id = c.device_id
                JOIN buildings b ON b.id = c.building_id
                WHERE c.sample_time = ?
                ORDER BY c.building_id, d.name
                """, this::mapDeviceReading, sampleTime);
        }

        return jdbcTemplate.query("""
            SELECT c.*, d.name AS device_name, d.type AS device_type, b.name AS building_name
            FROM cleaned_sensor_readings c
            JOIN (
              SELECT device_id, MAX(raw_id) AS raw_id
              FROM cleaned_sensor_readings
              GROUP BY device_id
            ) latest ON latest.raw_id = c.raw_id
            JOIN devices d ON d.id = c.device_id
            JOIN buildings b ON b.id = c.building_id
            ORDER BY c.building_id, d.name
            """, this::mapDeviceReading);
    }

    private List<DashboardSnapshotResponse.TrendPoint> buildCampusTrend() {
        // 趋势图按 sample_time 聚合，只保留覆盖设备数足够的采样点，保证曲线连续可信。
        int minimumDeviceCount = minimumCompleteDeviceCount();
        List<DashboardSnapshotResponse.TrendPoint> points = jdbcTemplate.query("""
            SELECT sample_time, SUM(electricity_kwh) AS electricity_kwh, SUM(water_ton) AS water_ton
            FROM cleaned_sensor_readings
            GROUP BY sample_time
            HAVING COUNT(DISTINCT device_id) >= ?
            ORDER BY sample_time DESC
            LIMIT ?
            """, (rs, rowNum) -> new DashboardSnapshotResponse.TrendPoint(
                compactTime(rs.getString("sample_time")),
                round(rs.getDouble("electricity_kwh")),
                round(rs.getDouble("water_ton"))
            ), minimumDeviceCount, TREND_LIMIT);
        return reverse(points);
    }

    private List<DashboardSnapshotResponse.TrendPoint> buildBuildingTrend(String buildingId) {
        // 楼栋趋势与全校趋势同理，只是完整性阈值按该楼栋设备数量单独计算。
        int minimumDeviceCount = minimumBuildingDeviceCount(buildingId);
        List<DashboardSnapshotResponse.TrendPoint> points = jdbcTemplate.query("""
            SELECT sample_time, SUM(electricity_kwh) AS electricity_kwh, SUM(water_ton) AS water_ton
            FROM cleaned_sensor_readings
            WHERE building_id = ?
            GROUP BY sample_time
            HAVING COUNT(DISTINCT device_id) >= ?
            ORDER BY sample_time DESC
            LIMIT ?
            """, (rs, rowNum) -> new DashboardSnapshotResponse.TrendPoint(
                compactTime(rs.getString("sample_time")),
                round(rs.getDouble("electricity_kwh")),
                round(rs.getDouble("water_ton"))
            ), buildingId, minimumDeviceCount, TREND_LIMIT);
        return reverse(points);
    }

    private List<DashboardSnapshotResponse.AreaOnlineRate> buildAreaRates(List<DashboardSnapshotResponse.BuildingCard> buildingCards) {
        return buildingCards.stream()
            .collect(Collectors.groupingBy(
                DashboardSnapshotResponse.BuildingCard::area,
                LinkedHashMap::new,
                Collectors.toList()
            ))
            .entrySet()
            .stream()
            .map(entry -> {
                int total = entry.getValue().stream().mapToInt(DashboardSnapshotResponse.BuildingCard::deviceTotal).sum();
                int online = entry.getValue().stream().mapToInt(DashboardSnapshotResponse.BuildingCard::deviceOnline).sum();
                return new DashboardSnapshotResponse.AreaOnlineRate(entry.getKey(), online, total, round(percent(online, total)));
            })
            .sorted(Comparator.comparingDouble(DashboardSnapshotResponse.AreaOnlineRate::onlineRate).reversed())
            .toList();
    }

    private List<DashboardSnapshotResponse.MapHeatItem> buildMapHeat(List<DashboardSnapshotResponse.BuildingCard> buildingCards) {
        // 地图热力项把实时聚合值映射回 SVG 楼栋 id，由前端负责着色和点击联动。
        Map<String, DashboardSnapshotResponse.BuildingCard> cardMap = buildingCards.stream()
            .collect(Collectors.toMap(DashboardSnapshotResponse.BuildingCard::id, card -> card));
        return profiles.stream()
            .map(profile -> {
                DashboardSnapshotResponse.BuildingCard card = cardMap.get(profile.id());
                return new DashboardSnapshotResponse.MapHeatItem(
                    profile.id(),
                    profile.name(),
                    profile.svgId(),
                    profile.area(),
                    profile.labelX(),
                    profile.labelY(),
                    card == null ? 0 : card.electricityKwh(),
                    card == null ? 0 : card.waterTon(),
                    card == null ? 0 : card.alertCount(),
                    card == null ? 0 : card.onlineRate()
                );
            })
            .toList();
    }

    private List<DashboardSnapshotResponse.AlarmItem> buildAlarmItems() {
        return latestDeviceReadings().stream()
            .filter(reading -> reading.online() && !"NORMAL".equals(reading.detectedIssue()))
            .sorted(Comparator.comparing(DeviceReading::rawId).reversed())
            .limit(10)
            .map(reading -> new DashboardSnapshotResponse.AlarmItem(
                reading.rawId(),
                alarmLevel(reading.detectedIssue()),
                reading.buildingId(),
                reading.buildingName(),
                reading.deviceName(),
                issueMessage(reading.detectedIssue(), reading),
                reading.sampleTime()
            ))
            .toList();
    }

    private BuildingDetailResponse.DeviceItem toDeviceItem(DeviceReading reading) {
        // 侧边栏直接展示真实设备状态：离线、在线或由规则检测出的告警。
        String status = !reading.online() ? "离线" : "NORMAL".equals(reading.detectedIssue()) ? "在线" : "告警";
        return new BuildingDetailResponse.DeviceItem(
            reading.deviceId(),
            reading.deviceName(),
            reading.deviceType(),
            status,
            "在线".equals(status) ? "运行稳定，数据正常回传" : issueMessage(reading.detectedIssue(), reading),
            reading.sampleTime(),
            deviceMetric(reading)
        );
    }

    private String deviceMetric(DeviceReading reading) {
        if (!reading.online()) {
            return "信号强度 0%";
        }
        if (!"NORMAL".equals(reading.detectedIssue())) {
            return "温度 " + round(reading.temperatureC()) + "℃ / 电压 " + round(reading.voltage()) + "V";
        }
        return "功率因数 " + round(reading.powerFactor()) + " / 电压 " + round(reading.voltage()) + "V";
    }

    private String issueMessage(String issue, DeviceReading reading) {
        return switch (issue) {
            case "OFFLINE" -> "设备心跳中断，采集链路未返回有效数据";
            case "VOLTAGE_LOW" -> "电压低于安全阈值，当前 " + round(reading.voltage()) + "V";
            case "VOLTAGE_HIGH" -> "电压高于安全阈值，当前 " + round(reading.voltage()) + "V";
            case "TEMPERATURE_HIGH" -> "设备温升异常，当前 " + round(reading.temperatureC()) + "℃";
            case "POWER_FACTOR_LOW" -> "功率因数偏低，当前 " + round(reading.powerFactor());
            case "ELECTRICITY_OVERLOAD" -> "单位时间电耗明显高于同类基线";
            default -> "运行稳定，暂无异常";
        };
    }

    private String alarmLevel(String issue) {
        return switch (issue) {
            case "VOLTAGE_HIGH", "TEMPERATURE_HIGH", "ELECTRICITY_OVERLOAD" -> "严重";
            case "VOLTAGE_LOW", "POWER_FACTOR_LOW" -> "中等";
            default -> "提示";
        };
    }

    private String latestCompleteSampleTime() {
        List<String> sampleTimes = jdbcTemplate.query("""
            SELECT sample_time
            FROM cleaned_sensor_readings
            GROUP BY sample_time
            HAVING COUNT(DISTINCT device_id) >= ?
            ORDER BY sample_time DESC
            LIMIT 1
            """, (rs, rowNum) -> rs.getString("sample_time"), minimumCompleteDeviceCount());
        return sampleTimes.isEmpty() ? null : sampleTimes.get(0);
    }

    private int minimumCompleteDeviceCount() {
        return Math.max(1, (int) Math.ceil(totalDeviceCount() * COMPLETE_SAMPLE_RATIO));
    }

    private int minimumBuildingDeviceCount(String buildingId) {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM devices WHERE building_id = ?",
            Integer.class,
            buildingId
        );
        BuildingProfile profile = findProfile(buildingId);
        int deviceCount = count == null || count == 0
            ? Math.max(1, profile == null ? 1 : profile.deviceTotal())
            : count;
        return Math.max(1, (int) Math.ceil(deviceCount * COMPLETE_SAMPLE_RATIO));
    }

    private int totalDeviceCount() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM devices", Integer.class);
        if (count != null && count > 0) {
            return count;
        }
        return profiles.stream().mapToInt(BuildingProfile::deviceTotal).sum();
    }

    private RawReading mapRawReading(ResultSet rs, int rowNum) throws SQLException {
        return new RawReading(
            rs.getLong("id"),
            rs.getString("sample_time"),
            rs.getString("building_id"),
            rs.getString("device_id"),
            nullableDouble(rs, "electricity_kwh"),
            nullableDouble(rs, "water_ton"),
            nullableDouble(rs, "voltage"),
            nullableDouble(rs, "temperature_c"),
            nullableDouble(rs, "power_factor"),
            rs.getInt("online_status") == 1,
            rs.getString("source_status")
        );
    }

    private DeviceReading mapDeviceReading(ResultSet rs, int rowNum) throws SQLException {
        return new DeviceReading(
            rs.getLong("raw_id"),
            rs.getString("sample_time"),
            rs.getString("building_id"),
            rs.getString("building_name"),
            rs.getString("device_id"),
            rs.getString("device_name"),
            rs.getString("device_type"),
            rs.getDouble("electricity_kwh"),
            rs.getDouble("water_ton"),
            rs.getDouble("voltage"),
            rs.getDouble("temperature_c"),
            rs.getDouble("power_factor"),
            rs.getInt("online_status") == 1,
            rs.getString("cleaning_action"),
            rs.getString("detected_issue")
        );
    }

    private PreviousReading previousReading(String deviceId) {
        List<PreviousReading> previous = jdbcTemplate.query("""
            SELECT electricity_kwh, water_ton, voltage, temperature_c, power_factor
            FROM cleaned_sensor_readings
            WHERE device_id = ?
            ORDER BY raw_id DESC
            LIMIT 1
            """, (rs, rowNum) -> new PreviousReading(
            rs.getDouble("electricity_kwh"),
            rs.getDouble("water_ton"),
            rs.getDouble("voltage"),
            rs.getDouble("temperature_c"),
            rs.getDouble("power_factor")
        ), deviceId);
        return previous.isEmpty() ? new PreviousReading(0, 0, 220, 24.5, 0.9) : previous.get(0);
    }

    private BuildingProfile findProfile(String buildingId) {
        return profiles.stream()
            .filter(profile -> profile.id().equals(buildingId))
            .findFirst()
            .orElse(null);
    }

    private Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }

    private String compactTime(String sampleTime) {
        if (sampleTime == null || sampleTime.length() < 19) {
            return Objects.toString(sampleTime, "");
        }
        return sampleTime.substring(11, 19);
    }

    private <T> List<T> reverse(List<T> source) {
        List<T> copy = new ArrayList<>(source);
        java.util.Collections.reverse(copy);
        return copy;
    }

    private double percent(int value, int total) {
        if (total <= 0) {
            return 0;
        }
        return value * 100.0 / total;
    }

    private double clampDouble(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private double round(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private record RawReading(
        long id,
        String sampleTime,
        String buildingId,
        String deviceId,
        Double electricityKwh,
        Double waterTon,
        Double voltage,
        Double temperatureC,
        Double powerFactor,
        boolean online,
        String sourceStatus
    ) {
    }

    private record CleanedReading(
        long rawId,
        String sampleTime,
        String buildingId,
        String deviceId,
        double electricityKwh,
        double waterTon,
        double voltage,
        double temperatureC,
        double powerFactor,
        boolean online,
        String cleaningAction,
        String detectedIssue
    ) {
        private PreviousReading toPreviousReading() {
            return new PreviousReading(electricityKwh, waterTon, voltage, temperatureC, powerFactor);
        }
    }

    private record PreviousReading(
        double electricityKwh,
        double waterTon,
        double voltage,
        double temperatureC,
        double powerFactor
    ) {
    }

    private record DeviceReading(
        long rawId,
        String sampleTime,
        String buildingId,
        String buildingName,
        String deviceId,
        String deviceName,
        String deviceType,
        double electricityKwh,
        double waterTon,
        double voltage,
        double temperatureC,
        double powerFactor,
        boolean online,
        String cleaningAction,
        String detectedIssue
    ) {
    }

    private record BuildingAggregate(
        BuildingProfile profile,
        double electricityKwh,
        double waterTon,
        int deviceTotal,
        int onlineCount,
        int alertCount,
        double onlineRate,
        double loadRate,
        double temperatureC
    ) {
        private static BuildingAggregate empty(BuildingProfile profile) {
            return new BuildingAggregate(profile, 0, 0, profile.deviceTotal(), 0, 0, 0, 0, 24.5);
        }
    }
}
