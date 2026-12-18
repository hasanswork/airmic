<script setup lang="ts">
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
import { muteSyncEnabled, relayTarget } from '@/features/connection/composables/useMuteSync';
import { useAppPrefs } from '../../composables/useAppPrefs';
import { useAudioSettings } from '../../composables/useAudioSettings';
import { useLanguageSetting } from '../../composables/useLanguageSetting';
import { useOutputDevices } from '../../composables/useOutputDevices';
import { useRestoreDefaults } from '../../composables/useRestoreDefaults';
import SettingRow from '../SettingRow.vue';
import VirtualDeviceCard from '../VirtualDeviceCard.vue';

const { currentLanguage } = useLanguageSetting();
const {
  closeBehavior,
  startMinimized,
  notificationsEnabled,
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
const restore = useRestoreDefaults();

const languages = [
  ['zh', '简体中文'],
  ['en', 'English'],
  ['cat', '喵喵语 (´,,•ω•,,)'],
  ['zh-hk', '粤语'],
  ['zh-tw', '繁體中文（台灣）'],
  ['zh-ss', '中国人（坚硬）'],
  ['lzh', '文言'],
] as const;

onMounted(() => {
  void refreshAutostart();
  void fetchDevices();
});
</script>

<template>
  <div class="space-y-6">
    <SettingRow :title="$t('settings.language.title')" :desc="$t('settings.language.desc')">
      <Select v-model="currentLanguage">
        <SelectTrigger class="w-[140px] bg-surface-container border-none shadow-none rounded-lg text-sm font-medium">
          <SelectValue placeholder="Language" />
        </SelectTrigger>
        <SelectContent class="border-surface-variant/20 rounded-lg bg-surface shadow-lg">
          <SelectGroup>
            <SelectItem value="system">{{ $t('settings.language.system') }}</SelectItem>
            <SelectItem v-for="[value, label] in languages" :key="value" :value="value">{{ label }}</SelectItem>
          </SelectGroup>
        </SelectContent>
      </Select>
    </SettingRow>

    <SettingRow :title="$t('closeBehavior.title')" :desc="$t('closeBehavior.desc')">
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

    <SettingRow :title="$t('startMinimized.title')" :desc="$t('startMinimized.desc')">
      <MD3Switch v-model="startMinimized" />
    </SettingRow>

    <SettingRow :title="$t('autostart.title')" :desc="$t('autostart.desc')">
      <MD3Switch :model-value="autostartEnabled" @update:model-value="setAutostart" />
    </SettingRow>

    <SettingRow :title="$t('notifications.title')" :desc="$t('notifications.desc')">
      <MD3Switch v-model="notificationsEnabled" />
    </SettingRow>

    <SettingRow :title="$t('autoStream.title')" :desc="$t('autoStream.desc')">
      <MD3Switch v-model="autoStream" />
    </SettingRow>

    <SettingRow :title="$t('muteSync.title')" :desc="$t('muteSync.desc')">
      <MD3Switch v-model="muteSyncEnabled" />
    </SettingRow>

    <!-- MicYou BT: send the voice on to a second computer -->
    <div class="bg-surface-bright rounded-2xl p-4 space-y-3 shadow-xs">
      <div>
        <h4 class="font-bold text-on-surface">{{ $t('relay.title') }}</h4>
        <p class="text-xs text-on-surface-variant">{{ $t('relay.desc') }}</p>
      </div>
      <input
        v-model.trim="relayTarget"
        type="text"
        spellcheck="false"
        autocomplete="off"
        :placeholder="$t('relay.placeholder')"
        :aria-label="$t('relay.title')"
        class="w-full bg-surface-container rounded-xl h-12 px-4 font-medium text-sm text-on-surface outline-none focus:ring-2 focus:ring-primary"
      />
    </div>


    <!-- Output Device -->
    <div class="bg-surface-bright rounded-2xl p-4 space-y-4 shadow-xs">
      <div>
        <h4 class="font-bold text-on-surface">{{ $t('settings.audioOutput.title') }}</h4>
        <p class="text-xs text-on-surface-variant">{{ $t('settings.audioOutput.desc') }}</p>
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

      <div v-if="isVirtualDeviceSelected" class="flex items-center gap-1.5 text-xs text-green-400 font-medium">
        <CheckCircle2 class="w-3.5 h-3.5 shrink-0" />
        <span>{{ $t('settings.audioOutput.routingActive') }}</span>
      </div>
      <div
        v-else-if="isExplicitPhysicalDevice || isAutoFallbackToPhysical"
        class="rounded-xl bg-amber-500/10 border border-amber-500/20 p-3 space-y-1 text-xs text-amber-400"
      >
        <div class="flex items-center gap-1.5 font-bold">
          <AlertTriangle class="w-4 h-4 shrink-0 text-amber-400" />
          <span>
            {{
              isExplicitPhysicalDevice
                ? $t('settings.audioOutput.physicalWarningTitle')
                : $t('settings.audioOutput.noVirtualDeviceTitle')
            }}
          </span>
        </div>
        <p class="text-on-surface-variant leading-relaxed">
          {{
            isExplicitPhysicalDevice
              ? $t('settings.audioOutput.physicalWarningDesc')
              : $t('settings.audioOutput.noVirtualDeviceDesc')
          }}
        </p>
      </div>
    </div>

    <VirtualDeviceCard />

    <!-- Restore default settings -->
    <div class="rounded-2xl bg-surface-variant/20 border border-outline/10 p-4">
      <div class="flex items-center justify-between gap-3">
        <div class="min-w-0">
          <p class="text-sm font-bold text-foreground">{{ $t('settings.restoreDefaults.label') }}</p>
          <p class="text-xs text-on-surface-variant mt-0.5">{{ $t('settings.restoreDefaults.desc') }}</p>
        </div>
        <button
          class="shrink-0 rounded-full bg-error/10 px-4 py-2 text-sm font-medium text-error transition-colors hover:bg-error/20"
          @click="restore.request('settings')"
        >
          {{ $t('settings.restoreDefaults.button') }}
        </button>
      </div>
    </div>
  </div>
</template>
