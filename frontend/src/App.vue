<script setup>
import { computed, ref } from 'vue'
import AlarmTable from './components/AlarmTable.vue'
import CampusMap from './components/CampusMap.vue'
import ChartPanel from './components/ChartPanel.vue'
import DeviceStatusDrawer from './components/DeviceStatusDrawer.vue'
import EChartView from './components/EChartView.vue'
import ScreenFrame from './components/ScreenFrame.vue'
import StatCard from './components/StatCard.vue'
import { useDashboardData } from './composables/useDashboardData'

// App.vue 是前端大屏的总装配层，对应任务书中的“前端可视化大屏构建”和“多维交互下钻”。
// 它不直接请求后端，而是通过 useDashboardData 获取快照、楼栋详情和 WebSocket 状态；
// 然后把数据拆成 ECharts option、SVG 地图属性、告警列表和设备侧边栏数据。
const {
  snapshot,
  selectedBuilding,
  selectedBuildingId,
  loading,
  error,
  connectionState,
  selectBuilding
} = useDashboardData()

const formatPercent = (value) => `${Number(value || 0).toFixed(1)}%`
const formatValue = (value) => Number(value || 0).toFixed(1)
const clampScore = (value, min = 0, max = 100) => Math.max(min, Math.min(max, Math.round(value)))
const getAxisInterval = (items, targetTicks = 6) => Math.max(0, Math.ceil((items?.length || 0) / targetTicks) - 1)
const formatPercentPoint = (value) => {
  const normalized = Number(value || 0)
  const sign = normalized > 0 ? '+' : ''
  return `${sign}${normalized.toFixed(1)}pp`
}

// 大屏空间有限，坐标轴读数需要紧凑展示，避免长数字挤压图表。
const formatCompactNumber = (value) => {
  const abs = Math.abs(Number(value || 0))
  if (abs >= 1000000) return `${(value / 1000000).toFixed(1)}M`
  if (abs >= 1000) return `${(value / 1000).toFixed(1)}k`
  return `${Number(value || 0).toFixed(0)}`
}

// 不同建筑类型的合理能耗基线不同，雷达图评分按类型分别归一化。
const getBenchmarksByCategory = (category) => {
  if (!category) {
    return { electricity: 130, water: 22 }
  }
  if (category.includes('学生宿舍')) {
    return { electricity: 155, water: 30 }
  }
  if (category.includes('教学')) {
    return { electricity: 135, water: 18 }
  }
  if (category.includes('实验')) {
    return { electricity: 150, water: 20 }
  }
  if (category.includes('后勤')) {
    return { electricity: 125, water: 26 }
  }
  return { electricity: 130, water: 22 }
}

// 左侧楼栋能耗排行：点击柱状条会联动地图选中楼栋并刷新下钻画像。
const rankingOption = computed(() => {
  // 后端已经按楼栋聚合出 electricityKwh、waterTon、alertCount 等指标，
  // 前端只负责取前 8 个楼栋并转换为 ECharts 横向柱状图配置。
  const ranking = snapshot.value?.buildingRanking?.slice(0, 8).reverse() || []

  return {
    animationDuration: 500,
    grid: { top: 10, right: 28, bottom: 6, left: 90 },
    xAxis: {
      type: 'value',
      axisLabel: { color: '#8db7d5', fontSize: 11 },
      splitLine: { lineStyle: { color: 'rgba(120, 180, 215, 0.1)' } }
    },
    yAxis: {
      type: 'category',
      axisLabel: { color: '#d9efff', fontSize: 12 },
      axisTick: { show: false },
      axisLine: { show: false },
      data: ranking.map((item) => item.name)
    },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: ([params]) => `${params.name}<br/>实时电耗：${params.value} kWh`
    },
    series: [
      {
        type: 'bar',
        barWidth: 16,
        showBackground: true,
        backgroundStyle: { color: 'rgba(72, 120, 160, 0.14)', borderRadius: 10 },
        data: ranking.map((item) => ({
          value: item.electricityKwh,
          name: item.name,
          buildingId: item.id,
          itemStyle: {
            color:
              item.id === selectedBuildingId.value
                ? {
                    type: 'linear',
                    x: 0,
                    y: 0,
                    x2: 1,
                    y2: 0,
                    colorStops: [
                      { offset: 0, color: '#ff8d5b' },
                      { offset: 1, color: '#ffc05b' }
                    ]
                  }
                : {
                    type: 'linear',
                    x: 0,
                    y: 0,
                    x2: 1,
                    y2: 0,
                    colorStops: [
                      { offset: 0, color: '#2a89d8' },
                      { offset: 1, color: '#47d0ff' }
                    ]
                  },
            borderRadius: [10, 10, 10, 10]
          }
        })),
        label: {
          show: true,
          position: 'right',
          color: '#f5fbff',
          fontSize: 11,
          formatter: '{c} kWh'
        }
      }
    ]
  }
})

