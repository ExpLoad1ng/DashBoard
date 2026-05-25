<script setup>
defineProps({
  title: String,
  value: [String, Number],
  unit: {
    type: String,
    default: ''
  },
  accent: {
    type: String,
    default: 'cyan'
  },
  subtitle: {
    type: String,
    default: ''
  }
})
</script>

<template>
  <!-- 顶部核心指标卡片，accent 用于区分电、水、告警、在线率等指标类型。 -->
  <div class="stat-card" :data-accent="accent">
    <div class="stat-card__title">{{ title }}</div>
    <div class="stat-card__value">
      <span>{{ value }}</span>
      <small>{{ unit }}</small>
    </div>
    <div class="stat-card__subtitle">{{ subtitle }}</div>
  </div>
</template>

<style scoped>
.stat-card {
  position: relative;
  padding: 18px 20px;
  border: 1px solid rgba(118, 214, 255, 0.18);
  border-radius: 22px;
  background: linear-gradient(180deg, rgba(9, 28, 45, 0.94), rgba(6, 20, 34, 0.82));
  box-shadow: 0 20px 50px rgba(0, 0, 0, 0.22);
  overflow: hidden;
}

.stat-card::before {
  content: '';
  position: absolute;
  inset: 0 auto 0 0;
  width: 4px;
  background: var(--accent-color, #39c2ff);
}

.stat-card[data-accent='gold'] {
  --accent-color: #ffb14b;
}

.stat-card[data-accent='emerald'] {
  --accent-color: #47e3a0;
}

.stat-card[data-accent='rose'] {
  --accent-color: #ff6d78;
}

.stat-card[data-accent='cyan'] {
  --accent-color: #39c2ff;
}

.stat-card__title {
  font-size: 16px;
  letter-spacing: 0.08em;
  color: rgba(216, 238, 255, 0.74);
}

.stat-card__value {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-top: 10px;
  font-weight: 700;
  font-size: 38px;
  color: #f7fbff;
}

.stat-card__value small {
  font-size: 16px;
  color: rgba(216, 238, 255, 0.74);
}

.stat-card__subtitle {
  margin-top: 10px;
  font-size: 13px;
  color: rgba(160, 202, 231, 0.74);
}
</style>
