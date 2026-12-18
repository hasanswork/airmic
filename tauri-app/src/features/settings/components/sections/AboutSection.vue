<script setup lang="ts">
// AirMic: what this app is, where its code comes from, and the log tools.
import { onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { Check, Copy, Download, ExternalLink, FolderOpen } from '@lucide/vue';
import { command, openUrl } from '@/platform';

const { t } = useI18n();
const appVersion = ref(__APP_VERSION__);
const copiedLog = ref(false);

async function runLogAction(action: () => Promise<void>) {
  try {
    await action();
  } catch (e) {
    alert(t('dialogs.logs.failed', { error: String(e) }));
  }
}
const copyLog = () =>
  runLogAction(async () => {
    await navigator.clipboard.writeText(await command('get_log_content'));
    copiedLog.value = true;
    setTimeout(() => { copiedLog.value = false; }, 2000);
  });
const openLogDir = () => runLogAction(async () => void (await command('open_log_dir')));
const exportLog = () =>
  runLogAction(async () => {
    await command('export_log');
    alert(t('dialogs.logs.success'));
  });
const openUpstream = () => {
  void openUrl('https://github.com/MicYou-Dev/MicYou').catch((e) => console.error('openUrl failed:', e));
};

onMounted(async () => {
  try {
    appVersion.value = await command('get_app_version');
  } catch (e) {
    console.error('Failed to get version', e);
  }
});
</script>

<template>
  <div class="space-y-4 pb-12">
    <div class="bg-surface-bright rounded-2xl p-5 shadow-xs border border-border flex items-center gap-4">
      <svg viewBox="0 0 32 32" class="w-12 h-12 shrink-0" aria-hidden="true">
        <rect width="32" height="32" rx="9" class="fill-primary" />
        <rect x="12.5" y="6.5" width="7" height="12" rx="3.5" class="fill-on-primary" />
        <path d="M9 15.5a7 7 0 0 0 14 0M16 22.5v3" fill="none" stroke-width="2" stroke-linecap="round" class="stroke-on-primary" />
      </svg>
      <div class="min-w-0">
        <h4 class="text-lg font-extrabold text-on-surface">AirMic</h4>
        <p class="text-xs text-on-surface-variant">{{ $t('airmic.about.version', { version: appVersion }) }}</p>
        <p class="text-xs text-on-surface-variant mt-1">{{ $t('airmic.about.tagline') }}</p>
      </div>
    </div>

    <div class="bg-surface-bright rounded-2xl p-5 shadow-xs border border-border space-y-3">
      <div>
        <h4 class="text-sm font-bold text-on-surface">{{ $t('airmic.about.logsTitle') }}</h4>
        <p class="text-xs text-on-surface-variant mt-0.5">{{ $t('airmic.about.logsDesc') }}</p>
      </div>
      <div class="flex flex-wrap gap-2">
        <button class="about-btn about-btn-primary" @click="copyLog">
          <Check v-if="copiedLog" class="w-4 h-4" />
          <Copy v-else class="w-4 h-4" />
          {{ copiedLog ? $t('airmic.about.copied') : $t('airmic.about.copyLog') }}
        </button>
        <button class="about-btn" @click="openLogDir">
          <FolderOpen class="w-4 h-4" />
          {{ $t('airmic.about.openFolder') }}
        </button>
        <button class="about-btn" @click="exportLog">
          <Download class="w-4 h-4" />
          {{ $t('airmic.about.saveLog') }}
        </button>
      </div>
    </div>

    <div class="bg-surface-bright rounded-2xl p-5 shadow-xs border border-border space-y-2">
      <h4 class="text-sm font-bold text-on-surface">{{ $t('airmic.about.creditsTitle') }}</h4>
      <p class="text-xs text-on-surface-variant leading-relaxed">{{ $t('airmic.about.credits') }}</p>
      <button class="about-btn" @click="openUpstream">
        <ExternalLink class="w-4 h-4" />
        {{ $t('airmic.about.upstream') }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.about-btn {
  height: 2.25rem; padding: 0 .9rem; border-radius: 9999px;
  display: inline-flex; align-items: center; gap: .4rem;
  font-size: .8125rem; font-weight: 600;
  color: var(--color-on-surface-variant);
  background: color-mix(in srgb, var(--color-on-surface-variant) 12%, transparent);
  transition: background-color .15s, color .15s;
}
.about-btn:hover { color: var(--color-foreground); background: color-mix(in srgb, var(--color-on-surface-variant) 20%, transparent); }
.about-btn-primary, .about-btn-primary:hover { background: var(--color-primary); color: var(--color-on-primary); }
.about-btn:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; }
</style>
