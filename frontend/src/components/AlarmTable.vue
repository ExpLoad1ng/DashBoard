<script setup>
defineProps({
  alarms: {
    type: Array,
    default: () => []
  }
})
</script>

<template>
  <!-- 告警列表展示后端规则检测出的最新异常，而不是前端随机生成文案。 -->
  <div class="alarm-table">
    <div v-if="!alarms.length" class="alarm-table__empty">暂无异常告警</div>
    <div v-for="alarm in alarms" :key="alarm.id" class="alarm-table__row">
      <div class="alarm-table__badge" :data-level="alarm.level">{{ alarm.level }}</div>
      <div class="alarm-table__content">
        <div class="alarm-table__title">{{ alarm.buildingName }} / {{ alarm.deviceName }}</div>
        <div class="alarm-table__message">{{ alarm.message }}</div>
      </div>
      <div class="alarm-table__time">{{ alarm.happenedAt.slice(11) }}</div>
    </div>
  </div>
</template>

<style scoped>
.alarm-table {
  display: grid;
  gap: 10px;
  max-height: 100%;
  overflow: auto;
  padding-right: 4px;
}

.alarm-table__empty {
  display: grid;
  place-items: center;
  min-height: 220px;
  color: rgba(171, 209, 235, 0.72);
}

.alarm-table__row {
  display: grid;
  grid-template-columns: 72px 1fr 76px;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 14px;
  background: rgba(8, 23, 39, 0.7);
  border: 1px solid rgba(88, 165, 214, 0.15);
}

.alarm-table__badge {
  display: inline-grid;
  place-items: center;
  height: 32px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 700;
  color: #fff;
}

.alarm-table__badge[data-level='严重'] {
  background: linear-gradient(135deg, #ff5971, #ff7d52);
}

.alarm-table__badge[data-level='中等'] {
  background: linear-gradient(135deg, #ff9d43, #ffc35b);
}

.alarm-table__badge[data-level='提示'] {
  background: linear-gradient(135deg, #27b7ff, #52d1cc);
}

.alarm-table__content {
  display: grid;
  gap: 4px;
}

.alarm-table__title {
  font-size: 14px;
  color: #f4faff;
}

.alarm-table__message,
.alarm-table__time {
  font-size: 12px;
  color: rgba(171, 209, 235, 0.76);
}
</style>
