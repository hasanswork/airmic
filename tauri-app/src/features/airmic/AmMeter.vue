<script setup lang="ts">
import { computed } from 'vue';

const props = defineProps<{ level: number; live: boolean }>();

const BARS = 30;
const height = (i: number) => 6 + Math.round(Math.abs(Math.sin(i * 1.7)) * 20);
const lit = computed(() =>
  props.live ? Math.round((Math.max(0, Math.min(100, Number(props.level) || 0)) / 100) * BARS) : 0,
);
</script>

<template>
  <div class="meter" role="img" :aria-label="$t('airmic.level')">
    <i v-for="i in BARS" :key="i" :class="{ lit: i <= lit }" :style="{ height: `${i <= lit ? height(i) : 4}px` }" />
  </div>
</template>
