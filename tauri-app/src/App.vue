<script setup lang="ts">
// AirMic main window: one status, one button, three controls.
import { ref, computed, onMounted, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import {
  Power, Settings, Minus, X, Music, Headphones, MonitorSpeaker, Mic, MicOff, Loader2, Wrench,
} from '@lucide/vue';

import { appWindow, command, onEvent } from '@/platform';
import { useListeners } from '@/shared/lib/listeners';
import { useServer } from './features/connection/composables/useServer';
import { useAudio } from './features/audio/composables/useAudio';
import { useTheme, saveUiPrefs } from './features/theme/composables/useTheme';
import { useWindow } from './features/window/composables/useWindow';
import { useTray } from './features/tray/useTray';
import { useWindowEffects } from './features/window/composables/useWindowEffects';
import { useWindowTransition } from './features/window/composables/useWindowTransition';
import { applyPlatformClasses, isMacOS } from './shared/lib/os';

import ConnectionErrorDialog from './features/connection/components/ConnectionErrorDialog.vue';
import CloseConfirmDialog from './features/window/components/CloseConfirmDialog.vue';
import UdpWarningDialog from './features/connection/components/UdpWarningDialog.vue';

applyPlatformClasses();

const { t } = useI18n();
const audio = useAudio();
const server = useServer({ audioLevel: audio.audioLevel, isMuted: audio.isMuted });
const theme = useTheme();
onMounted(() => saveUiPrefs());

// AirMic follows the system's light or dark setting.
watch(theme.themeMode, (mode) => { if (mode !== 'system') theme.themeMode.value = 'system'; }, { immediate: true });

// Wi-Fi only, listening on every network, so moving to another network needs no change here.
watch(
  () => server.connectionMode.value,
  (mode) => { if (mode !== 'wifi') server.connectionMode.value = 'wifi'; },
  { immediate: true },
);
watch(
  () => server.isAutoBind.value,
  (auto) => { if (!auto) server.applyIpSelection('', true); },
  { immediate: true, flush: 'sync' },
);

const startDrag = async (e: MouseEvent) => {
  if (e.button !== 0) return;
  const target = e.target as HTMLElement;
  if (target.closest('button, a, input, select, textarea, [role="button"]')) return;
  try {
    await command('start_window_drag');
  } catch {
    try {
      await appWindow.startDragging();
    } catch (err) {
      console.error('Drag failed:', err);
    }
  }
};

const openSettings = async () => {
  try {
    await command('open_settings_window', { title: t('airmic.settings') });
  } catch (e) {
    console.error('open_settings_window failed:', e);
  }
};
const track = useListeners();
onMounted(() => {
  void track(onEvent('output-device-changed', (payload) => {
    server.outputDevice.value = payload;
  }));
});

const windowEffects = useWindowEffects({
  blur: computed(() => false),
  shadowRadius: computed(() => 16),
});
const rootRef = ref<HTMLElement | null>(null);
const transition = useWindowTransition(rootRef, { suspendEffects: windowEffects.suspend });
const win = useWindow({ exit: transition.exit, enter: transition.enter, prepare: windowEffects.apply });

const toggleStreaming = () => server.toggleStreaming();

const streamingRef = computed(() => server.isStreaming(server.serverState.value));
const visibilityRef = computed(() => !win.isHidden.value);
useTray(
  {
    onShow: async () => {
      if (win.isHidden.value || await appWindow.isMinimized()) {
        await win.showMainWindow();
      } else {
        await win.hideMainWindow();
      }
    },
    onToggleStream: () => toggleStreaming(),
    onExit: () => win.exitApp(),
    // AirMic has no terminal modes; the tray no longer offers them.
    onSwitchCli: () => {},
    onSwitchTui: () => {},
  },
  visibilityRef,
  streamingRef,
);

onMounted(() => void win.launch());

const appVersion = __APP_VERSION__;

// ---- What the screen says ----
type Phase = 'off' | 'starting' | 'waiting' | 'live' | 'blocked';
const phase = computed<Phase>(() => {
  const st = server.serverState.value;
  if (st !== 'idle' && !audio.outputReady.value) return 'blocked';
  if (st === 'streaming') return 'live';
  if (st === 'connecting') return 'waiting';
  if (st === 'starting') return 'starting';
  return 'off';
});
const headline = computed(() => t(`airmic.head.${phase.value}`));
const subline = computed(() => {
  if (phase.value === 'waiting') {
    return t('airmic.sub.waiting', { ip: server.displayIp.value, port: server.serverPort.value });
  }
  if (phase.value === 'live' && audio.isMuted.value) return t('airmic.sub.muted');
  return t(`airmic.sub.${phase.value}`);
});
const isOn = computed(() => server.serverState.value !== 'idle');
const toneClass = computed(() => ({
  off: 'tone-off',
  starting: 'tone-wait',
  waiting: 'tone-wait',
  live: 'tone-live',
  blocked: 'tone-bad',
}[phase.value]));

// ---- Level meter ----
const BARS = 32;
const litBars = computed(() => {
  if (phase.value !== 'live' || audio.isMuted.value) return 0;
  const level = Math.max(0, Math.min(100, Number(audio.audioLevel.value) || 0));
  return Math.round((level / 100) * BARS);
});

// ---- Controls ----
const micChoices = [
  { key: 'music', headset: false, icon: Music },
  { key: 'headphone', headset: true, icon: Headphones },
] as const;
// The phone reports its microphone once connected; until then the choice is off.
const micReady = computed(() => phase.value === 'live' && audio.headsetMic.value !== null);
const live = computed(() => server.serverState.value === 'streaming');
const playbackHint = computed(() => {
  const playback = audio.playback.value;
  if (playback.error) return playback.error;
  if (playback.device) return t('airmic.pcSound.sending', { device: playback.device });
  return t('airmic.pcSound.hint');
});
</script>

<template>
  <div ref="rootRef" class="airmic relative w-full h-screen overflow-hidden overscroll-none text-foreground bg-transparent origin-center" :class="toneClass">
    <div data-blur-region class="absolute inset-0 -z-10 rounded-2xl bg-surface-container" />

    <div class="absolute inset-0 flex flex-col">
      <!-- Title bar -->
      <header class="h-14 shrink-0 flex items-center justify-between pl-5 pr-3 cursor-grab active:cursor-grabbing" @mousedown="startDrag">
        <div class="flex items-center gap-2.5 pointer-events-none select-none">
          <div v-if="isMacOS" class="macos-titlebar-spacer mr-1 shrink-0" />
          <svg viewBox="0 0 32 32" class="w-7 h-7" aria-hidden="true">
            <rect width="32" height="32" rx="9" class="fill-primary" />
            <rect x="12.5" y="6.5" width="7" height="12" rx="3.5" class="fill-on-primary" />
            <path d="M9 15.5a7 7 0 0 0 14 0M16 22.5v3" fill="none" stroke-width="2" stroke-linecap="round" class="stroke-on-primary" />
          </svg>
          <span class="text-base font-extrabold tracking-tight">AirMic</span>
          <span class="text-[11px] text-on-surface-variant font-medium mt-0.5">{{ appVersion }}</span>
        </div>
        <div class="flex items-center gap-1">
          <button class="bar-btn" :title="$t('airmic.settings')" :aria-label="$t('airmic.settings')" @click="openSettings">
            <Settings class="w-4 h-4" />
          </button>
          <template v-if="!isMacOS">
            <button class="bar-btn" :aria-label="$t('airmic.minimize')" @click="win.minimizeWindow()">
              <Minus class="w-4 h-4" />
            </button>
            <button class="bar-btn bar-btn-close" :aria-label="$t('airmic.close')" @click="win.requestClose()">
              <X class="w-4 h-4" />
            </button>
          </template>
        </div>
      </header>

      <!-- Status and the one main button -->
      <main class="flex-1 min-h-0 flex flex-col items-center justify-center gap-5 px-8">
        <div class="status-pill">
          <span class="status-dot" />
          <span>{{ $t(`airmic.state.${phase}`) }}</span>
        </div>

        <div class="text-center">
          <h1 class="text-[28px] leading-tight font-extrabold tracking-tight">{{ headline }}</h1>
          <p class="mt-1.5 text-sm text-on-surface-variant max-w-[460px] mx-auto">{{ subline }}</p>
        </div>

        <button
          v-if="phase === 'blocked'"
          class="h-10 px-5 rounded-full bg-error text-white text-sm font-bold flex items-center gap-2 transition-opacity hover:opacity-90 disabled:opacity-60"
          :disabled="audio.repairing.value"
          @click="audio.repairAudio()"
        >
          <Wrench class="w-4 h-4" />
          {{ audio.repairing.value ? $t('airmic.fixing') : $t('airmic.fixNow') }}
        </button>

        <button
          class="power"
          :class="{ 'power-on': isOn }"
          :aria-pressed="isOn"
          :title="isOn ? $t('airmic.stop') : $t('airmic.start')"
          @click="toggleStreaming"
        >
          <Loader2 v-if="phase === 'starting'" class="w-9 h-9 animate-spin" stroke-width="2.25" />
          <Power v-else class="w-9 h-9" stroke-width="2.25" />
        </button>
        <div class="text-xs font-bold uppercase tracking-widest text-on-surface-variant -mt-2">
          {{ isOn ? $t('airmic.stop') : $t('airmic.start') }}
        </div>

        <!-- Voice level -->
        <div class="meter" :class="{ 'meter-idle': phase !== 'live' }" role="img" :aria-label="$t('airmic.level')">
          <span v-for="i in BARS" :key="i" class="meter-bar" :class="{ lit: i <= litBars }" />
        </div>
      </main>

      <!-- Controls -->
      <footer class="shrink-0 grid grid-cols-[1.5fr_1fr_1fr] gap-3 p-4 pt-0">
        <div class="tile">
          <div class="tile-label">{{ $t('airmic.mic.label') }}</div>
          <div
            role="radiogroup"
            :aria-label="$t('airmic.mic.label')"
            class="seg"
            :class="{ 'opacity-50': !micReady }"
            :title="micReady ? '' : $t('airmic.mic.unavailable')"
          >
            <button
              v-for="choice in micChoices"
              :key="choice.key"
              role="radio"
              :aria-checked="audio.headsetMic.value === choice.headset"
              :disabled="!micReady"
              class="seg-btn"
              :class="{ 'seg-on': audio.headsetMic.value === choice.headset }"
              :title="$t(`airmic.mic.${choice.key}Hint`)"
              @click="audio.setHeadsetMic(choice.headset)"
            >
              <component :is="choice.icon" class="w-4 h-4 shrink-0" />
              <span>{{ $t(`airmic.mic.${choice.key}`) }}</span>
            </button>
          </div>
        </div>

        <div class="tile">
          <div class="tile-label">{{ $t('airmic.pcSound.label') }}</div>
          <button
            class="toggle"
            :class="{ 'toggle-on': audio.playback.value.enabled, 'toggle-bad': !!audio.playback.value.error }"
            :disabled="!live"
            :aria-pressed="audio.playback.value.enabled"
            :title="playbackHint"
            @click="audio.togglePlayback()"
          >
            <MonitorSpeaker class="w-4 h-4 shrink-0" />
            <span>{{ audio.playback.value.error ? $t('airmic.pcSound.error') : (audio.playback.value.enabled ? $t('airmic.on') : $t('airmic.off')) }}</span>
          </button>
        </div>

        <div class="tile">
          <div class="tile-label">{{ $t('airmic.mute.label') }}</div>
          <button
            class="toggle"
            :class="{ 'toggle-bad': audio.isMuted.value }"
            :aria-pressed="audio.isMuted.value"
            @click="audio.toggleMute()"
          >
            <MicOff v-if="audio.isMuted.value" class="w-4 h-4 shrink-0" />
            <Mic v-else class="w-4 h-4 shrink-0" />
            <span>{{ audio.isMuted.value ? $t('airmic.mute.muted') : $t('airmic.mute.live') }}</span>
          </button>
        </div>
      </footer>
    </div>

    <UdpWarningDialog
      :show="audio.showUdpWarning.value"
      :port="Number(server.serverPort.value) + 1"
      @close="audio.showUdpWarning.value = false"
    />
    <CloseConfirmDialog v-model:show="win.showCloseConfirm.value" @select="win.handleCloseSelect" />
    <ConnectionErrorDialog
      :show="server.showErrorDialog.value"
      :details="server.errorDetails.value"
      @dismiss="server.showErrorDialog.value = false"
      @retry="server.showErrorDialog.value = false; toggleStreaming()"
    />
  </div>
</template>

<style scoped>
.airmic { --tone: var(--color-on-surface-variant); }
.tone-live { --tone: #10b981; }
.tone-wait { --tone: #f59e0b; }
.tone-bad { --tone: var(--color-error); }

.bar-btn {
  width: 2rem; height: 2rem; border-radius: 9999px;
  display: flex; align-items: center; justify-content: center;
  color: var(--color-on-surface-variant);
  transition: background-color .15s, color .15s;
}
.bar-btn:hover { background: color-mix(in srgb, var(--color-on-surface-variant) 14%, transparent); color: var(--color-foreground); }
.bar-btn-close:hover { background: color-mix(in srgb, var(--color-error) 18%, transparent); color: var(--color-error); }

.status-pill {
  display: inline-flex; align-items: center; gap: .5rem;
  height: 1.75rem; padding: 0 .75rem; border-radius: 9999px;
  font-size: .6875rem; font-weight: 700; letter-spacing: .08em; text-transform: uppercase;
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 13%, transparent);
}
.status-dot { width: .5rem; height: .5rem; border-radius: 9999px; background: var(--tone); }
.tone-live .status-dot, .tone-wait .status-dot { animation: airmic-pulse 1.6s ease-in-out infinite; }

.power {
  width: 7rem; height: 7rem; border-radius: 9999px;
  display: flex; align-items: center; justify-content: center;
  color: var(--color-on-primary); background: var(--color-primary);
  box-shadow: 0 10px 30px -8px color-mix(in srgb, var(--color-primary) 60%, transparent);
  transition: transform .15s ease, box-shadow .2s ease, background-color .2s ease;
}
.power:hover { transform: scale(1.04); }
.power:active { transform: scale(.96); }
.power-on {
  color: var(--tone); background: color-mix(in srgb, var(--tone) 14%, transparent);
  box-shadow: 0 0 0 3px var(--tone), 0 0 36px -6px var(--tone);
}

.meter { display: flex; align-items: flex-end; gap: 3px; height: 1.5rem; transition: opacity .2s; }
.meter-idle { opacity: .35; }
.meter-bar {
  width: 6px; height: 100%; border-radius: 3px;
  background: color-mix(in srgb, var(--color-on-surface-variant) 22%, transparent);
  transform: scaleY(.3); transform-origin: bottom;
  transition: transform .08s linear, background-color .08s linear;
}
.meter-bar.lit { background: #10b981; transform: scaleY(1); }

.tile {
  border-radius: 1rem; padding: .75rem;
  background: color-mix(in srgb, var(--color-on-surface-variant) 8%, transparent);
  display: flex; flex-direction: column; gap: .5rem; min-width: 0;
}
.tile-label { font-size: .6875rem; font-weight: 700; letter-spacing: .06em; text-transform: uppercase; color: var(--color-on-surface-variant); }

.seg { display: flex; gap: .25rem; padding: .25rem; border-radius: 9999px; background: color-mix(in srgb, var(--color-on-surface-variant) 12%, transparent); }
.seg-btn, .toggle {
  height: 2.25rem; border-radius: 9999px;
  display: flex; align-items: center; justify-content: center; gap: .4rem;
  font-size: .8125rem; font-weight: 600; color: var(--color-on-surface-variant);
  transition: background-color .15s, color .15s;
}
.seg-btn { flex: 1; min-width: 0; }
.seg-btn:disabled, .toggle:disabled { cursor: not-allowed; }
.seg-btn:enabled:hover { color: var(--color-foreground); }
.seg-on, .seg-on:enabled:hover { background: var(--color-primary); color: var(--color-on-primary); }
.toggle { width: 100%; height: 2.75rem; background: color-mix(in srgb, var(--color-on-surface-variant) 12%, transparent); }
.toggle:disabled { opacity: .5; }
.toggle:enabled:hover { color: var(--color-foreground); }
.toggle-on, .toggle-on:enabled:hover { background: #059669; color: #fff; }
.toggle-bad, .toggle-bad:enabled:hover { background: color-mix(in srgb, var(--color-error) 18%, transparent); color: var(--color-error); }

button:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; }

@keyframes airmic-pulse { 0%, 100% { opacity: 1; } 50% { opacity: .35; } }
@media (prefers-reduced-motion: reduce) {
  .status-dot { animation: none !important; }
  .power, .meter-bar { transition: none; }
}
</style>
