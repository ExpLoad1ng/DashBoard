<script setup>
import * as echarts from 'echarts'
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps({
  option: {
    type: Object,
    required: true
  }
})

const emit = defineEmits(['chart-click'])
const chartRef = ref(null)
let chartInstance = null

// 任务书要求使用 ECharts 绘制趋势图、排行图、区域在线率、雷达图等可视化组件。
// 本组件把 ECharts 初始化、更新、点击事件和窗口 resize 统一封装起来，
// App.vue 只需要传入 option，就能复用同一套图表生命周期逻辑。
// 统一封装 ECharts 生命周期，页面上的所有图表都通过 option 响应式更新。
const resizeChart = () => {
  chartInstance?.resize()
}

const bindChart = async () => {
  await nextTick()
  if (!chartRef.value) {
    return
  }

  if (!chartInstance) {
    // 只在第一次挂载时初始化实例；后续 WebSocket 数据更新只调用 setOption，避免反复销毁重建。
    chartInstance = echarts.init(chartRef.value)
    chartInstance.on('click', (params) => emit('chart-click', params))
    window.addEventListener('resize', resizeChart)
  }

  // notMerge=false 可以保留图例开关等交互状态，避免 WebSocket 更新后用户选择被重置。
  // lazyUpdate=true 让 ECharts 在合适时机批量更新，提高实时刷新时的渲染流畅度。
  chartInstance.setOption(props.option, {
    notMerge: false,
    lazyUpdate: true
  })
}

watch(
  () => props.option,
  async () => {
    await bindChart()
  },
  { deep: true, immediate: true }
)

onMounted(async () => {
  await bindChart()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeChart)
  chartInstance?.dispose()
  chartInstance = null
})
</script>

<template>
  <div ref="chartRef" class="chart-host"></div>
</template>

<style scoped>
.chart-host {
  width: 100%;
  height: 100%;
  min-height: 0;
}
</style>
