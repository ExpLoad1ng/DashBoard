<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'

const props = defineProps({
  mapItems: {
    type: Array,
    default: () => []
  },
  selectedId: {
    type: String,
    default: ''
  }
})

const emit = defineEmits(['select'])
const svgMarkup = ref('')
const svgContainerRef = ref(null)
const mapViewportRef = ref(null)
const viewportScale = ref(1.08)
const viewportOffset = ref({ x: 0, y: -2 })
const dragging = ref(false)
const dragStart = ref({ x: 0, y: 0, offsetX: 0, offsetY: 0 })
const suppressClickUntil = ref(0)
const minScale = 0.82
const maxScale = 3.2

// 任务书要求“动态热力图”和“点击区域地图下钻查看子节点数据”。
// 本组件的实现方式是：保留校园原始 SVG 底图，在运行时把后端 mapHeat 数据映射到 SVG 节点，
// 再给每个楼栋节点写入 data-building-id，从而让静态地图具备热力着色、悬浮提示和点击下钻能力。
// 原始 SVG 中楼栋形状和文字是分开的节点，这里维护二者的映射，保证文字也能点击下钻。
const textMapBySvgId = {
  svg_1: ['svg_40'],
  svg_14: ['svg_46'],
  svg_15: ['svg_47'],
  svg_16: ['svg_54'],
  svg_17: ['svg_52'],
  svg_18: ['svg_51'],
  svg_19: ['svg_50'],
  svg_20: ['svg_49'],
  svg_21: ['svg_48'],
  svg_24: ['svg_55'],
  svg_25: ['svg_57'],
  svg_27: ['svg_58'],
  svg_28: ['svg_56'],
  svg_29: ['svg_59'],
  svg_30: ['svg_60'],
  svg_31: ['svg_63'],
  svg_32: ['svg_67'],
  svg_33: ['svg_66'],
  svg_34: ['svg_65'],
  svg_35: ['svg_61'],
  svg_36: ['svg_62'],
  svg_37: ['svg_64'],
  svg_38: ['svg_71'],
  svg_39: ['svg_70'],
  svg_69: ['svg_68']
}

const maxElectricity = computed(() => {
  const values = props.mapItems.map((item) => item.electricityKwh)
  return values.length ? Math.max(...values) : 1
})

const loadSvg = async () => {
  // 使用校园原始 SVG 作为底图，再在运行时注入热力颜色和点击属性。
  // 这种方式比把 SVG 手工改成大量 Vue 组件更轻，后续替换校园底图也更方便。
  const response = await fetch('/campus-raw.svg')
  svgMarkup.value = await response.text()
}

const mapTransform = computed(() => ({
  transform: `translate3d(${viewportOffset.value.x}px, ${viewportOffset.value.y}px, 0) scale(${viewportScale.value})`
}))

const clampScale = (scale) => Math.max(minScale, Math.min(maxScale, scale))

const zoomBy = (factor) => {
  // 地图缩放只改变视口 scale，不改动楼栋数据本身；适合大屏上查看局部楼栋。
  viewportScale.value = clampScale(viewportScale.value * factor)
}

const resetView = () => {
  viewportScale.value = 1.08
  viewportOffset.value = { x: 0, y: -2 }
}

const handleWheel = (event) => {
  const direction = event.deltaY > 0 ? 0.9 : 1.1
  zoomBy(direction)
}

const handlePointerDown = (event) => {
  if (event.button !== 0) {
    return
  }
  dragging.value = true
  dragStart.value = {
    x: event.clientX,
    y: event.clientY,
    offsetX: viewportOffset.value.x,
    offsetY: viewportOffset.value.y
  }
}

const handlePointerMove = (event) => {
  if (!dragging.value) {
    return
  }

  const nextX = dragStart.value.offsetX + event.clientX - dragStart.value.x
  const nextY = dragStart.value.offsetY + event.clientY - dragStart.value.y
  const distance = Math.hypot(nextX - dragStart.value.offsetX, nextY - dragStart.value.offsetY)

  if (distance > 4) {
    // 拖拽结束时浏览器也会触发 click，这里短暂抑制，避免误触发楼栋下钻。
    suppressClickUntil.value = Date.now() + 180
  }

  viewportOffset.value = { x: nextX, y: nextY }
}

const handlePointerUp = (event) => {
  if (!dragging.value) {
    return
  }
  dragging.value = false
}

