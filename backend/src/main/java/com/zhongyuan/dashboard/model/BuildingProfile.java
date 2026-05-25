package com.zhongyuan.dashboard.model;

/**
 * 校园楼栋静态画像。
 *
 * labelX/labelY 和 svgId 用于绑定 SVG 地图，baseElectricity/baseWater 用作负载率和异常判断基线。
 */
public record BuildingProfile(
    String id,
    String name,
    String area,
    String category,
    String svgId,
    double labelX,
    double labelY,
    double baseElectricity,
    double baseWater,
    int deviceTotal
) {
}
