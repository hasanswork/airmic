<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { command } from '@/platform';
import AmIcon from './AmIcon.vue';
import AmSwitch from './AmSwitch.vue';
import PhoneScreen from './PhoneScreen.vue';
import { PHONE_TONE } from './phase';
import { isPinned, tellPhone, WINDOW_BAR, WINDOW_NAVS, type Phone, type PhonePress } from './usePhone';

const props = defineProps<{ phone: Phone; ownWindow: boolean }>();
const { t } = useI18n();
const { status, phase, mouse, keys, mouseWanted } = props.phone;

const ready = computed(() => !!status.value);
const size = ref({ width: 9, height: 20 });
const wide = computed(() => phase.value === 'live' && !props.ownWindow && size.value.width > size.value.height);
const problem = computed(() => (phase.value === 'off' && status.value?.note ? t(`airmic.phone.note.${status.value.note}`) : ''));

// While the slider moves it leads; the phone's own steps would pull it back.
const volume = ref(0);
let heldUntil = 0;
watch(() => status.value?.volume, (now) => {
  if (now !== undefined && Date.now() > heldUntil) volume.value = now;
}, { immediate: true });
let settle = 0;
function setVolume(e: Event) {
  volume.value = Number((e.target as HTMLInputElement).value);
  heldUntil = Date.now() + 900;
  tellPhone({ action: 'volume', value: volume.value });
  window.clearTimeout(settle);
  settle = window.setTimeout(() => { if (status.value) volume.value = status.value.volume; }, 1000);
}
// One notch of the wheel is one step; a touchpad's many small moves add up to one.
let turned = 0;
function onVolumeWheel(e: WheelEvent) {
  if (!ready.value || !e.deltaY) return;
  if (Math.sign(e.deltaY) !== Math.sign(turned)) turned = 0;
  turned += e.deltaMode === 0 ? e.deltaY : Math.sign(e.deltaY) * 50;
  if (Math.abs(turned) < 50) return;
  const steps = Math.max(1, Math.round(Math.abs(turned) / 100));
  turned = 0;
  heldUntil = 0;
  window.clearTimeout(settle);
  for (let i = 0; i < steps; i++) tellPhone({ action: 'volume_step', value: e.deltaY < 0 ? 1 : -1 });
}
const press = (action: PhonePress) => tellPhone({ action });
const songs = ['previous', 'play', 'next'] as const;
const songIcon = (key: (typeof songs)[number]) => (key === 'play' && status.value?.playing ? 'pause' : key);
const wantMouse = computed({ get: () => mouseWanted.value, set: (on) => props.phone.wantMouse(on) });

function toggleWindow() {
  if (props.ownWindow) {
    void command('close_phone_window');
    return;
  }
  const { width, height } = size.value;
  const long = 720;
  const scale = long / Math.max(width, height);
  command('open_phone_window', {
    title: t('airmic.phone.title'),
    width: Math.round(width * scale),
    pinned: isPinned(),
    height: Math.round(height * scale) + WINDOW_BAR + (mouse.value ? WINDOW_NAVS : 0),
  }).catch((e) => console.error('The window did not open:', e));
}
</script>