const handleMapClick = (event) => {
  // 点击事件采用事件委托：无论用户点到楼栋形状还是对应文字，
  // 只要向上能找到 data-building-id，就把楼栋 id 抛给父组件。
  if (Date.now() < suppressClickUntil.value) {
    return
  }

  const target = event.target instanceof Element ? event.target : null
  if (!target) {
    return
  }

  const clickable = target.closest('[data-building-id]')
  const buildingId = clickable?.getAttribute('data-building-id')
  if (buildingId) {
    emit('select', buildingId)
  }
}

const getFillColor = (item) => {
  // 热力颜色由能耗占比和告警数量共同决定，高能耗/多告警楼栋会更偏暖色。
  // electricityKwh 体现能耗水平，alertCount 作为告警增强项，
  // 所以“低能耗但多告警”的楼栋也能在地图上被突出。
  const heatRatio = Math.min(1, item.electricityKwh / maxElectricity.value)
  const alertBoost = Math.min(0.18, item.alertCount * 0.045)
  const finalRatio = Math.min(1, heatRatio * 0.82 + alertBoost)

  if (finalRatio < 0.22) return '#2d8fff'
  if (finalRatio < 0.42) return '#32c8ff'
  if (finalRatio < 0.62) return '#3ed39b'
  if (finalRatio < 0.8) return '#ffb347'
  return '#ff6d6d'
}

const paintSvg = async () => {
  // paintSvg 会在 mapItems 或 selectedId 改变时重新执行。
  // 这意味着 WebSocket 推来新快照后，地图颜色和选中态会自动跟着刷新。
  await nextTick()
  const host = svgContainerRef.value
  if (!host) {
    return
  }

  const svgRoot = host.querySelector('svg')
  if (!svgRoot) {
    return
  }

  svgRoot.setAttribute('viewBox', '0 74 430 406')
  svgRoot.setAttribute('preserveAspectRatio', 'xMidYMid meet')
  svgRoot.style.overflow = 'visible'

  props.mapItems.forEach((item) => {
    const target = host.querySelector(`#${item.svgId}`)
    if (!target) {
      return
    }

    // 把后端聚合数据回填到 SVG 节点上，使原始静态地图具备热力和交互能力。
    // svgId 来自后端 MapHeatItem，负责把数据库楼栋 id 与 SVG DOM 节点关联起来。
    target.style.fill = getFillColor(item)
    target.style.stroke = item.buildingId === props.selectedId ? '#ffffff' : 'rgba(255,255,255,0.42)'
    target.style.strokeWidth = item.buildingId === props.selectedId ? '2.8' : '1.2'
    target.style.filter =
      item.buildingId === props.selectedId ? 'drop-shadow(0 0 16px rgba(255, 190, 95, 0.38))' : 'none'
    target.style.cursor = 'pointer'
    target.style.transition = 'fill 0.28s ease, stroke 0.28s ease, stroke-width 0.28s ease, filter 0.28s ease'
    target.setAttribute('data-building-id', item.buildingId)
    target.setAttribute('data-svg-id', item.svgId)

    let titleNode = target.querySelector('title')
    if (!titleNode) {
      titleNode = document.createElementNS('http://www.w3.org/2000/svg', 'title')
      target.appendChild(titleNode)
    }
    titleNode.textContent = `${item.buildingName} | 电耗 ${item.electricityKwh} kWh | 水耗 ${item.waterTon} 吨`

    const relatedTextIds = textMapBySvgId[item.svgId] || []
    relatedTextIds.forEach((textId) => {
      const textNode = host.querySelector(`#${textId}`)
      if (!textNode) {
        return
      }

      // 文字节点和楼栋图形共享 buildingId，因此点击楼栋名也能触发同样的下钻逻辑。
      textNode.style.cursor = 'pointer'
      textNode.style.fill = item.buildingId === props.selectedId ? '#ffffff' : 'rgba(233, 243, 255, 0.92)'
      textNode.style.fontWeight = item.buildingId === props.selectedId ? '700' : '500'
      textNode.setAttribute('data-building-id', item.buildingId)
      textNode.setAttribute('data-svg-id', item.svgId)
    })
  })
}

watch(() => props.mapItems, paintSvg, { deep: true })
watch(() => props.selectedId, paintSvg)

onMounted(async () => {
  await loadSvg()
  await paintSvg()
})
</script>

