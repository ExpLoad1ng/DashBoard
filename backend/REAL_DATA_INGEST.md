# 真实数据接入说明

本项目前端数据接口保持不变：首屏仍然调用 `/api/dashboard/snapshot`，实时刷新仍然订阅 `/topic/campus-energy`。

真实数据只需要写入后端新增的原始采样入口，后端会继续沿用现有的清洗、聚合、告警和 WebSocket 推送流程。

## 批量写入采样

```http
POST /api/ingest/readings
Content-Type: application/json
X-Api-Key: <INGEST_API_KEY 可选>
```

如果环境变量 `INGEST_API_KEY` 为空，则本地开发环境不校验该请求头；生产环境建议设置该变量。

```json
{
  "sourceSystem": "energy-iot-platform",
  "readings": [
    {
      "externalEventId": "evt-20260521132000-001",
      "sampleTime": "2026-05-21T13:20:00+08:00",
      "buildingId": "D01",
      "deviceId": "D01-DEV-001",
      "electricityKwh": 0.42,
      "waterTon": 0.03,
      "voltage": 221.5,
      "temperatureC": 26.2,
      "powerFactor": 0.91,
      "online": true
    }
  ]
}
```

返回值：

```json
{
  "received": 1,
  "inserted": 1,
  "skipped": 0,
  "failed": 0,
  "errors": []
}
```

## 外部设备号映射

如果真实平台的设备编号和本系统内部 `devices.id` 不一致，先写入映射：

```http
POST /api/ingest/device-mappings
Content-Type: application/json
X-Api-Key: <INGEST_API_KEY 可选>
```

```json
{
  "sourceSystem": "energy-iot-platform",
  "mappings": [
    {
      "externalDeviceId": "meter-0001",
      "deviceId": "D01-DEV-001",
      "enabled": true
    }
  ]
}
```

之后采样数据可以只带 `externalDeviceId`：

```json
{
  "sourceSystem": "energy-iot-platform",
  "readings": [
    {
      "externalEventId": "evt-20260521132000-002",
      "sampleTime": "2026-05-21T13:20:00+08:00",
      "externalDeviceId": "meter-0001",
      "electricityKwh": 0.43,
      "waterTon": 0.03,
      "voltage": 220.8,
      "temperatureC": 25.9,
      "powerFactor": 0.92,
      "online": true
    }
  ]
}
```

## 数据落库链路

```text
真实平台 -> /api/ingest/readings -> raw_sensor_readings
raw_sensor_readings -> 定时清洗 -> cleaned_sensor_readings
cleaned_sensor_readings -> 聚合快照 -> REST + WebSocket -> Vue 大屏
```

`externalEventId` 与 `sourceSystem` 组合用于去重；解析失败的数据会写入 `ingest_errors`，便于排查真实平台字段不匹配或设备映射缺失的问题。

## 新数据清洗策略

真实数据进入系统后分两层处理：

1. 接入侧归一化：`RawReadingIngestService` 负责设备号映射、时间统一到 `Asia/Shanghai`、接口去重、累计表底值转本周期用量。
2. 后端统一清洗：`CampusEnergyService` 继续负责缺失值、负数、尖峰、离线、电压异常、温升异常、功率因数异常和负载异常处理。

真实平台如果已经提供周期用量，继续传：

```json
{
  "electricityKwh": 0.42,
  "waterTon": 0.03
}
```

如果真实平台提供的是电表/水表累计表底值，可以传：

```json
{
  "cumulativeElectricityKwh": 10240.56,
  "cumulativeWaterTon": 831.2
}
```

系统会在 `source_device_meter_states` 中保存每个 `sourceSystem + deviceId` 的上一笔表底，并自动换算：

```text
本周期用量 = 当前累计表底 - 上一笔累计表底
```

特殊情况处理：

- 首次收到累计表底：只记录表底状态，本周期用量留空，由后续 cleaned 清洗层按历史值或楼栋基线补齐。
- 表底回零或更换设备：记录 `*_COUNTER_RESET`，本周期用量留空，避免把负增量写入展示层。
- 乱序旧数据：记录 `*_COUNTER_STALE`，不覆盖较新的表底状态。
- 未来时间数据：记录 `FUTURE_SAMPLE`，原始数据仍保留，便于排查上游时钟问题。

## 一键启动

项目根目录提供：

```powershell
powershell -ExecutionPolicy Bypass -File .\start-dashboard.ps1
```

默认会检查/启动 MySQL、编译后端、启动 Spring Boot、启动 Vite 前端，并启动模拟数据源。服务地址：

```text
后端: http://127.0.0.1:8080
前端: http://127.0.0.1:5173
```

常用参数：

```powershell
# 只接真实数据，不启动模拟数据源
powershell -ExecutionPolicy Bypass -File .\start-dashboard.ps1 -NoSimulator

# 已经有 MySQL，不尝试 docker compose
powershell -ExecutionPolicy Bypass -File .\start-dashboard.ps1 -NoDocker

# 修改端口
powershell -ExecutionPolicy Bypass -File .\start-dashboard.ps1 -BackendPort 8081 -FrontendPort 5174
```

停止由一键脚本启动的后台服务：

```powershell
powershell -ExecutionPolicy Bypass -File .\stop-dashboard.ps1
```
