<script setup>
defineProps({
  title: String,
  subtitle: {
    type: String,
    default: ''
  }
})
</script>

<template>
  <!-- 大屏图表统一外壳：标题、副标题、右上扩展区和内容区保持一致视觉层级。 -->
  <section class="chart-panel">
    <header class="chart-panel__header">
      <div>
        <h3>{{ title }}</h3>
        <p>{{ subtitle }}</p>
      </div>
      <slot name="extra" />
    </header>
    <div class="chart-panel__body">
      <slot />
    </div>
  </section>
</template>

<style scoped>
.chart-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-radius: 24px;
  border: 1px solid rgba(104, 184, 232, 0.18);
  background:
    linear-gradient(180deg, rgba(8, 25, 42, 0.95), rgba(5, 17, 29, 0.88)),
    radial-gradient(circle at top right, rgba(57, 194, 255, 0.08), transparent 38%);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.03), 0 18px 40px rgba(0, 0, 0, 0.18);
  overflow: hidden;
  position: relative;
}

.chart-panel::before {
  content: '';
  position: absolute;
  inset: 0 auto auto 0;
  width: 100%;
  height: 1px;
  background: linear-gradient(90deg, rgba(73, 200, 255, 0.28), rgba(73, 200, 255, 0));
}

.chart-panel__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
  padding: 18px 20px 10px;
}

.chart-panel__header h3 {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  color: #f7fbff;
}

.chart-panel__header p {
  margin: 6px 0 0;
  font-size: 12px;
  color: rgba(171, 209, 235, 0.7);
}

.chart-panel__body {
  flex: 1;
  min-height: 0;
  padding: 6px 16px 16px;
}
</style>
