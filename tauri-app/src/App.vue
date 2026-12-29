<script setup lang="ts">
// AirMic's window: the microphone, dictation and settings, one page each.
import { ref, computed, onMounted, watch } from 'vue';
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
import AmIcon from './features/airmic/AmIcon.vue';
import MicPage from './features/airmic/MicPage.vue';
import DictationPage from './features/airmic/DictationPage.vue';
import PhonePage from './features/airmic/PhonePage.vue';
import SmallMic from './features/airmic/SmallMic.vue';
import SettingsPage from './features/airmic/SettingsPage.vue';
import { DICTATION_TONE, MIC_TONE, PHONE_TONE, dictationPhase, type MicPhase } from './features/airmic/phase';
import { useDictation } from './features/airmic/useDictation';
import { usePhone } from './features/airmic/usePhone';
import { useFullScreen } from './features/airmic/useFullScreen';
import './features/airmic/airmic.css';
import UdpWarningDialog from './features/connection/components/UdpWarningDialog.vue';

applyPlatformClasses();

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

/** A small window for a corner of the screen, above every other window. */
const small = ref(false);
const { full, setFull } = useFullScreen({ allowed: () => !small.value });
function setSmall(on: boolean) {
  small.value = on;
  // The large size is the one in tauri.conf.json.
  const size = on ? { width: 316, height: 84 } : { width: 860, height: 580 };
  command('size_window', { ...size, small: on, pinned: false }).catch((e) => {
    small.value = !on;
    console.error('The window was not sized:', e);
  });
}

const startDrag = async (e: MouseEvent) => {
  if (e.button !== 0 || full.value) return;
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

// A question does not fit into the small window.
watch(
  () => win.showCloseConfirm.value || audio.showUdpWarning.value || server.showErrorDialog.value,
  (asked) => { if (asked && small.value) setSmall(false); },
);

const appVersion = __APP_VERSION__;

type Page = 'mic' | 'dictation' | 'phone' | 'settings';
const page = ref<Page>('mic');
const phase = computed<MicPhase>(() => {
  const state = server.serverState.value;
  if (state !== 'idle' && !audio.outputReady.value) return 'blocked';
  if (state === 'streaming') return 'live';
  if (state === 'connecting') return 'waiting';
  return state === 'starting' ? 'starting' : 'off';
});
const { view: dictation, percent } = useDictation();
const phone = usePhone(() => server.serverState.value === 'streaming');
const phoneWindow = ref(false);
void track(onEvent('phone-window', (open) => { phoneWindow.value = open; }));
// Nothing left to show there.
watch(phone.phase, (now, before) => {
  if (before === 'live' && now === 'off' && phoneWindow.value) void command('close_phone_window');
});
// A blocked virtual cable does not matter to dictation: it hears the phone directly.
const dictPhase = computed(() =>
  dictationPhase(dictation.value, server.serverState.value === 'streaming', audio.isMuted.value),
);
</script>

<template>
  <div ref="rootRef" class="airmic relative w-full h-screen overflow-hidden overscroll-none origin-center" :class="{ full }">
    <SmallMic v-if="small" :audio="audio" :server="server" :phase="phase" @grow="setSmall(false)" />
    <div v-else class="shell">
      <aside :class="{ mac: isMacOS }" @mousedown="startDrag">
        <div class="brand"><span class="logo"><AmIcon name="mic" /></span>AirMic <small>{{ appVersion }}</small></div>
        <button class="nav" :class="{ on: page === 'mic' }" :aria-current="page === 'mic'" @click="page = 'mic'">
          <AmIcon name="mic" />
          <span><b>{{ $t('airmic.nav.mic') }}</b><small><i class="d" :class="MIC_TONE[phase]" />{{ $t(`airmic.nav.${phase}`) }}</small></span>
        </button>
        <button class="nav" :class="{ on: page === 'dictation' }" :aria-current="page === 'dictation'" @click="page = 'dictation'">
          <AmIcon name="type" />
          <span><b>{{ $t('airmic.nav.dictation') }}</b><small><i class="d" :class="DICTATION_TONE[dictPhase]" />{{ $t(`airmic.dict.nav.${dictPhase}`, { percent }) }}</small></span>
        </button>
        <button class="nav" :class="{ on: page === 'phone' }" :aria-current="page === 'phone'" @click="page = 'phone'">
          <AmIcon name="phone" />
          <span><b>{{ $t('airmic.nav.phone') }}</b><small><i class="d" :class="phone.phase.value === 'off' ? '' : PHONE_TONE[phone.phase.value]" />{{ $t(`airmic.phone.nav.${phone.phase.value}`) }}</small></span>
        </button>
        <div class="sp" />
        <button class="nav" :class="{ on: page === 'settings' }" :aria-current="page === 'settings'" @click="page = 'settings'">
          <AmIcon name="gear" /><span><b>{{ $t('airmic.nav.settings') }}</b></span>
        </button>
      </aside>
      <section>
        <div class="strip" @mousedown="startDrag" />
        <div v-if="!isMacOS" class="ctl">
          <button v-if="!full" :aria-label="$t('airmic.small')" :title="$t('airmic.small')" @click="setSmall(true)"><AmIcon name="small" /></button>
          <button :aria-label="$t(full ? 'airmic.leaveFull' : 'airmic.full')" :title="`${$t(full ? 'airmic.leaveFull' : 'airmic.full')} (F11)`" @click="setFull(!full)"><AmIcon :name="full ? 'unfull' : 'full'" /></button>
          <button :aria-label="$t('airmic.minimize')" @click="win.minimizeWindow()"><AmIcon name="min" /></button>
          <button class="x" :aria-label="$t('airmic.close')" @click="win.requestClose()"><AmIcon name="x" /></button>
        </div>
        <MicPage v-if="page === 'mic'" :audio="audio" :server="server" :phase="phase" />
        <DictationPage
          v-else-if="page === 'dictation' && dictation"
          :view="dictation"
          :phase="dictPhase"
          :percent="percent"
          :level="audio.audioLevel.value"
          @go-mic="page = 'mic'"
        />
        <PhonePage v-else-if="page === 'phone'" :phone="phone" :own-window="phoneWindow" />
        <SettingsPage v-else />
      </section>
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
