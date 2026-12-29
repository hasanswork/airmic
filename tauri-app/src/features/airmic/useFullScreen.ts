import { onBeforeUnmount, onMounted, ref } from 'vue';
import { appWindow } from '@/platform';

/** Full screen for the window this runs in: F11 switches it, and Esc leaves it. */
export function useFullScreen(change: { before?: (on: boolean) => void; after?: (on: boolean) => void; allowed?: () => boolean } = {}) {
  const full = ref(false);
  let busy = false;

  async function setFull(on: boolean) {
    if (busy || on === full.value || (on && change.allowed?.() === false)) return;
    busy = true;
    try {
      change.before?.(on);
      await appWindow.setFullscreen(on);
      full.value = on;
      change.after?.(on);
    } catch (e) {
      console.error('Full screen did not change:', e);
    } finally {
      busy = false;
    }
  }
  function onKey(e: KeyboardEvent) {
    if (e.key === 'F11') {
      e.preventDefault();
      if (!e.repeat) void setFull(!full.value);
    } else if (e.key === 'Escape' && full.value && !e.defaultPrevented) {
      // While typing on the phone, Esc is its Back and was handled there.
      void setFull(false);
    }
  }
  onMounted(() => window.addEventListener('keydown', onKey));
  onBeforeUnmount(() => window.removeEventListener('keydown', onKey));
  return { full, setFull };
}
