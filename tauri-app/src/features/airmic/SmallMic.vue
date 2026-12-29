<script setup lang="ts">
// AirMic in a small window for a corner of the screen: the microphone at a glance.
import { computed } from 'vue';
import type { useAudio } from '@/features/audio/composables/useAudio';
import type { useServer } from '@/features/connection/composables/useServer';
import { appWindow } from '@/platform';
import AmIcon from './AmIcon.vue';
import AmMeter from './AmMeter.vue';
import { MIC_TONE, type MicPhase } from './phase';

const props = defineProps<{
  audio: ReturnType<typeof useAudio>;
  server: ReturnType<typeof useServer>;
  phase: MicPhase;
}>();
const silent = computed(() => props.phase === 'live' && props.audio.isMuted.value);
const tone = computed(() => (silent.value ? 'a' : MIC_TONE[props.phase]));
const emit = defineEmits<{ grow: [] }>();

// Everything but the buttons moves the window; a double click makes it large again.
let from: { x: number; y: number } | null = null;
const onDown = (e: PointerEvent) => {
  const free = e.button === 0 && !(e.target as HTMLElement).closest('button');
  from = free ? { x: e.clientX, y: e.clientY } : null;
};
function onMove(e: PointerEvent) {
  if (!from || Math.hypot(e.clientX - from.x, e.clientY - from.y) < 4) return;
  from = null;
  void appWindow.startDragging();
}
function onDouble(e: MouseEvent) {
  if (!(e.target as HTMLElement).closest('button')) emit('grow');
}
</script>

<template>
  <div class="mini" @pointerdown="onDown" @pointermove="onMove" @pointerup="from = null" @dblclick="onDouble">
    <button
      class="big" :class="{ on: phase !== 'off' }" :aria-pressed="phase !== 'off'" :aria-label="$t(phase === 'off' ? 'airmic.start' : 'airmic.stop')"
      :title="$t(phase === 'off' ? 'airmic.start' : 'airmic.stop')" @click="server.toggleStreaming()"
    >
      <AmIcon :name="phase === 'starting' ? 'loop' : 'power'" />
    </button>
    <div class="what">
      <span class="state" :class="tone || 'n'"><i class="d" :class="tone" />{{ silent ? $t('airmic.mute.muted') : $t(`airmic.nav.${phase}`) }}</span>
      <AmMeter :level="audio.audioLevel.value" :live="phase === 'live' && !silent" />
    </div>
    <button
      class="ib" :class="{ muted: audio.isMuted.value }" :aria-pressed="audio.isMuted.value" :aria-label="$t('airmic.mute.label')"
      :title="$t('airmic.mute.label')" @click="audio.toggleMute()"
    >
      <AmIcon :name="audio.isMuted.value ? 'micoff' : 'mic'" />
    </button>
    <button class="ib" :aria-label="$t('airmic.large')" :title="$t('airmic.large')" @click="emit('grow')"><AmIcon name="grow" /></button>
  </div>
</template>
