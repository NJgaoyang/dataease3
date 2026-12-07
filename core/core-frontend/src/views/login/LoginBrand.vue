<!--
  Visual reference: Datart LoginPageLight (Copyright 2021 Datart,
  Apache License 2.0), NJgaoyang/datart dev20261031.
  Vue implementation for DataEase; charts below are decorative examples.
-->
<script setup lang="ts">
import { useI18n } from '@/hooks/web/useI18n'
const { t } = useI18n()
const bars = [36, 62, 51, 80, 69, 90, 100]
</script>

<template>
  <div class="brand-panel">
    <div class="brand-content">
      <svg class="brand-symbol" viewBox="0 0 80 80" fill="currentColor" aria-hidden="true">
        <rect x="8" y="32" width="12" height="40" rx="4" opacity=".85" />
        <rect x="24" y="20" width="12" height="52" rx="4" opacity=".7" />
        <rect x="40" y="8" width="12" height="64" rx="4" />
        <rect x="56" y="24" width="12" height="48" rx="4" opacity=".6" />
      </svg>
      <h2>{{ t('login.brand_title') }}</h2>
      <p class="brand-subtitle">{{ t('login.brand_subtitle') }}</p>
      <div class="chart-grid" aria-hidden="true">
        <div class="chart-card">
          <div class="chart-heading">{{ t('login.brand_revenue') }}<span>↗</span></div>
          <div class="bars">
            <i v-for="(height, index) in bars" :key="index" :style="{ height: height + '%' }" />
          </div>
        </div>
        <div class="chart-card">
          <div class="chart-heading">{{ t('login.brand_activity') }}<span>↗</span></div>
          <svg class="line-chart" viewBox="0 0 200 80" preserveAspectRatio="none">
            <path d="M0 60 L30 45 60 55 90 30 120 40 150 20 180 35 200 15 V80 H0Z" fill="#dbeafe" />
            <path
              d="M0 60 L30 45 60 55 90 30 120 40 150 20 180 35 200 15"
              fill="none"
              stroke="#3b82f6"
              stroke-width="2.5"
              stroke-linejoin="round"
            />
          </svg>
        </div>
      </div>
      <div class="feature-grid">
        <div
          v-for="key in ['brand_sources', 'brand_dashboard', 'brand_analysis']"
          :key="key"
          class="feature-card"
        >
          <span class="feature-dot" />
          {{ t('login.' + key) }}
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped lang="less">
.brand-panel {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: clamp(20px, 3.2vw, 64px);
  background: linear-gradient(135deg, #eff6ff, #dbeafe, #bfdbfe);
  background-size: 180% 180%;
  animation: brand-gradient 12s ease infinite;
  color: #1e293b;
  box-sizing: border-box;
}
.brand-content {
  width: 100%;
  max-width: 620px;
}
.brand-symbol {
  width: clamp(44px, 5vw, 76px);
  color: #2563eb;
}
h2 {
  font-size: clamp(24px, 2.7vw, 46px);
  font-weight: 700;
  margin: 18px 0 8px;
  line-height: 1.25;
}
.brand-subtitle {
  color: #64748b;
  letter-spacing: 1px;
  margin: 0 0 28px;
  font-size: clamp(13px, 1.1vw, 18px);
}
.chart-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 14px;
}
.chart-card,
.feature-card {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 14px;
  padding: 16px;
  box-shadow: 0 3px 12px rgba(30, 64, 175, 0.06);
}
.chart-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #64748b;
  margin-bottom: 16px;
}
.chart-heading span {
  color: #16a34a;
  background: #f0fdf4;
  border-radius: 5px;
  padding: 2px 8px;
}
.bars {
  height: clamp(48px, 7vh, 90px);
  display: flex;
  align-items: flex-end;
  gap: 6px;
}
.bars i {
  flex: 1;
  background: linear-gradient(#93c5fd, #3b82f6);
  border-radius: 4px 4px 0 0;
}
.line-chart {
  width: 100%;
  height: clamp(48px, 7vh, 90px);
  display: block;
}
.feature-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.feature-card {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  line-height: 1.5;
}
.feature-dot {
  width: 6px;
  height: 6px;
  flex: 0 0 6px;
  background: #3b82f6;
  border-radius: 50%;
}
@keyframes brand-gradient {
  0%,
  100% {
    background-position: 0% 50%;
  }
  50% {
    background-position: 100% 50%;
  }
}
@media (prefers-reduced-motion: reduce) {
  .brand-panel {
    animation: none;
  }
}
</style>
