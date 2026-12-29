<script setup lang="ts">
// The phone's screen in a black window of its own; it turns with the phone, can be pinned
// above the others, and has a small size to keep in a corner.
import { ref } from 'vue';
import { appWindow, command } from '@/platform';
import { useTheme } from '@/features/theme/composables/useTheme';
import AmIcon from './AmIcon.vue';
import PhoneScreen from './PhoneScreen.vue';
import { isPinned, keepPinned, tellPhone, usePhone, WINDOW_BAR, WINDOW_NAVS } from './usePhone';
import { useFullScreen } from './useFullScreen';
import './airmic.css';

useTheme();
const { status, mouse, keys } = usePhone(() => true);

const SMALL = 300;
const small = ref(false);
const pinned = ref(isPinned());
const bars = () => WINDOW_BAR + (mouse.value ? WINDOW_NAVS : 0);
let picture = { width: 9, height: 20 };
/** The large window's picture: its long side, kept while the window is small. */
let long = 720;

function size() {
  const scale = (small.value ? SMALL : long) / Math.max(picture.width, picture.height);
  command('size_window', {
    width: Math.round(picture.width * scale),
    height: Math.round(picture.height * scale) + (small.value ? 0 : bars()),
    small: small.value,
    pinned: pinned.value,
  }).catch((e) => console.error('The window was not sized:', e));
}
function onSize(width: number, height: number) {
  const before = picture;
  picture = { width, height };
  if (seen && before.width > before.height !== width > height) {
    if (full.value) turned = !turned;
    else {
      if (!small.value) keepLong();
      size();
    }
  }
  seen = true;
}
let seen = false;
const keepLong = () => { long = Math.max(window.innerWidth, window.innerHeight - bars()); };

/** Turned while it filled the screen, so the window to return to has the other shape. */
let turned = false;
const { full, setFull } = useFullScreen({
  allowed: () => !small.value,
  before(on) {
    if (on) { keepLong(); turned = false; }
  },
  after(on) {
    // Pinned as well, it would hide every program the user switches to.
    void command('pin_phone_window', { pinned: pinned.value && !on });
    if (!on && turned) size();
  },
});

function setSmall(on: boolean) {
  if (on) keepLong();
  small.value = on;
  size();
}
function togglePin() {
  pinned.value = !pinned.value;
  keepPinned(pinned.value);
  void command('pin_phone_window', { pinned: pinned.value });
}

// Small, the whole picture moves the window; a double click makes it large again.
let from: { x: number; y: number } | null = null;
const onDown = (e: PointerEvent) => { from = e.button === 0 ? { x: e.clientX, y: e.clientY } : null; };
function onMove(e: PointerEvent) {
  if (!from || Math.hypot(e.clientX - from.x, e.clientY - from.y) < 4) return;
  from = null;
  void appWindow.startDragging();
}
</script>

<template>
  <div class="airmic phone-window" :class="{ small, full }">
    <header v-if="!small" @mousedown.prevent>
      <span v-if="!full" @mousedown.left="appWindow.startDragging()" @dblclick="setFull(true)">{{ $t('airmic.phone.title') }}</span>
      <button v-if="!full" :class="{ on: pinned }" :aria-pressed="pinned" :aria-label="$t('airmic.phone.pin')" :title="$t(pinned ? 'airmic.phone.unpin' : 'airmic.phone.pin')" @click="togglePin"><AmIcon name="pin" /></button>
      <button v-if="!full" :aria-label="$t('airmic.phone.small')" :title="$t('airmic.phone.small')" @click="setSmall(true)"><AmIcon name="small" /></button>
      <button :aria-label="$t(full ? 'airmic.leaveFull' : 'airmic.full')" :title="`${$t(full ? 'airmic.leaveFull' : 'airmic.full')} (F11)`" @click="setFull(!full)"><AmIcon :name="full ? 'unfull' : 'full'" /></button>
      <button :aria-label="$t('airmic.minimize')" :title="$t('airmic.minimize')" @click="appWindow.minimize()"><AmIcon name="min" /></button>
      <button class="x" :aria-label="$t('airmic.close')" :title="$t('airmic.close')" @click="command('close_phone_window')"><AmIcon name="x" /></button>
    </header>
    <PhoneScreen :mouse="mouse && !small" :keys="keys && !small" own :covered="status?.dark === 2" @size="onSize" />
    <div v-if="small" class="float" @pointerdown="onDown" @pointermove="onMove" @pointerup="from = null" @dblclick="setSmall(false)">
      <button :aria-label="$t('airmic.phone.large')" :title="$t('airmic.phone.large')" @pointerdown.stop @dblclick.stop @click="setSmall(false)"><AmIcon name="grow" /></button>
      <button :aria-label="$t('airmic.close')" :title="$t('airmic.close')" @pointerdown.stop @dblclick.stop @click="command('close_phone_window')"><AmIcon name="x" /></button>
    </div>
    <div v-if="mouse && !small" class="navs" @mousedown.prevent>
      <button v-for="key in (['back', 'home', 'recents'] as const)" :key="key" :aria-label="$t(`airmic.phone.${key}`)" :title="$t(`airmic.phone.${key}`)" @click="tellPhone({ action: key })">
        <AmIcon :name="key" />
      </button>
      <button :aria-pressed="!!status?.landscape" :aria-label="$t(status?.landscape ? 'airmic.phone.upright' : 'airmic.phone.landscape')" :title="$t(status?.landscape ? 'airmic.phone.upright' : 'airmic.phone.landscape')" @click="tellPhone({ action: 'landscape', value: status?.landscape ? 0 : 1 })">
        <AmIcon name="turn" />
      </button>
    </div>
  </div>
</template>
