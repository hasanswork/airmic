<script setup lang="ts">
// AirMic settings: how it starts, what closing does, and where the voice goes.
import { onMounted } from 'vue';
import { AlertTriangle, CheckCircle2 } from '@lucide/vue';
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/shared/components/ui/select';
import MD3Switch from '@/shared/components/ui/switch/MD3Switch.vue';
import { useAppPrefs } from '../../composables/useAppPrefs';
import { useAudioSettings } from '../../composables/useAudioSettings';
import { useOutputDevices } from '../../composables/useOutputDevices';
import SettingRow from '../SettingRow.vue';

const {
  closeBehavior,
  startMinimized,
  autoStream,
  autostartEnabled,
  refreshAutostart,
  setAutostart,
} = useAppPrefs();
const { settings } = useAudioSettings();
const {
  audioDevices,
  isVirtualDeviceSelected,
  isExplicitPhysicalDevice,
  isAutoFallbackToPhysical,
  fetchDevices,
} = useOutputDevices();

onMounted(() => {
  void refreshAutostart();
  void fetchDevices();
});
</script>

<template>
  <div class="space-y-4 pb-12">
    <SettingRow :title="$t('airmic.general.startup')" :desc="$t('airmic.general.startupDesc')">
      <MD3Switch :model-value="autostartEnabled" @update:model-value="setAutostart" />
    </SettingRow>

    <SettingRow :title="$t('airmic.general.minimized')" :desc="$t('airmic.general.minimizedDesc')">
      <MD3Switch v-model="startMinimized" />
    </SettingRow>

    <SettingRow :title="$t('airmic.general.autoStart')" :desc="$t('airmic.general.autoStartDesc')">
      <MD3Switch v-model="autoStream" />
    </SettingRow>

    <SettingRow :title="$t('airmic.general.onClose')" :desc="$t('airmic.general.onCloseDesc')">
      <Select v-model="closeBehavior">
        <SelectTrigger class="w-[160px] bg-surface-container border-none shadow-none rounded-lg text-sm font-medium">
          <SelectValue :placeholder="$t('closeBehavior.ask')" />
        </SelectTrigger>
        <SelectContent class="border-surface-variant/20 rounded-lg bg-surface shadow-lg">
          <SelectGroup>
            <SelectItem value="ask">{{ $t('closeBehavior.ask') }}</SelectItem>
            <SelectItem value="hide">{{ $t('closeBehavior.hide') }}</SelectItem>
            <SelectItem value="exit">{{ $t('closeBehavior.exit') }}</SelectItem>
          </SelectGroup>
        </SelectContent>
      </Select>
    </SettingRow>

    <div class="bg-surface-bright rounded-2xl p-4 space-y-4 shadow-xs">
      <div>
        <h4 class="font-bold text-on-surface">{{ $t('airmic.general.output') }}</h4>
        <p class="text-xs text-on-surface-variant">{{ $t('airmic.general.outputDesc') }}</p>
      </div>
      <Select v-model="settings.audioDevice">
        <SelectTrigger class="w-full bg-surface-container border-none shadow-none rounded-xl h-12 px-4 font-medium text-sm">
          <SelectValue :placeholder="$t('settings.audioOutput.auto')" />
        </SelectTrigger>
        <SelectContent class="border-surface-variant/20 rounded-xl bg-surface shadow-lg max-h-[40vh]">
          <SelectGroup>
            <SelectItem value="auto">{{ $t('settings.audioOutput.auto') }}</SelectItem>
            <SelectItem v-for="dev in audioDevices" :key="dev" :value="dev">{{ dev }}</SelectItem>
          </SelectGroup>
        </SelectContent>
      </Select>

      <div v-if="isVirtualDeviceSelected" class="flex items-center gap-1.5 text-xs text-emerald-600 font-medium">
        <CheckCircle2 class="w-3.5 h-3.5 shrink-0" />
        <span>{{ $t('settings.audioOutput.routingActive') }}</span>
      </div>
      <div
        v-else-if="isExplicitPhysicalDevice || isAutoFallbackToPhysical"
        class="rounded-xl bg-amber-500/10 border border-amber-500/20 p-3 space-y-1 text-xs"
      >
        <div class="flex items-center gap-1.5 font-bold text-amber-600">
          <AlertTriangle class="w-4 h-4 shrink-0" />
          <span>
            {{ isExplicitPhysicalDevice ? $t('settings.audioOutput.physicalWarningTitle') : $t('settings.audioOutput.noVirtualDeviceTitle') }}
          </span>
        </div>
        <p class="text-on-surface-variant leading-relaxed">
          {{ isExplicitPhysicalDevice ? $t('settings.audioOutput.physicalWarningDesc') : $t('settings.audioOutput.noVirtualDeviceDesc') }}
        </p>
      </div>
    </div>
  </div>
</template>
