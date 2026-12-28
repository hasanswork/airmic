<script setup lang="ts">
// The phone's screen in a window of its own; it turns with the phone.
import { appWindow } from '@/platform';
import { useTheme } from '@/features/theme/composables/useTheme';
import AmIcon from './AmIcon.vue';
import PhoneScreen from './PhoneScreen.vue';
import { tellPhone, usePhone } from './usePhone';
import './airmic.css';

useTheme();
const { status, mouse } = usePhone(() => true);

let sideways: boolean | null = null;
function onSize(width: number, height: number) {
  const now = width > height;
  if (sideways !== null && sideways !== now) {
    const bar = mouse.value ? 40 : 0;
    void appWindow.setSize(window.innerHeight - bar, window.innerWidth + bar);
  }
  sideways = now;
}
</script>

<template>
  <div class="airmic phone-window">
    <PhoneScreen :mouse="mouse" :covered="status?.dark === 2" @size="onSize" />
    <div v-if="mouse" class="navs">
      <button v-for="key in (['back', 'home', 'recents'] as const)" :key="key" :aria-label="$t(`airmic.phone.${key}`)" :title="$t(`airmic.phone.${key}`)" @click="tellPhone({ action: key })">
        <AmIcon :name="key" />
      </button>
      <button :aria-pressed="!!status?.landscape" :aria-label="$t(status?.landscape ? 'airmic.phone.upright' : 'airmic.phone.landscape')" :title="$t(status?.landscape ? 'airmic.phone.upright' : 'airmic.phone.landscape')" @click="tellPhone({ action: 'landscape', value: status?.landscape ? 0 : 1 })">
        <AmIcon name="turn" />
      </button>
    </div>
  </div>
</template>
