package com.zhongyuan.dashboard.controller;

import com.zhongyuan.dashboard.dto.BuildingDetailResponse;
import com.zhongyuan.dashboard.dto.DashboardSnapshotResponse;
import com.zhongyuan.dashboard.service.CampusEnergyService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 大屏 REST 接口层。
 *
 * 前端首次加载或手动刷新时通过这些接口获取完整快照、楼栋详情和告警列表；
 * 后续实时刷新则主要依赖 WebSocket 推送。
 *
 * 任务书中要求“前后端分离”和“多维交互下钻”，这里就是前端访问后端业务数据的统一入口。
 * Controller 不直接写 SQL，只负责把 HTTP 请求转发给 CampusEnergyService，
 * 这样接口层、业务层和数据层职责更清楚。
 */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final CampusEnergyService campusEnergyService;

    public DashboardController(CampusEnergyService campusEnergyService) {
        this.campusEnergyService = campusEnergyService;
    }

    @GetMapping("/snapshot")
    // 获取大屏首页完整数据包：顶部指标、趋势、排行、告警和地图热力。
    // 前端首次进入页面时先请求该接口，避免等待 WebSocket 第一帧造成空屏。
    public DashboardSnapshotResponse getSnapshot() {
        return campusEnergyService.getSnapshot();
    }

    @GetMapping("/buildings")
    public List<DashboardSnapshotResponse.BuildingCard> getBuildings() {
        return campusEnergyService.getBuildings();
    }

    @GetMapping("/buildings/{buildingId}")
    // 楼栋下钻接口：地图或排行榜选中楼栋后，前端调用它获取趋势和设备明细。
    // 返回值 BuildingDetailResponse 包含楼栋实时指标、楼栋趋势、设备状态统计和设备清单。
    public BuildingDetailResponse getBuildingDetail(@PathVariable String buildingId) {
        return campusEnergyService.getBuildingDetail(buildingId);
    }

    @GetMapping("/alarms")
    public List<DashboardSnapshotResponse.AlarmItem> getAlarms() {
        return campusEnergyService.getAlarms();
    }
}
