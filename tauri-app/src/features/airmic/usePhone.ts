import { computed, ref, watch } from 'vue';
import { command, onEvent, type PhoneStatus } from '@/platform';
import { useListeners } from '@/shared/lib/listeners';

export type PhonePhase = 'none' | 'old' | 'off' | 'ask' | 'live';
export type PhonePress = 'previous' | 'play' | 'next' | 'back' | 'home' | 'recents' | 'mouse_setup' | 'picture';

const MOUSE_KEY = 'airmic-phone-mouse';
/** Heights in the phone's own window: its title bar, and Back, Home and Recents below. */
export const WINDOW_BAR = 34;
export const WINDOW_NAVS = 40;
const PIN_KEY = 'airmic-phone-pinned';

/** The phone's own window stays above the others, until its pin is taken out. */
export const isPinned = () => localStorage.getItem(PIN_KEY) !== '0';
export const keepPinned = (on: boolean) => localStorage.setItem(PIN_KEY, on ? '1' : '0');

interface Order { action: string; value?: number; x?: number; y?: number; text?: string; meta?: number }
const queue: Order[] = [];
let sending = false;

/** Sends one at a time, so the phone gets touches in order; a newer place replaces an unsent one. */
export function tellPhone(order: Order) {
  const last = queue[queue.length - 1];
  if (last && last.action === order.action && (order.action === 'move' || order.action === 'volume')) {
    queue[queue.length - 1] = order;
  } else if (last && last.action === 'text' && order.action === 'text') {
    last.text = `${last.text}${order.text}`;
  } else {
    queue.push(order);
  }
  void send();
}

async function send() {
  if (sending) return;
  sending = true;
  for (let order = queue.shift(); order; order = queue.shift()) {
    try {
      await command('phone_command', order);
    } catch (e) {
      console.warn('The phone did not get', order.action, e);
    }
  }
  sending = false;
}

/** The phone's volume, songs and screen, as it reports them. Each window has its own. */
export function usePhone(connected: () => boolean) {
  const status = ref<PhoneStatus | null>(null);
  /** Connected for a while without a word: its AirMic is older than this page. */
  const silent = ref(false);
  const starting = ref(false);

  const track = useListeners();
  void track(onEvent('phone-status', (now) => {
    status.value = now;
    silent.value = false;
    if (now.screen) starting.value = false;
  }));
  const gone = () => { status.value = null; starting.value = false; };
  void track(onEvent('device-disconnected', gone));
  void track(onEvent('server-stopped', gone));
  void command('get_phone_status').then((now) => { status.value ??= now; }).catch(() => {});

  watch(connected, (on, _, onCleanup) => {
    silent.value = false;
    if (!on) return;
    const timer = window.setTimeout(() => { silent.value = !status.value; }, 4000);
    onCleanup(() => window.clearTimeout(timer));
  }, { immediate: true });

  const phase = computed<PhonePhase>(() => {
    if (!status.value) return connected() && silent.value ? 'old' : 'none';
    if (status.value.screen === 2) return 'live';
    return status.value.screen === 1 || starting.value ? 'ask' : 'off';
  });

  async function show() {
    starting.value = true;
    try {
      await command('show_phone_screen');
    } catch (e) {
      starting.value = false;
      console.error('The phone could not be asked:', e);
    }
  }
  function stop() {
    starting.value = false;
    void command('stop_phone_screen');
  }

  // Wanted on this PC, and allowed on the phone: the mouse works with both.
  const mouseWanted = ref(localStorage.getItem(MOUSE_KEY) === '1');
  const onStorage = (e: StorageEvent) => { if (e.key === MOUSE_KEY) mouseWanted.value = e.newValue === '1'; };
  window.addEventListener('storage', onStorage);
  function wantMouse(on: boolean) {
    mouseWanted.value = on;
    localStorage.setItem(MOUSE_KEY, on ? '1' : '0');
    if (on && !status.value?.mouse) tellPhone({ action: 'mouse_setup' });
  }
  const mouse = computed(() => mouseWanted.value && !!status.value?.mouse);

  const keys = computed(() => mouse.value && !!status.value?.keys);

  return { status, phase, show, stop, mouse, keys, mouseWanted, wantMouse };
}

export type Phone = ReturnType<typeof usePhone>;
