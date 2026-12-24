<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { command, openUrl } from '@/platform';
import { useAppPrefs } from '@/features/settings/composables/useAppPrefs';
import { useAudioSettings } from '@/features/settings/composables/useAudioSettings';
import { useOutputDevices } from '@/features/settings/composables/useOutputDevices';
import AmIcon from './AmIcon.vue';
import AmSwitch from './AmSwitch.vue';

const version = __APP_VERSION__;
const { closeBehavior, startMinimized, autoStream, autostartEnabled, refreshAutostart, setAutostart } = useAppPrefs();
const { settings } = useAudioSettings();
const { audioDevices, isVirtualDeviceSelected, fetchDevices } = useOutputDevices();

const picking = ref(false);
const devicesRead = ref(false);
const isAuto = computed(() => !settings.audioDevice || settings.audioDevice === 'auto');
function pick(device: string) {
  settings.audioDevice = device;
  picking.value = false;
}

const copied = ref(false);
async function copyLog() {
  try {
    await navigator.clipboard.writeText(await command('get_log_content'));
    copied.value = true;
    setTimeout(() => { copied.value = false; }, 2000);
  } catch (e) {
    console.error('Copying the log failed:', e);
  }
}

onMounted(async () => {
  void refreshAutostart();
  await fetchDevices();
  devicesRead.value = true;
});
</script>

<template>
  <div class="body">
    <h3>{{ $t('airmic.nav.settings') }}</h3>
    <p class="sub">{{ $t('airmic.about.version', { version }) }}</p>

    <h4>{{ $t('airmic.general.startTitle') }}</h4>
    <div class="list">
      <div class="row"><div><b>{{ $t('airmic.general.startup') }}</b></div><AmSwitch :model-value="autostartEnabled" :label="$t('airmic.general.startup')" @update:model-value="setAutostart" /></div>
      <div class="row"><div><b>{{ $t('airmic.general.minimized') }}</b></div><AmSwitch v-model="startMinimized" :label="$t('airmic.general.minimized')" /></div>
      <div class="row"><div><b>{{ $t('airmic.general.autoStart') }}</b></div><AmSwitch v-model="autoStream" :label="$t('airmic.general.autoStart')" /></div>
      <div class="row">
        <div><b>{{ $t('airmic.general.onClose') }}</b></div>
        <div class="seg" role="radiogroup" :aria-label="$t('airmic.general.onClose')">
          <button role="radio" :aria-checked="closeBehavior === 'hide'" :class="{ on: closeBehavior === 'hide' }" @click="closeBehavior = 'hide'">{{ $t('airmic.general.keep') }}</button>
          <button role="radio" :aria-checked="closeBehavior === 'exit'" :class="{ on: closeBehavior === 'exit' }" @click="closeBehavior = 'exit'">{{ $t('airmic.general.quit') }}</button>
        </div>
      </div>
    </div>

    <h4>{{ $t('airmic.general.micTitle') }}</h4>
    <div class="list">
      <div class="row">
        <AmIcon name="spk" />
        <div>
          <b>{{ isAuto ? $t('airmic.general.auto') : settings.audioDevice }}</b>
          <small v-if="!devicesRead || isVirtualDeviceSelected">{{ $t('airmic.general.pickNote') }}</small>
          <small v-else style="color: var(--amber)">{{ $t('airmic.general.physical') }}</small>
        </div>
        <button class="btn sm" :aria-expanded="picking" @click="picking = !picking">{{ picking ? $t('airmic.general.done') : $t('airmic.general.change') }}</button>
      </div>
      <template v-if="picking">
        <button v-for="device in ['auto', ...audioDevices]" :key="device" class="row pick" @click="pick(device)">
          <AmIcon v-if="device === 'auto' ? isAuto : device === settings.audioDevice" name="ok" /><i v-else />
          <div>{{ device === 'auto' ? $t('airmic.general.auto') : device }}</div>
        </button>
      </template>
    </div>

    <h4>{{ $t('airmic.general.helpTitle') }}</h4>
    <div class="list">
      <div class="row">
        <div><b>{{ $t('airmic.general.log') }}</b><small>{{ $t('airmic.general.logNote') }}</small></div>
        <button class="btn sm" @click="copyLog"><AmIcon :name="copied ? 'ok' : 'copy'" />{{ copied ? $t('airmic.about.copied') : $t('airmic.about.copyLog') }}</button>
      </div>
      <div class="row">
        <div>
          <b>{{ $t('airmic.about.creditsTitle') }}</b><small>{{ $t('airmic.about.credits') }}</small>
        </div>
        <button class="link" @click="openUrl('https://github.com/MicYou-Dev/MicYou')">MicYou</button>
      </div>
    </div>
  </div>
</template>
