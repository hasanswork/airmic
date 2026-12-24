import { computed, onMounted, ref } from 'vue';
import { command, onEvent, type DictationView } from '@/platform';
import { useListeners } from '@/shared/lib/listeners';

/** The backend's dictation state, kept current. */
export function useDictation() {
  const view = ref<DictationView | null>(null);
  const track = useListeners();

  onMounted(async () => {
    try {
      await track(onEvent('dictation-changed', (payload) => { view.value = payload; }));
      view.value = await command('get_dictation');
    } catch (e) {
      console.error('Dictation is unavailable:', e);
    }
  });

  const percent = computed(() => {
    const download = view.value?.download;
    return download?.total ? Math.floor((download.done / download.total) * 100) : 0;
  });

  return { view, percent };
}

/** Runs a dictation command; its effect arrives as a `dictation-changed` event. */
export function tell(request: Promise<void>) {
  request.catch((e) => console.error('Dictation command failed:', e));
}
