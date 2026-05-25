import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Client } from '@stomp/stompjs'
import SockJS from 'sockjs-client/dist/sockjs'
import { fetchBuildingDetail, fetchSnapshot } from '../services/dashboardApi'

// 任务书中“REST 首屏加载 + WebSocket 实时驱动 + 楼栋下钻状态联动”集中封装在这个组合式函数里。
// 页面组件只需要使用 snapshot、selectedBuilding 和 selectBuilding，不需要关心请求、订阅和重连细节。
export function useDashboardData() {
  // 大屏主状态集中放在 composable 中，页面组件只负责渲染和交互。
  const snapshot = ref(null)
  const selectedBuildingId = ref('D01')
  const selectedBuilding = ref(null)
  const loading = ref(true)
  const error = ref('')
  const connectionState = ref('connecting')

  let stompClient = null

  const hydrateSnapshot = async (nextSnapshot) => {
    // 每次快照更新后，同步刷新当前选中楼栋详情，保证下钻卡片跟随实时数据变化。
    // 后端推送的是完整 DashboardSnapshotResponse，前端采用“整体替换快照”的方式刷新页面，
    // 可以避免多个图表分别请求接口导致展示时间点不一致。
    snapshot.value = nextSnapshot
    const nextId = selectedBuildingId.value || nextSnapshot?.buildingRanking?.[0]?.id
    if (nextId) {
      await loadBuildingDetail(nextId)
    }
  }

  const loadSnapshot = async () => {
    // 首次进入页面先走 REST 获取完整快照，避免等待 WebSocket 第一帧造成空屏。
    // 这对应任务书里的“前后端分离接口设计”：首屏由 /api/dashboard/snapshot 提供完整数据包。
    loading.value = true
    error.value = ''

    try {
      const response = await fetchSnapshot()
      await hydrateSnapshot(response)
    } catch (requestError) {
      error.value = '后端服务暂未启动，请先运行 Spring Boot 服务。'
      connectionState.value = 'offline'
    } finally {
      loading.value = false
    }
  }

  const loadBuildingDetail = async (buildingId) => {
    // 楼栋下钻统一调用 /api/dashboard/buildings/{buildingId}。
    // 地图点击和排行点击最终都会走到这里，从而保证交互入口不同但状态来源一致。
    try {
      selectedBuilding.value = await fetchBuildingDetail(buildingId)
    } catch (requestError) {
      error.value = '楼栋详情加载失败，请检查后端接口。'
    }
  }

  const selectBuilding = async (buildingId) => {
    // selectedBuildingId 是地图、排行、楼栋画像和设备侧边栏之间的联动状态。
    // 只要它变化，当前楼栋详情就会重新加载。
    selectedBuildingId.value = buildingId
    await loadBuildingDetail(buildingId)
  }

  const connectWebSocket = () => {
    // STOMP over SockJS 负责后端主动推送，断线后由客户端自动按 reconnectDelay 重连。
    // 后端每轮定时任务会推送 /topic/campus-energy，前端收到后解析 JSON 并调用 hydrateSnapshot。
    connectionState.value = 'connecting'

    stompClient = new Client({
      reconnectDelay: 4000,
      webSocketFactory: () => new SockJS('/ws-monitor'),
      onConnect: () => {
        connectionState.value = 'live'
        stompClient.subscribe('/topic/campus-energy', async ({ body }) => {
          // 后端推送的是完整 DashboardSnapshotResponse，前端直接替换快照即可。
          const nextSnapshot = JSON.parse(body)
          await hydrateSnapshot(nextSnapshot)
        })
      },
      onStompError: () => {
        connectionState.value = 'warning'
      },
      onWebSocketClose: () => {
        connectionState.value = 'offline'
      }
    })

    stompClient.activate()
  }

  onMounted(async () => {
    await loadSnapshot()
    connectWebSocket()
  })

  onBeforeUnmount(() => {
    stompClient?.deactivate()
  })

  watch(selectedBuildingId, async (nextId) => {
    // 地图、排行和其他入口都会修改 selectedBuildingId，watch 兜底保证详情始终加载。
    if (nextId) {
      await loadBuildingDetail(nextId)
    }
  })

  const selectedBuildingCard = computed(() => {
    return snapshot.value?.buildingRanking?.find((item) => item.id === selectedBuildingId.value) || null
  })

  return {
    snapshot,
    selectedBuilding,
    selectedBuildingCard,
    selectedBuildingId,
    loading,
    error,
    connectionState,
    selectBuilding
  }
}
