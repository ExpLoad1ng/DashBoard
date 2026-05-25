import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

// 任务书要求大屏在 1080P、4K 或拼接屏上都能保持比例不失真。
// 本项目采用“固定 1920x1080 设计稿 + transform: scale 整体缩放”的方案，
// 业务组件始终按同一套像素坐标布局，外层舞台负责根据窗口大小等比缩放。
export function useResponsiveScale(width = 1920, height = 1080) {
  const scale = ref(1)

  const updateScale = () => {
    // 以 1920x1080 为设计稿尺寸，按屏幕较短边等比缩放，兼容 1080P 和 4K 大屏。
    // 取 Math.min 可以保证完整画面始终放进屏幕，不会因为宽高比不同而裁切。
    const nextScale = Math.min(window.innerWidth / width, window.innerHeight / height)
    scale.value = Number.isFinite(nextScale) && nextScale > 0 ? nextScale : 1
  }

  onMounted(() => {
    updateScale()
    window.addEventListener('resize', updateScale)
  })

  onBeforeUnmount(() => {
    window.removeEventListener('resize', updateScale)
  })

  const stageStyle = computed(() => ({
    // 固定舞台尺寸 + transform 缩放，能避免复杂网格在不同分辨率下重新换行变形。
    // translate(-50%, -50%) 负责居中，scale 负责按比例适配。
    width: `${width}px`,
    height: `${height}px`,
    transform: `translate(-50%, -50%) scale(${scale.value})`
  }))

  return {
    scale,
    stageStyle
  }
}
