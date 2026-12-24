<script setup lang="ts">
import { computed } from 'vue';
import { useI18n } from 'vue-i18n';
import type { useAudio } from '@/features/audio/composables/useAudio';
import type { useServer } from '@/features/connection/composables/useServer';
import AmIcon from './AmIcon.vue';
import AmMeter from './AmMeter.vue';
import type { MicPhase } from './phase';
import { MIC_TONE } from './phase';

const props = defineProps<{
  audio: ReturnType<typeof useAudio>;
  server: ReturnType<typeof useServer>;
  phase: MicPhase;
}>();

const { t } = useI18n();
const { audioLevel, isMuted, headsetMic, playback, repairing } = props.audio;
const { displayIp, serverPort, serverState } = props.server;

const live = computed(() => serverState.value === 'streaming');
const isOn = computed(() => serverState.value !== 'idle');
const subline = computed(() =>
  props.phase === 'live' && isMuted.value ? t('airmic.sub.muted') : t(`airmic.sub.${props.phase}`),
);

const micChoices = [
  { key: 'music', headset: false, icon: 'music' },
  { key: 'headphone', headset: true, icon: 'head' },
] as const;
// The phone reports its microphone once connected; until then the choice is off.
const micReady = computed(() => live.value && headsetMic.value !== null);
const playbackHint = computed(() => {
  const { error, device } = playback.value;
  return error || (device ? t('airmic.pcSound.sending', { device }) : t('airmic.pcSound.hint'));
});
</script>

<template>
  <div class="body">
    <div><span class="state" :class="MIC_TONE[phase] || 'n'"><i class="d" :class="MIC_TONE[phase]" />{{ $t(`airmic.state.${phase}`) }}</span></div>
    <h3>{{ $t(`airmic.head.${phase}`) }}</h3>
    <p class="sub">{{ subline }}</p>

    <div class="well">
      <button v-if="phase === 'blocked'" class="btn p" :disabled="repairing" @click="audio.repairAudio()">
        <AmIcon name="wrench" />{{ repairing ? $t('airmic.fixing') : $t('airmic.fixNow') }}
      </button>
      <button class="power" :class="{ stop: isOn }" :aria-pressed="isOn" @click="server.toggleStreaming()">
        <AmIcon :name="phase === 'starting' ? 'loop' : 'power'" />{{ isOn ? $t('airmic.stop') : $t('airmic.start') }}
      </button>
      <AmMeter :level="audioLevel" :live="phase === 'live' && !isMuted" />
      <p v-if="phase === 'waiting'" class="addr">{{ $t('airmic.address', { ip: displayIp, port: serverPort }) }}</p>
      <p v-else-if="phase === 'live'" class="addr">{{ $t('airmic.connected') }}</p>
    </div>

    <div class="keys">
      <div class="k">
        <small>{{ $t('airmic.mic.label') }}</small>
        <div class="seg" role="radiogroup" :aria-label="$t('airmic.mic.label')" :title="micReady ? '' : $t('airmic.mic.unavailable')">
          <button
            v-for="choice in micChoices"
            :key="choice.key"
            role="radio"
            :aria-checked="headsetMic === choice.headset"
            :class="{ on: headsetMic === choice.headset }"
            :disabled="!micReady"
            :title="$t(`airmic.mic.${choice.key}Hint`)"
            @click="audio.setHeadsetMic(choice.headset)"
          >
            <AmIcon :name="choice.icon" />{{ $t(`airmic.mic.${choice.key}`) }}
          </button>
        </div>
      </div>
      <button
        class="k"
        :class="{ on: playback.enabled, warn: !!playback.error }"
        :disabled="!live"
        :aria-pressed="playback.enabled"
        :title="playbackHint"
        @click="audio.togglePlayback()"
      >
        <small>{{ $t('airmic.pcSound.label') }}</small>
        <span class="v"><AmIcon name="spk" />{{ playback.error ? $t('airmic.pcSound.error') : playback.enabled ? $t('airmic.on') : $t('airmic.off') }}</span>
      </button>
      <button class="k" :class="{ warn: isMuted }" :aria-pressed="isMuted" @click="audio.toggleMute()">
        <small>{{ $t('airmic.mute.label') }}</small>
        <span class="v"><AmIcon :name="isMuted ? 'micoff' : 'mic'" />{{ isMuted ? $t('airmic.mute.muted') : $t('airmic.mute.live') }}</span>
      </button>
    </div>
  </div>
</template>
