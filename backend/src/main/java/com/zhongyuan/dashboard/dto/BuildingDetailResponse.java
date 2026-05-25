package com.zhongyuan.dashboard.dto;

import java.util.List;
import java.util.Map;

/**
 * 单个楼栋的下钻详情。
 *
 * 用于楼栋运行画像：包括实时能耗、趋势、状态计数，以及侧边栏展示的设备清单。
 */
public record BuildingDetailResponse(
    String id,
    String name,
    String area,
    String category,
    String svgId,
    double electricityKwh,
    double waterTon,
    double deviceOnlineRate,
    int alertCount,
    double loadRate,
    double temperatureC,
    List<DashboardSnapshotResponse.TrendPoint> trend,
    Map<String, Integer> deviceStatus,
    List<DeviceItem> onlineDevices,
    List<DeviceItem> offlineDevices,
    List<DeviceItem> alertDevices
) {
    /** 侧边栏设备明细项，状态和告警文案均来自后端清洗检测结果。 */
    public record DeviceItem(
        String id,
        String name,
        String type,
        String status,
        String message,
        String lastSeen,
        String metric
    ) {
    }
}