// 全校能耗趋势使用双 Y 轴，避免用水量数值远小于用电量时贴底看不出变化。
const trendOption = computed(() => {
  // energyTrend 来自后端 buildCampusTrend，前端按时间作为 x 轴，
  // 用电量和用水量分别映射到两条 y 轴，提升不同量纲数据的可读性。
  const trend = snapshot.value?.energyTrend || []
  const xAxisInterval = getAxisInterval(trend, 5)

  return {
    animationDuration: 500,
    tooltip: { trigger: 'axis' },
    legend: {
      top: 0,
      right: 8,
      itemWidth: 10,
      itemHeight: 10,
      textStyle: { color: '#d3ebff', fontSize: 12 }
    },
    grid: { top: 56, right: 56, bottom: 20, left: 54 },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: trend.map((item) => item.time),
      axisLabel: {
        color: '#8db7d5',
        fontSize: 10,
        hideOverlap: true,
        interval: xAxisInterval,
        margin: 10
      },
      axisLine: { lineStyle: { color: 'rgba(120, 180, 215, 0.18)' } }
    },
    yAxis: [
      {
        type: 'value',
        name: '\u7535\u8017 kWh',
        nameGap: 12,
        nameTextStyle: {
          color: '#45c9ff',
          fontSize: 11,
          fontWeight: 700,
          align: 'left'
        },
        axisLabel: {
          color: '#45c9ff',
          fontSize: 10,
          formatter: (value) => formatCompactNumber(value)
        },
        axisLine: { show: true, lineStyle: { color: 'rgba(69, 201, 255, 0.72)' } },
        axisTick: { show: true, lineStyle: { color: 'rgba(69, 201, 255, 0.5)' } },
        splitLine: { lineStyle: { color: 'rgba(120, 180, 215, 0.1)' } }
      },
      {
        type: 'value',
        name: '\u6c34\u8017 \u5428',
        nameGap: 12,
        nameTextStyle: {
          color: '#49e1a7',
          fontSize: 11,
          fontWeight: 700,
          align: 'right'
        },
        axisLabel: {
          color: '#49e1a7',
          fontSize: 10,
          formatter: (value) => formatCompactNumber(value)
        },
        axisLine: { show: true, lineStyle: { color: 'rgba(73, 225, 167, 0.72)' } },
        axisTick: { show: true, lineStyle: { color: 'rgba(73, 225, 167, 0.5)' } },
        splitLine: { show: false }
      }
    ],
    series: [
      {
        name: '用电量',
        type: 'line',
        yAxisIndex: 0,
        smooth: true,
        symbol: 'none',
        data: trend.map((item) => item.electricityKwh),
        lineStyle: { width: 3, color: '#45c9ff' },
        areaStyle: {
          color: {
            type: 'linear',
            x: 0,
            y: 0,
            x2: 0,
            y2: 1,
            colorStops: [
              { offset: 0, color: 'rgba(69, 201, 255, 0.34)' },
              { offset: 1, color: 'rgba(69, 201, 255, 0.02)' }
            ]
          }
        }
      },
      {
        name: '用水量',
        type: 'line',
        yAxisIndex: 1,
        smooth: true,
        symbol: 'none',
        data: trend.map((item) => item.waterTon),
        lineStyle: { width: 3, color: '#49e1a7' }
      }
    ]
  }
})

