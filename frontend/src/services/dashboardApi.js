async function request(url) {
  // 统一封装 REST 请求，调用方只关心业务数据，异常统一抛出给页面状态处理。
  const response = await fetch(url)
  if (!response.ok) {
    throw new Error(`Request failed: ${response.status}`)
  }
  return response.json()
}

export function fetchSnapshot() {
  // 首屏完整快照接口：对应后端 DashboardController#getSnapshot。
  // 返回顶部指标、趋势、楼栋排行、区域在线率、告警列表和地图热力数据。
  return request('/api/dashboard/snapshot')
}

export function fetchBuildingDetail(buildingId) {
  // 楼栋下钻接口：地图或排行选中楼栋后，获取该楼栋趋势和设备明细。
  return request(`/api/dashboard/buildings/${buildingId}`)
}