<template>
  <div class="campus-map">
    <div class="campus-map__tools" aria-label="地图缩放控制">
      <button type="button" @click="zoomBy(1.16)">放大</button>
      <button type="button" @click="zoomBy(0.86)">缩小</button>
      <button type="button" @click="resetView">复位</button>
    </div>
    <div
      ref="mapViewportRef"
      class="campus-map__viewport"
      :class="{ 'is-dragging': dragging }"
      @wheel.prevent="handleWheel"
      @pointerdown="handlePointerDown"
      @pointermove="handlePointerMove"
      @pointerup="handlePointerUp"
      @pointercancel="handlePointerUp"
      @pointerleave="handlePointerUp"
      @click="handleMapClick"
    >
      <div ref="svgContainerRef" class="campus-map__svg" :style="mapTransform" v-html="svgMarkup"></div>
    </div>
    <div class="campus-map__hint">滚轮缩放 · 拖拽移动 · 点击楼栋联动</div>
    <div class="campus-map__legend">
      <span><i class="lv-cold"></i>低负荷</span>
      <span><i class="lv-mid"></i>中负荷</span>
      <span><i class="lv-hot"></i>高负荷 / 告警</span>
    </div>
  </div>
</template>

<style scoped>
.campus-map {
  position: relative;
  height: 100%;
  min-height: 0;
  overflow: hidden;
  border-radius: 20px;
  background:
    radial-gradient(circle at center, rgba(57, 194, 255, 0.14), transparent 46%),
    linear-gradient(180deg, rgba(8, 28, 47, 0.98), rgba(5, 16, 28, 0.78));
}

.campus-map__viewport {
  position: absolute;
  inset: 8px 8px 44px;
  overflow: hidden;
  border-radius: 18px;
  cursor: grab;
  background:
    linear-gradient(rgba(87, 151, 197, 0.055) 1px, transparent 1px),
    linear-gradient(90deg, rgba(87, 151, 197, 0.055) 1px, transparent 1px),
    radial-gradient(circle at center, rgba(45, 143, 255, 0.14), transparent 54%);
  background-size: 28px 28px, 28px 28px, 100% 100%;
}

.campus-map__viewport.is-dragging {
  cursor: grabbing;
}

.campus-map__svg {
  position: absolute;
  inset: 8px 10px 10px;
  transform-origin: center center;
  transition: transform 0.18s ease-out;
  will-change: transform;
}

.campus-map__viewport.is-dragging .campus-map__svg {
  transition: none;
}

.campus-map__svg :deep(svg) {
  width: 100%;
  height: 100%;
  opacity: 0.96;
  filter: drop-shadow(0 16px 26px rgba(0, 0, 0, 0.24));
}

.campus-map__svg :deep(text) {
  fill: rgba(228, 242, 255, 0.92);
  stroke: none;
  pointer-events: auto;
  user-select: none;
}

.campus-map__svg :deep(rect) {
  vector-effect: non-scaling-stroke;
}

.campus-map__tools {
  position: absolute;
  top: 14px;
  right: 16px;
  z-index: 3;
  display: flex;
  gap: 8px;
  padding: 7px;
  border: 1px solid rgba(100, 182, 230, 0.16);
  border-radius: 999px;
  background: rgba(3, 15, 26, 0.76);
  backdrop-filter: blur(8px);
}

.campus-map__tools button {
  height: 28px;
  padding: 0 10px;
  border: 0;
  border-radius: 999px;
  background: rgba(67, 151, 211, 0.18);
  color: rgba(231, 246, 255, 0.9);
  font-size: 12px;
  cursor: pointer;
  transition: background 0.18s ease, color 0.18s ease, transform 0.18s ease;
}

.campus-map__tools button:hover {
  background: rgba(76, 203, 255, 0.28);
  color: #ffffff;
  transform: translateY(-1px);
}

.campus-map__hint {
  position: absolute;
  left: 18px;
  bottom: 15px;
  z-index: 2;
  color: rgba(193, 224, 245, 0.68);
  font-size: 12px;
  pointer-events: none;
}

.campus-map__legend {
  position: absolute;
  right: 18px;
  bottom: 14px;
  display: flex;
  gap: 14px;
  padding: 10px 12px;
  border-radius: 14px;
  background: rgba(4, 16, 27, 0.74);
  color: rgba(216, 238, 255, 0.82);
  font-size: 12px;
}

.campus-map__legend span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.campus-map__legend i {
  display: inline-block;
  width: 12px;
  height: 12px;
  border-radius: 50%;
}

.lv-cold {
  background: #41b8ff;
}

.lv-mid {
  background: #35d89b;
}

.lv-hot {
  background: linear-gradient(135deg, #ffb44d, #ff5b6b);
}
</style>