// 区域设备健康概览：在线率只保留为背景进度，重点突出离线/告警数量和巡检优先级。
const areaHealthRows = computed(() => {
  const areaRates = snapshot.value?.areaDeviceOnlineRates || []
  const buildings = snapshot.value?.buildingRanking || []
  const campusOnlineRate = Number(snapshot.value?.summary?.overallOnlineRate || 0)

  const areaAlertMap = buildings.reduce((result, building) => {
    const area = building.area || '未分区'
    const current = result.get(area) || { alerts: 0, buildings: 0 }
    current.alerts += Number(building.alertCount || 0)
    current.buildings += 1
    result.set(area, current)
    return result
  }, new Map())

  return areaRates
    .map((item) => {
      const online = Number(item.online || 0)
      const total = Number(item.total || 0)
      const offline = Math.max(0, total - online)
      const onlineRate = Number(item.onlineRate || 0)
      const areaStats = areaAlertMap.get(item.area) || { alerts: 0, buildings: 0 }
      const belowAverage = Math.max(0, campusOnlineRate - onlineRate)
      const riskScore = offline * 2.4 + areaStats.alerts * 3.2 + belowAverage
      const status = onlineRate < 96 || offline >= 2
        ? '优先巡检'
        : areaStats.alerts > 0 || onlineRate < 98
          ? '持续关注'
          : '运行稳定'

      return {
        area: item.area,
        online,
        total,
        offline,
        onlineRate,
        alertCount: areaStats.alerts,
        buildingCount: areaStats.buildings,
        deltaFromCampus: onlineRate - campusOnlineRate,
        riskScore,
        status
      }
    })
    .sort((a, b) => b.riskScore - a.riskScore)
})

const visibleAreaHealthRows = computed(() => areaHealthRows.value.slice(0, 4))

const areaStatusClass = (status) => {
  if (status === '优先巡检') return 'is-danger'
  if (status === '持续关注') return 'is-warning'
  return 'is-stable'
}

// 重点楼栋雷达图把电耗、水耗、在线率、负载、温度和告警压缩成 0-100 的运行评分。
const selectedMetricsOption = computed(() => {
  const detail = selectedBuilding.value
  const benchmarks = getBenchmarksByCategory(detail?.category)
  const rawElectricity = detail?.electricityKwh || 0
  const rawWater = detail?.waterTon || 0
  const rawTemperature = detail?.temperatureC || 0
  const rawLoad = detail?.loadRate || 0
  const rawOnline = detail?.deviceOnlineRate || 0
  const rawAlerts = detail?.alertCount || 0

  const electricityScore = clampScore(100 - ((rawElectricity / benchmarks.electricity) - 1) * 55, 28, 100)
  const waterScore = clampScore(100 - ((rawWater / benchmarks.water) - 1) * 60, 25, 100)
  const onlineScore = clampScore(rawOnline, 35, 100)
  const loadScore = clampScore(100 - Math.abs(rawLoad - 72) * 1.6, 20, 100)
  const temperatureScore = clampScore(100 - Math.abs(rawTemperature - 24) * 8, 18, 100)
  const alertScore = clampScore(100 - rawAlerts * 22, 12, 100)

  return {
    animationDuration: 500,
    tooltip: {
      trigger: 'item',
      formatter: () => [
        `${detail?.name || '楼栋'}运行评分`,
        `节电表现：${electricityScore}`,
        `节水表现：${waterScore}`,
        `在线保障：${onlineScore}`,
        `负载健康：${loadScore}`,
        `温控健康：${temperatureScore}`,
        `告警健康：${alertScore}`
      ].join('<br/>')
    },
    radar: {
      center: ['50%', '55%'],
      radius: '62%',
      nameGap: 10,
      splitNumber: 5,
      splitArea: {
        areaStyle: {
          color: ['rgba(12, 31, 49, 0.34)', 'rgba(8, 23, 39, 0.14)']
        }
      },
      axisName: {
        color: '#dceeff',
        fontSize: 10,
        formatter(name) {
          return `{label|${name}}`
        },
        rich: {
          label: {
            fontSize: 9,
            color: '#dceeff',
            backgroundColor: 'rgba(8, 24, 39, 0.72)',
            borderRadius: 8,
            padding: [2, 6],
            lineHeight: 12
          }
        }
      },
      splitLine: { lineStyle: { color: 'rgba(120, 180, 215, 0.16)' } },
      axisLine: { lineStyle: { color: 'rgba(120, 180, 215, 0.2)' } },
      indicator: [
        { name: '节电\n表现', max: 100 },
        { name: '节水\n表现', max: 100 },
        { name: '在线\n保障', max: 100 },
        { name: '负载\n健康', max: 100 },
        { name: '温控\n健康', max: 100 },
        { name: '告警\n健康', max: 100 }
      ]
    },
    series: [
      {
        type: 'radar',
        symbol: 'circle',
        symbolSize: 7,
        data: [
          {
            name: detail?.name || '楼栋画像',
            value: [
              electricityScore,
              waterScore,
              onlineScore,
              loadScore,
              temperatureScore,
              alertScore
            ],
            areaStyle: {
              color: {
                type: 'radial',
                x: 0.5,
                y: 0.5,
                r: 0.8,
                colorStops: [
                  { offset: 0, color: 'rgba(255, 191, 94, 0.36)' },
                  { offset: 1, color: 'rgba(255, 191, 94, 0.08)' }
                ]
              }
            },
            lineStyle: { color: '#ffb14b', width: 2.5 },
            itemStyle: { color: '#ffb14b', borderColor: '#fff3d6', borderWidth: 1.2 }
          }
        ]
      }
    ]
  }
})

