<template>
  <div class="ds-catelog-handler-container" />
</template>

<script lang="ts" setup>
import { onMounted } from 'vue'

const emits = defineEmits(['loadDsPlugin'])
onMounted(() => emits('loadDsPlugin', []))
</script>

<style lang="less" scoped>
.ds-catelog-handler-container {
  display: none;
}
</style>