<template>
  <div class="ph" :class="{ wide }">
    <div class="pic" :style="{ '--shape': `${size.width}/${size.height}` }">
      <PhoneScreen v-if="phase === 'live' && !ownWindow" :mouse="mouse" :keys="keys" :covered="status?.dark === 2" @size="(width, height) => (size = { width, height })" />
      <div v-else class="empty">
        <template v-if="phase === 'live'">
          <AmIcon name="out" /><span>{{ $t('airmic.phone.elsewhere') }}</span>
          <button class="btn" @click="toggleWindow">{{ $t('airmic.phone.bringBack') }}</button>
        </template>
        <template v-else-if="phase === 'ask'">
          <AmIcon name="loop" /><span>{{ $t('airmic.phone.askHint') }}</span>
          <button class="btn" @click="phone.stop()">{{ $t('airmic.phone.cancel') }}</button>
        </template>
        <template v-else-if="phase === 'off'">
          <AmIcon name="phone" />
          <button class="btn p" @click="phone.show()">{{ $t('airmic.phone.show') }}</button>
          <span v-if="problem" class="oops" role="status">{{ problem }}</span>
        </template>
        <template v-else>
          <AmIcon name="phone" /><span>{{ $t(`airmic.phone.${phase}Hint`) }}</span>
        </template>
      </div>
    </div>

    <div class="side">
      <div>
        <span class="state" :class="PHONE_TONE[phase] || 'n'"><i class="d" :class="PHONE_TONE[phase]" />{{ $t(`airmic.phone.state.${phase}`) }}</span>
        <h3>{{ $t(`airmic.phone.head.${phase}`) }}</h3>
      </div>
      <div class="two" :class="{ asleep: !ready }">
        <div class="k vol" @wheel.prevent="onVolumeWheel">
          <small>{{ $t(status?.sound ? 'airmic.phone.volumeHere' : 'airmic.phone.volume') }}</small>
          <div class="vline">
            <button
              class="ib" :disabled="!ready" :aria-pressed="ready && !status?.volume" :aria-label="$t('airmic.phone.mute')"
              :title="$t('airmic.phone.mute')" @click="tellPhone({ action: 'mute', value: status?.volume ? 1 : 0 })"
            >
              <AmIcon :name="volume ? 'spk' : 'spkoff'" />
            </button>
            <input
              type="range" min="0" max="100" :value="volume" :style="{ '--p': `${volume}%` }" :disabled="!ready"
              :aria-label="$t('airmic.phone.volume')" @input="setVolume"
            />
            <output>{{ ready ? `${volume}%` : '–' }}</output>
          </div>
        </div>
        <div class="media">
          <button
            v-for="key in songs" :key="key" :disabled="!ready" :aria-label="$t(`airmic.phone.${key}`)"
            :title="$t(`airmic.phone.${key}`)" @click="press(key)"
          >
            <AmIcon :name="songIcon(key)" />
          </button>
        </div>
      </div>
      <template v-if="phase === 'live'">
        <div class="list">
          <div class="row">
            <AmIcon name="mouse" />
            <div>
              <b>{{ $t('airmic.phone.mouse') }}</b>
              <small v-if="mouseWanted && !status?.mouse" class="todo">{{ $t('airmic.phone.mouseSetup') }}</small>
              <small v-else>{{ $t(mouse && !keys ? 'airmic.phone.noKeys' : 'airmic.phone.mouseHint') }}</small>
            </div>
            <AmSwitch v-model="wantMouse" :label="$t('airmic.phone.mouse')" />
          </div>
          <div v-if="status?.dark !== 2" class="row">
            <AmIcon name="phone" />
            <div>
              <b>{{ $t(status?.dark ? 'airmic.phone.dimmed' : 'airmic.phone.lit') }}</b>
              <small v-if="status?.dark">{{ $t('airmic.phone.dimmedHint') }}</small>
              <small v-else class="todo">{{ $t('airmic.phone.litHint') }}</small>
            </div>
            <button v-if="!status?.mouse" class="btn sm" @click="press('mouse_setup')">{{ $t('airmic.phone.setUp') }}</button>
          </div>
        </div>
        <div v-if="mouse" class="navs">
          <button v-for="key in (['back', 'home', 'recents'] as const)" :key="key" :aria-label="$t(`airmic.phone.${key}`)" :title="$t(`airmic.phone.${key}`)" @click="press(key)">
            <AmIcon :name="key" />
          </button>
        </div>
        <div class="foot">
          <button class="btn" :aria-pressed="!!status?.landscape" @click="tellPhone({ action: 'landscape', value: status?.landscape ? 0 : 1 })"><AmIcon name="turn" />{{ $t(status?.landscape ? 'airmic.phone.upright' : 'airmic.phone.landscape') }}</button>
          <button class="btn" @click="toggleWindow"><AmIcon name="out" />{{ $t(ownWindow ? 'airmic.phone.backHere' : 'airmic.phone.ownWindow') }}</button>
          <button class="btn" @click="phone.stop()">{{ $t('airmic.phone.stop') }}</button>
        </div>
      </template>
    </div>
  </div>
</template>
