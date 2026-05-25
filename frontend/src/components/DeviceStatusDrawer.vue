<script setup>
defineProps({
  open: Boolean,
  title: {
    type: String,
    default: ''
  },
  buildingName: {
    type: String,
    default: ''
  },
  items: {
    type: Array,
    default: () => []
  }
})

const emit = defineEmits(['close'])
</script>

<template>
  <!-- 侧边栏用于承载楼栋下钻后的设备明细，items 由父组件按在线/离线/告警状态筛选。 -->
  <div v-if="open" class="device-drawer">
    <div class="device-drawer__mask" @click="emit('close')"></div>
    <aside class="device-drawer__panel">
      <header class="device-drawer__header">
        <div>
          <p>{{ buildingName }}</p>
          <h3>{{ title }}</h3>
        </div>
        <button class="device-drawer__close" @click="emit('close')">×</button>
      </header>

      <div class="device-drawer__body">
        <div v-if="!items.length" class="device-drawer__empty">当前没有对应设备</div>
        <article v-for="item in items" :key="item.id" class="device-drawer__item">
          <div class="device-drawer__top">
            <strong>{{ item.name }}</strong>
            <span :data-status="item.status">{{ item.status }}</span>
          </div>
          <div class="device-drawer__meta">{{ item.type }} · {{ item.metric }}</div>
          <div class="device-drawer__message">{{ item.message }}</div>
          <div class="device-drawer__time">最近状态：{{ item.lastSeen }}</div>
        </article>
      </div>
    </aside>
  </div>
</template>

<style scoped>
.device-drawer {
  position: fixed;
  inset: 0;
  z-index: 40;
}

.device-drawer__mask {
  position: absolute;
  inset: 0;
  background: rgba(2, 10, 18, 0.42);
  backdrop-filter: blur(4px);
}

.device-drawer__panel {
  position: absolute;
  top: 0;
  right: 0;
  display: flex;
  flex-direction: column;
  width: 420px;
  height: 100%;
  border-left: 1px solid rgba(98, 173, 220, 0.18);
  background: linear-gradient(180deg, rgba(7, 23, 38, 0.98), rgba(4, 14, 24, 0.98));
  box-shadow: -24px 0 48px rgba(0, 0, 0, 0.28);
}

.device-drawer__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 22px 20px 18px;
  border-bottom: 1px solid rgba(98, 173, 220, 0.12);
}

.device-drawer__header p {
  margin: 0 0 6px;
  font-size: 12px;
  color: rgba(168, 207, 233, 0.78);
}

.device-drawer__header h3 {
  margin: 0;
  font-size: 22px;
  color: #f3fbff;
}

.device-drawer__close {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: rgba(15, 34, 52, 0.88);
  color: #dceeff;
  font-size: 22px;
  cursor: pointer;
}

.device-drawer__body {
  flex: 1;
  overflow: auto;
  padding: 18px;
}

.device-drawer__empty {
  display: grid;
  place-items: center;
  height: 100%;
  color: rgba(168, 207, 233, 0.72);
}

.device-drawer__item {
  margin-bottom: 12px;
  padding: 14px 14px 12px;
  border-radius: 16px;
  border: 1px solid rgba(98, 173, 220, 0.14);
  background: rgba(9, 27, 43, 0.78);
}

.device-drawer__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.device-drawer__top strong {
  font-size: 14px;
  color: #f7fbff;
}

.device-drawer__top span {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
}

.device-drawer__top span[data-status='在线'] {
  background: rgba(71, 227, 160, 0.16);
  color: #71edba;
}

.device-drawer__top span[data-status='离线'] {
  background: rgba(255, 177, 75, 0.18);
  color: #ffd094;
}

.device-drawer__top span[data-status='告警'] {
  background: rgba(255, 109, 120, 0.18);
  color: #ff9ca5;
}

.device-drawer__meta,
.device-drawer__message,
.device-drawer__time {
  margin-top: 8px;
  font-size: 12px;
  color: rgba(176, 211, 234, 0.8);
}
</style>
