<script setup lang="ts">
import { computed, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { command, type DictationRunOn, type DictationView } from '@/platform';
import AmIcon from './AmIcon.vue';
import AmMeter from './AmMeter.vue';
import AmSwitch from './AmSwitch.vue';
import { DICTATION_TONE, type DictationPhase } from './phase';
import { tell } from './useDictation';

const props = defineProps<{
  view: DictationView;
  phase: DictationPhase;
  percent: number;
  level: number;
}>();
defineEmits<{ goMic: [] }>();

const { t, te } = useI18n();
const RUN_ON = ['auto', 'gpu', 'cpu'] as const;
const MB = 1_000_000;

/** Some sentences differ when the key toggles. */
const words = (part: 'head' | 'sub') => {
  const key = `airmic.dict.${part}.${props.phase}`;
  return t(!props.view.hold && te(`${key}Toggle`) ? `${key}Toggle` : key);
};

// The graphics card needs its own model; ask before fetching 1.4 GB.
const askGpu = ref(false);
const gpuDownload = computed(() => props.view.download?.gpu === true);
function choose(runOn: DictationRunOn) {
  askGpu.value = runOn === 'gpu' && !props.view.gpuModel;
  if (!askGpu.value) tell(command('set_dictation', { runOn }));
}
function download(gpu: boolean) {
  askGpu.value = false;
  tell(command('download_dictation_model', { gpu }));
}
const chosen = computed(() => (gpuDownload.value || askGpu.value ? 'gpu' : props.view.runOn));

const runNote = computed(() => {
  const { gpuName, onGpu, runOn } = props.view;
  if (!gpuName) return t('airmic.dict.noGpu');
  if (runOn === 'cpu') return t('airmic.dict.cpuNote');
  if (onGpu) return t('airmic.dict.usingGpu', { name: gpuName });
  return runOn === 'gpu' ? t('airmic.dict.gpuNote') : t('airmic.dict.usingCpu');
});
const last = computed(() => {
  const spoken = props.view.last;
  return spoken && t('airmic.dict.last', {
    seconds: (spoken.ms / 1000).toFixed(1),
    device: t(spoken.gpu ? 'airmic.dict.gpu' : 'airmic.dict.cpu'),
  });
});
</script>

<template>
  <div class="body">
    <div><span class="state" :class="DICTATION_TONE[phase] || 'n'"><i class="d" :class="DICTATION_TONE[phase]" />{{ $t(`airmic.dict.state.${phase}`) }}</span></div>
    <h3>{{ words('head') }}</h3>
    <p class="sub">{{ words('sub') }}</p>

    <div class="well">
      <template v-if="phase === 'none'">
        <div class="said dimtxt">{{ $t('airmic.dict.model') }}</div>
        <button class="btn p" @click="download(false)"><AmIcon name="dl" />{{ $t('airmic.dict.get') }}</button>
      </template>
      <template v-else-if="phase === 'download' && view.download">
        <div class="ring busy"><AmIcon name="loop" /></div>
        <div class="said dimtxt">
          {{ $t('airmic.dict.amount', { done: Math.round(view.download.done / MB), total: Math.round(view.download.total / MB) }) }}
          <div class="bar" style="margin: 10px auto 0"><i :style="{ width: `${percent}%` }" /></div>
        </div>
        <button class="btn sm" @click="tell(command('cancel_dictation_download'))">{{ $t('airmic.dict.cancel') }}</button>
      </template>
      <button v-else-if="phase === 'phone' || phase === 'muted'" class="btn p" @click="$emit('goMic')"><AmIcon name="mic" />{{ $t('airmic.dict.goMic') }}</button>
      <template v-else-if="phase === 'listening'">
        <div class="ring rec"><AmIcon name="mic" /></div>
        <AmMeter :level="level" live />
      </template>
      <div v-else-if="phase === 'loading' || phase === 'writing'" class="ring busy"><AmIcon name="loop" /></div>
      <template v-else-if="phase === 'ready'">
        <div class="ring"><AmIcon name="mic" /></div>
        <div class="hold">
          {{ $t(view.hold ? 'airmic.dict.hold' : 'airmic.dict.press') }} <kbd>{{ view.keyName }}</kbd>
          {{ $t(view.hold ? 'airmic.dict.andSpeak' : 'airmic.dict.startStop') }}
        </div>
        <div v-if="view.last && (!view.notice || view.notice.code === 'typeFailed')" class="last"><q>{{ view.last.text }}</q>{{ last }}</div>
      </template>
      <div v-else class="ring"><AmIcon name="micoff" /></div>
      <p v-if="view.notice" class="oops" :title="view.notice.detail">{{ $t(`airmic.dict.notice.${view.notice.code}`) }}</p>
    </div>

    <div class="list">
      <div class="row">
        <AmIcon name="type" />
        <div><b>{{ $t('airmic.dict.row') }}</b><small>{{ $t('airmic.dict.rowNote') }}</small></div>
        <AmSwitch :model-value="view.enabled" :label="$t('airmic.dict.row')" @update:model-value="(enabled) => tell(command('set_dictation', { enabled }))" />
      </div>
      <div class="row">
        <AmIcon name="key" />
        <div>
          <b>{{ $t('airmic.dict.key') }}</b>
          <small>{{ $t(view.capturing ? 'airmic.dict.keyWhich' : view.hold ? 'airmic.dict.keyHold' : 'airmic.dict.keyToggle') }}</small>
        </div>
        <button class="btn sm" :title="$t('airmic.dict.keyChange')" @click="tell(command('capture_dictation_key', { on: !view.capturing }))">
          {{ view.capturing ? $t('airmic.dict.keyPress') : view.keyName }}
        </button>
        <div class="seg" role="radiogroup" :aria-label="$t('airmic.dict.key')">
          <button role="radio" :aria-checked="view.hold" :class="{ on: view.hold }" @click="tell(command('set_dictation', { hold: true }))">{{ $t('airmic.dict.hold') }}</button>
          <button role="radio" :aria-checked="!view.hold" :class="{ on: !view.hold }" @click="tell(command('set_dictation', { hold: false }))">{{ $t('airmic.dict.toggle') }}</button>
        </div>
      </div>
      <div class="row">
        <AmIcon name="chip" />
        <div><b>{{ $t('airmic.dict.runOn') }}</b><small>{{ runNote }}</small></div>
        <div class="seg" role="radiogroup" :aria-label="$t('airmic.dict.runOn')">
          <button
            v-for="choice in RUN_ON"
            :key="choice"
            role="radio"
            :aria-checked="chosen === choice"
            :class="{ on: chosen === choice }"
            :disabled="gpuDownload || phase === 'none' || phase === 'download' || (choice === 'gpu' && !view.gpuName)"
            :title="choice === 'gpu' && !view.gpuName ? $t('airmic.dict.noGpu') : ''"
            @click="choose(choice)"
          >{{ $t(`airmic.dict.${choice}`) }}</button>
        </div>
      </div>
      <div v-if="gpuDownload" class="row">
        <AmIcon name="dl" />
        <div><b>{{ $t('airmic.dict.gpuLoading') }}</b><small>{{ $t('airmic.dict.gpuPercent', { percent }) }}</small></div>
        <button class="btn sm" @click="tell(command('cancel_dictation_download'))">{{ $t('airmic.dict.cancel') }}</button>
      </div>
      <div v-else-if="askGpu" class="row">
        <AmIcon name="dl" />
        <div><b>{{ $t('airmic.dict.gpuAsk') }}</b><small>{{ $t('airmic.dict.gpuAskNote') }}</small></div>
        <button class="btn sm" @click="askGpu = false">{{ $t('airmic.dict.notNow') }}</button>
        <button class="btn sm p" @click="download(true)">{{ $t('airmic.dict.gpuGet') }}</button>
      </div>
    </div>
  </div>
</template>
