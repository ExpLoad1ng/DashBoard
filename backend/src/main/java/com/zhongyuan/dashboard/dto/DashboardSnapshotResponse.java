package com.zhongyuan.dashboard.dto;

import java.util.List;

/**
 * 前端首页大屏的一次完整快照。
 *
 * 该对象同时用于 REST 首屏加载和 WebSocket 实时推送，前端收到后可以整体替换页面数据。
 */
public record DashboardSnapshotResponse(
    String generatedAt,
    SummaryMetrics summary,
    List<TrendPoint> energyTrend,
    List<BuildingCard> buildingRanking,
    List<AreaOnlineRate> areaDeviceOnlineRates,
    List<AlarmItem> alarms,
    List<MapHeatItem> mapHeat
) {

    /** 顶部五个核心指标卡片。 */
    public record SummaryMetrics(
        double totalElectricityKwh,
        double totalWaterTon,
        int totalAlerts,
        int totalDevices,
        double overallOnlineRate,
        double carbonIntensity
    ) {
    }

    /** 趋势图上的单个采样点。 */
    public record TrendPoint(
        String time,
        double electricityKwh,
        double waterTon
    ) {
    }

    /** 楼栋排行、区域聚合和下钻入口共同使用的楼栋摘要。 */
    public record BuildingCard(
        String id,
        String name,
        String area,
        String category,
        String svgId,
        double electricityKwh,
        double waterTon,
        int alertCount,
        int deviceOnline,
        int deviceTotal,
        double onlineRate,
        double loadRate,
        double temperatureC
    ) {
    }

    /** 按区域聚合后的设备在线率。 */
    public record AreaOnlineRate(
        String area,
        int online,
        int total,
        double onlineRate
    ) {
    }

    /** 右侧滚动告警列表展示项。 */
    public record AlarmItem(
        long id,
        String level,
        String buildingId,
        String buildingName,
        String deviceName,
        String message,
        String happenedAt
    ) {
    }

    /** SVG 校园地图热力着色所需的数据。 */
    public record MapHeatItem(
        String buildingId,
        String buildingName,
        String svgId,
        String area,
        double labelX,
        double labelY,
        double electricityKwh,
        double waterTon,
        int alertCount,
        double onlineRate
    ) {
    }
}
