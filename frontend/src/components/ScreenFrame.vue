<script setup>
import { useResponsiveScale } from '../composables/useResponsiveScale'

// ScreenFrame 是大屏最外层舞台。任务书中的“大屏自适应布局与样式优化”主要由它承载：
// 外层固定占满浏览器窗口，内层 screen-stage 保持 1920x1080，再由 useResponsiveScale 等比缩放。
// 外层大屏舞台统一处理分辨率适配，内部业务组件始终按 1920x1080 设计稿布局。
const { scale, stageStyle } = useResponsiveScale()
</script>

<template>
  <div class="screen-frame">
    <div class="screen-stage" :style="stageStyle">
      <slot :scale="scale" />
    </div>
  </div>
</template>

<style scoped>
.screen-frame {
  position: fixed;
  inset: 0;
  overflow: hidden;
  background:
    radial-gradient(circle at top, rgba(57, 194, 255, 0.16), transparent 34%),
    radial-gradient(circle at 75% 20%, rgba(255, 177, 75, 0.14), transparent 24%),
    linear-gradient(135deg, #04111e 0%, #071b2f 48%, #020814 100%);
}

.screen-stage {
  position: absolute;
  top: 50%;
  left: 50%;
  transform-origin: center center;
}
</style>
