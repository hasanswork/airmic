<script setup lang="ts">
// The small sign near the taskbar while dictating into another program.
import { computed, ref } from 'vue';
import { onEvent } from '@/platform';
import { useListeners } from '@/shared/lib/listeners';
import { useTheme } from '@/features/theme/composables/useTheme';
import AmIcon from './AmIcon.vue';
import AmMeter from './AmMeter.vue';
import { useDictation } from './useDictation';
import './airmic.css';

useTheme();
document.documentElement.style.background = document.body.style.background = 'transparent';

const { view } = useDictation();
const level = ref(0);
void useListeners()(onEvent('audio-level', (value) => { level.value = value; }));
const phase = computed(() => view.value?.phase);
</script>

<template>
  <div class="airmic sign">
    <template v-if="phase === 'listening'">
      <span class="dot"><AmIcon name="mic" /></span><AmMeter :level="level" live />
    </template>
    <template v-else-if="view?.notice">
      <span class="dot warn"><AmIcon name="micoff" /></span><b>{{ $t(`airmic.dict.notice.${view.notice.code}`) }}</b>
    </template>
    <template v-else>
      <span class="dot busy"><AmIcon name="loop" /></span><b>{{ $t('airmic.dict.state.writing') }}…</b>
    </template>
  </div>
</template>

<style scoped>
.airmic.sign {
  height: 100vh; overflow: hidden; display: flex; align-items: center; justify-content: center; gap: 12px;
  border-radius: 16px; background: var(--key); border: 1px solid var(--line); font-size: 13px;
}
.dot { width: 30px; height: 30px; border-radius: 50%; display: grid; place-items: center; background: #d8402f; color: #fff; flex: none; }
.dot.busy { background: var(--blue); }
.dot.warn { background: var(--side); color: var(--amber); }
.airmic.sign :deep(.meter) { gap: 3px; }
.airmic.sign :deep(.meter i) { width: 4px; }
.dot svg { width: 17px; height: 17px; }
</style>