// 楼栋下钻趋势同样采用双轴：柱表示电耗，折线表示水耗。
const selectedTrendOption = computed(() => {
  // selectedBuilding 来自楼栋下钻接口，不是从首页排行里临时拼出来的。
  // 这样楼栋画像可以展示更细的趋势和设备明细。
  const trend = selectedBuilding.value?.trend || []
  const xAxisInterval = getAxisInterval(trend, 5)

  return {
    animationDuration: 500,
    tooltip: { trigger: 'axis' },
    legend: {
      top: 0,
      right: 8,
      itemWidth: 10,
      itemHeight: 10,
      textStyle: { color: '#d3ebff', fontSize: 11 }
    },
    grid: { top: 36, right: 46, bottom: 18, left: 44 },
    xAxis: {
      type: 'category',
      data: trend.map((item) => item.time),
      axisLabel: {
        color: '#8db7d5',
        fontSize: 10,
        hideOverlap: true,
        interval: xAxisInterval,
        margin: 10
      },
      axisLine: { lineStyle: { color: 'rgba(120, 180, 215, 0.18)' } }
    },
    yAxis: [
      {
        type: 'value',
        axisLabel: {
          color: '#8db7d5',
          fontSize: 10,
          formatter: (value) => formatCompactNumber(value)
        },
        splitLine: { lineStyle: { color: 'rgba(120, 180, 215, 0.1)' } }
      },
      {
        type: 'value',
        axisLabel: {
          color: '#8db7d5',
          fontSize: 10,
          formatter: (value) => formatCompactNumber(value)
        },
        splitLine: { show: false }
      }
    ],
    series: [
      {
        name: '电耗',
        type: 'bar',
        yAxisIndex: 0,
        barWidth: 10,
        data: trend.map((item) => item.electricityKwh),
        itemStyle: {
          color: {
            type: 'linear',
            x: 0,
            y: 0,
            x2: 0,
            y2: 1,
            colorStops: [
              { offset: 0, color: '#4ad6a1' },
              { offset: 1, color: '#1f9d79' }
            ]
          },
          borderRadius: [5, 5, 0, 0]
        }
      },
      {
        name: '水耗',
        type: 'line',
        yAxisIndex: 1,
        smooth: true,
        symbol: 'none',
        data: trend.map((item) => item.waterTon),
        lineStyle: { color: '#49c8ff', width: 2.5 }
      }
    ]
  }
})

// 后端返回的 deviceStatus 是“离线/在线/告警”计数，这里转成模板可遍历结构。
const deviceStatusText = computed(() => {
  if (!selectedBuilding.value?.deviceStatus) {
    return []
  }
  return Object.entries(selectedBuilding.value.deviceStatus)
})

// 设备正常率和异常数量都从当前楼栋真实设备清单计算，不在前端随机造数。
const selectedDeviceHealth = computed(() => {
  const detail = selectedBuilding.value || {}
  const onlineCount = detail.deviceStatus?.在线 ?? detail.onlineDevices?.length ?? 0
  const offlineCount = detail.deviceStatus?.离线 ?? detail.offlineDevices?.length ?? 0
  const alertCount = detail.deviceStatus?.告警 ?? detail.alertDevices?.length ?? 0
  const totalCount = onlineCount + offlineCount
  const abnormalCount = offlineCount + alertCount
  const normalCount = Math.max(0, onlineCount - alertCount)

  return {
    totalCount,
    normalCount,
    offlineCount,
    alertCount,
    abnormalCount,
    normalRate: totalCount ? (normalCount / totalCount) * 100 : 0
  }
})

const drawerStatus = ref('')

// 侧边栏复用同一个组件，根据状态切换在线、离线、告警或合并异常设备列表。
const drawerTitleMap = {
  在线: '在线设备清单',
  离线: '离线设备清单',
  告警: '告警设备清单',
  异常: '异常设备清单'
}

const drawerItems = computed(() => {
  // 设备侧边栏的数据完全来自后端 BuildingDetailResponse：
  // onlineDevices、offlineDevices、alertDevices 分别对应在线、离线和告警清单。
  // 前端只根据 drawerStatus 选择展示哪一组，避免在浏览器端重复判断设备故障。
  if (!selectedBuilding.value || !drawerStatus.value) {
    return []
  }

  if (drawerStatus.value === '在线') return selectedBuilding.value.onlineDevices || []
  if (drawerStatus.value === '离线') return selectedBuilding.value.offlineDevices || []
  if (drawerStatus.value === '告警') return selectedBuilding.value.alertDevices || []
  if (drawerStatus.value === '异常') {
    return [
      ...(selectedBuilding.value.offlineDevices || []),
      ...(selectedBuilding.value.alertDevices || [])
    ]
  }
  return []
})

const openDeviceDrawer = (status) => {
  // 用户点击楼栋画像里的“在线/离线/告警/异常”状态块时，只切换 drawerStatus。
  // DeviceStatusDrawer 会根据 drawerItems 自动展示对应设备明细。
  drawerStatus.value = status
}

const closeDeviceDrawer = () => {
  drawerStatus.value = ''
}

const liveStateLabel = computed(() => {
  if (connectionState.value === 'live') return 'WebSocket 实时推送'
  if (connectionState.value === 'warning') return 'WebSocket 重连中'
  if (connectionState.value === 'offline') return '连接离线'
  return '连接建立中'
})

</script>

<template>
  <ScreenFrame>
    <div class="app-shell">
      <header class="topbar">
        <div>
          <p class="topbar__eyebrow">ZHONGYUAN INSTITUTE OF TECHNOLOGY</p>
          <h1>校园能耗与设备监控可视化大屏</h1>
          <p class="topbar__subtitle">实时采集、后端聚合、毫秒级推送与楼栋级联动分析一体化展示</p>
        </div>
        <div class="topbar__meta">
          <span class="topbar__signal" :data-state="connectionState">{{ liveStateLabel }}</span>
          <span class="topbar__pill">设备总数 {{ snapshot?.summary?.totalDevices || 0 }}</span>
          <span class="topbar__time">{{ snapshot?.generatedAt || '--' }}</span>
        </div>
      </header>

      <section class="stats-grid">
        <StatCard
          title="校园总用电量"
          :value="snapshot?.summary?.totalElectricityKwh || 0"
          unit="kWh"
          subtitle="经后端清洗与聚合后实时推送"
          accent="cyan"
        />
        <StatCard
          title="校园总用水量"
          :value="snapshot?.summary?.totalWaterTon || 0"
          unit="吨"
          subtitle="多源传感数据统一预处理"
          accent="emerald"
        />
        <StatCard
          title="当前告警数"
          :value="snapshot?.summary?.totalAlerts || 0"
          unit="条"
          subtitle="离线、波动、温升异常统一监测"
          accent="rose"
        />
        <StatCard
          title="设备在线率"
          :value="formatPercent(snapshot?.summary?.overallOnlineRate)"
          subtitle="覆盖采集终端、配电柜、水泵与空调主机"
          accent="gold"
        />
        <StatCard
          title="单位碳排强度"
          :value="snapshot?.summary?.carbonIntensity || 0"
          unit="kgCO2e"
          subtitle="辅助管理决策与节能分析"
          accent="cyan"
        />
      </section>

      <section v-if="error" class="status-banner is-error">{{ error }}</section>
      <section v-else-if="loading" class="status-banner">正在初始化大屏数据流...</section>

      <main class="dashboard-grid">
        <div class="dashboard-col dashboard-col--left">
          <!-- 左侧保留全校维度：整体趋势 + 楼栋排行，用来快速发现耗能高点。 -->
          <ChartPanel title="校园能耗趋势" subtitle="5 分钟粒度采样，展示电耗与水耗的整体变化">
            <EChartView :option="trendOption" />
          </ChartPanel>
          <ChartPanel title="楼栋能耗排行" subtitle="点击柱状条可联动地图与右侧详情">
            <EChartView :option="rankingOption" @chart-click="selectBuilding($event.data.buildingId)" />
          </ChartPanel>
        </div>

        <div class="dashboard-center">
          <!-- 中间区域承担主交互：SVG 热力地图选择楼栋，下方画像展示楼栋级详情。 -->
          <ChartPanel title="校园楼栋分布热力" subtitle="基于原始校园 SVG 底图进行热力着色与点击联动">
            <CampusMap
              :map-items="snapshot?.mapHeat || []"
              :selected-id="selectedBuildingId"
              @select="selectBuilding"
            />
          </ChartPanel>

          <ChartPanel
            :title="`${selectedBuilding?.name || '楼栋'}运行画像`"
            subtitle="支持地图下钻查看实时趋势、设备状态与关键运行指标"
          >
            <div class="detail-panel">
              <div class="detail-panel__chart">
                <EChartView :option="selectedTrendOption" />
              </div>
              <div class="detail-panel__info">
                <div class="detail-panel__badges">
                  <span>所属区域：{{ selectedBuilding?.area || '--' }}</span>
                  <span>建筑类型：{{ selectedBuilding?.category || '--' }}</span>
                  <span>负载率：{{ selectedBuilding?.loadRate || 0 }}%</span>
                </div>

                <div class="detail-panel__stats">
                  <div class="detail-panel__stat-card">
                    <strong>{{ formatValue(selectedBuilding?.electricityKwh) }}</strong>
                    <span>实时电耗 kWh</span>
                  </div>
                  <div class="detail-panel__stat-card">
                    <strong>{{ formatValue(selectedBuilding?.waterTon) }}</strong>
                    <span>实时水耗 吨</span>
                  </div>
                  <div class="detail-panel__stat-card">
                    <strong>{{ formatPercent(selectedBuilding?.deviceOnlineRate) }}</strong>
                    <span>设备在线率</span>
                  </div>
                  <div class="detail-panel__stat-card detail-panel__stat-card--normal">
                    <strong>{{ formatPercent(selectedDeviceHealth.normalRate) }}</strong>
                    <span>设备正常率</span>
                  </div>
                  <button
                    type="button"
                    class="detail-panel__stat-card detail-panel__stat-card--abnormal"
                    @click="openDeviceDrawer('异常')"
                  >
                    <strong>{{ selectedDeviceHealth.abnormalCount }}</strong>
                    <span>异常设备数</span>
                  </button>
                </div>

                <div class="detail-panel__status">
                  <button
                    v-for="item in deviceStatusText"
                    :key="item[0]"
                    type="button"
                    class="detail-panel__status-btn"
                    @click="openDeviceDrawer(item[0])"
                  >
                    <strong>{{ item[1] }}</strong>
                    {{ item[0] }}
                  </button>
                </div>
              </div>
            </div>
          </ChartPanel>
        </div>

        <div class="dashboard-col dashboard-col--right">
          <!-- 右侧偏运维视角：区域对比、雷达评分和实时告警列表。 -->
          <ChartPanel class="chart-panel--area-health" title="区域设备健康概览" subtitle="按离线与告警风险排序，优先显示需要巡检的片区">
            <template #extra>
              <span class="area-health__summary">
                全校 {{ formatPercent(snapshot?.summary?.overallOnlineRate) }}
              </span>
            </template>
            <div class="area-health">
              <div class="area-health__thead" aria-hidden="true">
                <span>片区</span>
                <span>在线</span>
                <span>离线</span>
                <span>告警</span>
                <span>偏差</span>
                <span>状态</span>
              </div>
              <div class="area-health__list">
                <div
                  v-for="item in visibleAreaHealthRows"
                  :key="item.area"
                  class="area-health__row"
                  :class="areaStatusClass(item.status)"
                >
                  <i class="area-health__bar" :style="{ width: `${item.onlineRate}%` }" aria-hidden="true"></i>
                  <strong>{{ item.area }}</strong>
                  <span>{{ item.online }}/{{ item.total }}</span>
                  <span>{{ item.offline }}</span>
                  <span>{{ item.alertCount }}</span>
                  <span :class="{ 'is-negative': item.deltaFromCampus < 0 }">
                    {{ formatPercentPoint(item.deltaFromCampus) }}
                  </span>
                  <em>{{ item.status }}</em>
                </div>
              </div>
            </div>
          </ChartPanel>
          <ChartPanel
            class="chart-panel--radar"
            title="重点楼栋雷达分析"
            subtitle="围绕电耗、水耗、负载、温度与告警构建运行画像"
          >
            <EChartView :option="selectedMetricsOption" />
          </ChartPanel>
          <ChartPanel title="异常设备告警信息" subtitle="按等级滚动展示异常，辅助运维快速定位">
            <AlarmTable :alarms="snapshot?.alarms || []" />
          </ChartPanel>
        </div>
      </main>

      <DeviceStatusDrawer
        :open="Boolean(drawerStatus)"
        :title="drawerTitleMap[drawerStatus] || ''"
        :building-name="selectedBuilding?.name || ''"
        :items="drawerItems"
        @close="closeDeviceDrawer"
      />
    </div>
  </ScreenFrame>
</template>

<style scoped>
.app-shell {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 24px 28px 24px;
  color: #eff9ff;
  background:
    radial-gradient(circle at top, rgba(56, 135, 201, 0.08), transparent 42%),
    linear-gradient(180deg, rgba(4, 14, 24, 0.08), transparent 36%);
}

.topbar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  margin-bottom: 18px;
}

.topbar__eyebrow {
  margin: 0 0 8px;
  letter-spacing: 0.32em;
  font-size: 12px;
  color: rgba(172, 211, 238, 0.78);
}

.topbar h1 {
  margin: 0;
  font-size: 38px;
  font-weight: 800;
  letter-spacing: 0.05em;
  text-shadow: 0 0 18px rgba(57, 194, 255, 0.12);
}

.topbar__subtitle {
  margin: 10px 0 0;
  font-size: 14px;
  color: rgba(176, 211, 234, 0.76);
}

.topbar__meta {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 18px;
  border: 1px solid rgba(96, 160, 207, 0.18);
  background: rgba(8, 24, 39, 0.7);
  color: rgba(223, 241, 255, 0.88);
  box-shadow: 0 16px 34px rgba(0, 0, 0, 0.18);
}

.topbar__signal,
.topbar__pill {
  padding: 7px 12px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 700;
}

.topbar__time {
  min-width: 160px;
  text-align: center;
  font-size: 13px;
  color: rgba(223, 241, 255, 0.9);
}

.topbar__pill {
  background: rgba(57, 194, 255, 0.12);
  color: #b7e6ff;
}

.topbar__signal[data-state='live'] {
  background: rgba(71, 227, 160, 0.18);
  color: #70f0b9;
}

.topbar__signal[data-state='warning'] {
  background: rgba(255, 177, 75, 0.16);
  color: #ffd194;
}

.topbar__signal[data-state='offline'],
.topbar__signal[data-state='connecting'] {
  background: rgba(57, 194, 255, 0.16);
  color: #9edfff;
}

.stats-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 16px;
  margin-bottom: 16px;
}

.status-banner {
  margin-bottom: 14px;
  padding: 10px 14px;
  border: 1px solid rgba(101, 205, 255, 0.22);
  border-radius: 14px;
  background: rgba(7, 24, 40, 0.62);
  color: #d7efff;
}

.status-banner.is-error {
  border-color: rgba(255, 126, 126, 0.28);
  color: #ffd6d6;
}

.dashboard-grid {
  display: grid;
  grid-template-columns: 360px minmax(0, 1fr) 420px;
  gap: 18px;
  min-height: 0;
  flex: 1;
}

.dashboard-col,
.dashboard-center {
  display: grid;
  min-height: 0;
  gap: 18px;
}

.dashboard-col--left {
  grid-template-rows: 1.02fr 0.98fr;
}

.dashboard-center {
  grid-template-rows: minmax(0, 1.46fr) minmax(250px, 0.84fr);
}

.dashboard-col--right {
  grid-template-rows: minmax(232px, 0.96fr) minmax(260px, 1.1fr) 0.88fr;
}

.detail-panel {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(520px, 0.92fr);
  gap: 16px;
  height: 100%;
}

.detail-panel__chart {
  min-height: 0;
}

.detail-panel__info {
  display: flex;
  flex-direction: column;
  justify-content: flex-start;
  gap: 12px;
  min-width: 0;
}

.detail-panel__badges {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
}

.detail-panel__badges span,
.detail-panel__status-btn {
  padding: 7px 11px;
  border-radius: 999px;
  background: rgba(8, 24, 39, 0.78);
  border: 1px solid rgba(100, 182, 230, 0.12);
  font-size: 12px;
  color: rgba(221, 240, 255, 0.9);
}

.detail-panel__stats {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
}

.detail-panel__stat-card {
  display: flex;
  min-width: 0;
  min-height: 70px;
  flex-direction: column;
  justify-content: center;
  padding: 9px 10px;
  border-radius: 12px;
  background:
    linear-gradient(180deg, rgba(12, 32, 52, 0.82), rgba(8, 24, 39, 0.72));
  border: 1px solid rgba(104, 184, 232, 0.16);
  color: #eff9ff;
  text-align: left;
}

.detail-panel__stat-card--normal {
  border-color: rgba(71, 227, 160, 0.24);
  background:
    radial-gradient(circle at 80% 16%, rgba(71, 227, 160, 0.16), transparent 32%),
    linear-gradient(180deg, rgba(12, 40, 50, 0.86), rgba(8, 24, 39, 0.72));
}

.detail-panel__stat-card--abnormal {
  cursor: pointer;
  border-color: rgba(255, 109, 120, 0.24);
  background:
    radial-gradient(circle at 80% 16%, rgba(255, 109, 120, 0.18), transparent 32%),
    linear-gradient(180deg, rgba(46, 20, 32, 0.78), rgba(8, 24, 39, 0.72));
  transition: border-color 0.2s ease, transform 0.2s ease, box-shadow 0.2s ease;
}

.detail-panel__stat-card--abnormal:hover {
  border-color: rgba(255, 139, 104, 0.5);
  transform: translateY(-1px);
  box-shadow: 0 10px 20px rgba(255, 109, 120, 0.1);
}

.detail-panel__stat-card strong {
  display: block;
  margin-bottom: 7px;
  overflow: hidden;
  font-size: 22px;
  line-height: 1;
  color: #ffffff;
  text-overflow: ellipsis;
}

.detail-panel__stat-card span {
  font-size: 11px;
  line-height: 1.2;
  color: rgba(171, 209, 235, 0.78);
}

.detail-panel__status {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
}

.detail-panel__status-btn {
  cursor: pointer;
  transition: border-color 0.2s ease, transform 0.2s ease, background 0.2s ease;
}

.detail-panel__status-btn:hover {
  border-color: rgba(255, 183, 77, 0.42);
  background: rgba(14, 35, 55, 0.9);
  transform: translateY(-1px);
}

.detail-panel__status strong {
  margin-right: 6px;
  color: #ffcf7c;
}

.chart-panel--radar :deep(.chart-panel__body) {
  padding: 0 18px 18px;
}

.area-health__summary {
  flex: 0 0 auto;
  padding: 6px 10px;
  border-radius: 999px;
  border: 1px solid rgba(104, 184, 232, 0.16);
  background: rgba(8, 24, 39, 0.78);
  color: rgba(216, 238, 255, 0.9);
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}

.area-health {
  display: flex;
  flex-direction: column;
  gap: 4px;
  height: 100%;
  min-height: 0;
}

.chart-panel--area-health :deep(.chart-panel__header) {
  padding: 17px 20px 6px;
}

.chart-panel--area-health :deep(.chart-panel__body) {
  padding: 2px 18px 14px;
}

.area-health__thead,
.area-health__row {
  display: grid;
  grid-template-columns: minmax(82px, 1.25fr) 0.88fr 0.52fr 0.52fr 0.72fr 0.88fr;
  align-items: center;
  gap: 6px;
}

.area-health__thead {
  padding: 0 8px;
  color: rgba(171, 209, 235, 0.62);
  font-size: 10px;
  line-height: 1;
}

.area-health__thead span:not(:first-child) {
  text-align: right;
}

.area-health__list {
  display: grid;
  gap: 5px;
  min-height: 0;
  overflow: hidden;
}

.area-health__row {
  position: relative;
  min-height: 25px;
  overflow: hidden;
  padding: 4px 8px;
  border-radius: 9px;
  border: 1px solid rgba(104, 184, 232, 0.12);
  background: rgba(8, 24, 39, 0.54);
}

.area-health__bar {
  position: absolute;
  inset: 0 auto 0 0;
  z-index: 0;
  border-radius: inherit;
  background: linear-gradient(90deg, rgba(71, 216, 161, 0.2), rgba(56, 189, 248, 0.08));
}

.area-health__row.is-warning .area-health__bar {
  background: linear-gradient(90deg, rgba(255, 177, 75, 0.22), rgba(255, 224, 138, 0.08));
}

.area-health__row.is-danger .area-health__bar {
  background: linear-gradient(90deg, rgba(255, 107, 107, 0.24), rgba(255, 177, 75, 0.1));
}

.area-health__row strong,
.area-health__row span,
.area-health__row em {
  position: relative;
  z-index: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.area-health__row strong {
  color: #f4fbff;
  font-size: 12px;
  line-height: 1.1;
}

.area-health__row span,
.area-health__row em {
  color: rgba(216, 238, 255, 0.84);
  font-size: 10px;
  line-height: 1.1;
  text-align: right;
}

.area-health__row span.is-negative {
  color: #ffb4a4;
}

.area-health__row em {
  justify-self: end;
  padding: 3px 6px;
  border-radius: 999px;
  background: rgba(71, 216, 161, 0.12);
  color: #8df0c4;
  font-style: normal;
  font-weight: 700;
}

.area-health__row.is-warning em {
  background: rgba(255, 177, 75, 0.14);
  color: #ffd28c;
}

.area-health__row.is-danger em {
  background: rgba(255, 107, 107, 0.14);
  color: #ffb4a4;
}
</style>
