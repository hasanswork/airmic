<script setup lang="ts">
// The phone's picture, as large as its place allows, and the mouse on it.
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { command, openChannel } from '@/platform';
import { tellPhone } from './usePhone';

const props = defineProps<{ mouse: boolean; covered: boolean }>();
const emit = defineEmits<{ size: [width: number, height: number] }>();

const place = ref<HTMLElement | null>(null);
const canvas = ref<HTMLCanvasElement | null>(null);
const failed = ref(false);
const size = ref({ width: 0, height: 0 });
const room = ref({ width: 0, height: 0 });

const shown = computed(() => {
  const { width, height } = size.value;
  if (!width || !height) return { width: '0', height: '0' };
  const scale = Math.min(room.value.width / width, room.value.height / height);
  return { width: `${Math.floor(width * scale)}px`, height: `${Math.floor(height * scale)}px` };
});

// ---- Picture ----

let decoder: VideoDecoder | null = null;
let codec = '';
let needKey = true;
let count = 0;
let askedAt = -Infinity;
let closed = false;

function askPicture() {
  if (performance.now() - askedAt < 1000) return;
  askedAt = performance.now();
  tellPhone({ action: 'picture' });
}

function draw(frame: VideoFrame) {
  const target = canvas.value;
  if (target && !closed) {
    if (target.width !== frame.displayWidth || target.height !== frame.displayHeight) {
      target.width = frame.displayWidth;
      target.height = frame.displayHeight;
    }
    target.getContext('2d', { alpha: false })?.drawImage(frame, 0, 0);
    failed.value = false;
  }
  frame.close();
}

// Some phones put their black cover into the picture too. Everything black right after
// covering means that, and then the phone only turns its light down.
let coverCheck = 0;
watch(() => props.covered, (covered) => {
  window.clearInterval(coverCheck);
  if (!covered) return;
  let black = 0;
  let looks = 0;
  coverCheck = window.setInterval(() => {
    if (needKey) return;
    black = isBlack() ? black + 1 : 0;
    if (black === 4) tellPhone({ action: 'cover_off' });
    if (black === 4 || ++looks === 10) window.clearInterval(coverCheck);
  }, 500);
}, { immediate: true });

function isBlack(): boolean {
  if (!canvas.value?.width) return false;
  const small = document.createElement('canvas');
  small.width = 32;
  small.height = 32;
  const context = small.getContext('2d', { alpha: false });
  if (!context) return false;
  context.drawImage(canvas.value, 0, 0, 32, 32);
  return context.getImageData(0, 0, 32, 32).data.every((value, i) => i % 4 === 3 || value < 6);
}

function restart() {
  if (decoder && decoder.state !== 'closed') decoder.close();
  decoder = null;
  codec = '';
  needKey = true;
}

/** The picture says itself how it was made: profile and level, right after its first header. */
function codecOf(data: Uint8Array): string | null {
  for (let i = 0; i + 6 < data.length; i++) {
    if (data[i] === 0 && data[i + 1] === 0 && data[i + 2] === 1 && (data[i + 3] & 31) === 7) {
      return 'avc1.' + [...data.subarray(i + 4, i + 7)].map((b) => b.toString(16).padStart(2, '0')).join('');
    }
  }
  return null;
}

function onPacket(packet: ArrayBuffer) {
  if (closed) return;
  const bytes = new Uint8Array(packet);
  const data = bytes.subarray(1);
  if (bytes[0] === 0) {
    const [width, height] = [(data[0] << 8) | data[1], (data[2] << 8) | data[3]];
    size.value = { width, height };
    emit('size', width, height);
    restart();
    return;
  }
  const key = bytes[0] === 1;
  if (needKey && !key) {
    askPicture();
    return;
  }
  try {
    if (key) {
      const now = codecOf(data) ?? codec;
      if (!decoder || decoder.state === 'closed' || now !== codec) {
        restart();
        decoder = new VideoDecoder({
          output: draw,
          error: (e) => {
            console.error('The picture cannot be shown:', e);
            failed.value = true;
            needKey = true;
            window.setTimeout(askPicture, 1000);
          },
        });
        decoder.configure({ codec: now, optimizeForLatency: true });
        codec = now;
      }
      needKey = false;
    }
    // Too far behind: start again from a new picture and stay close to the phone.
    if (decoder!.decodeQueueSize > 20) {
      needKey = true;
      askPicture();
      return;
    }
    decoder!.decode(new EncodedVideoChunk({ type: key ? 'key' : 'delta', timestamp: count++ * 16_667, data }));
  } catch (e) {
    console.error('The picture cannot be shown:', e);
    failed.value = true;
    restart();
  }
}

let watching: number | null = null;
let asking = 0;
let observer: ResizeObserver | null = null;
onMounted(async () => {
  observer = new ResizeObserver(([entry]) => {
    room.value = { width: entry.contentRect.width, height: entry.contentRect.height };
  });
  observer.observe(place.value!);
  try {
    const id = await command('watch_phone_screen', { packets: openChannel(onPacket) });
    if (closed) void command('unwatch_phone_screen', { id });
    else watching = id;
    askPicture();
    // A still screen sends nothing, so one lost request would leave this empty.
    asking = window.setInterval(() => { if (needKey && size.value.width) askPicture(); }, 1500);
    if (closed) window.clearInterval(asking);
  } catch (e) {
    console.error('The picture cannot be received:', e);
    failed.value = true;
  }
});
onBeforeUnmount(() => {
  closed = true;
  if (down) tellPhone({ action: 'up', x: last.x, y: last.y });
  observer?.disconnect();
  window.clearInterval(asking);
  window.clearInterval(coverCheck);
  restart();
  if (watching !== null) void command('unwatch_phone_screen', { id: watching });
});

// ---- Mouse ----

let down = false;
let last = { x: 0, y: 0 };

function at(e: MouseEvent) {
  const r = canvas.value!.getBoundingClientRect();
  const part = (v: number) => Math.min(1, Math.max(0, v));
  return (last = { x: part((e.clientX - r.left) / r.width), y: part((e.clientY - r.top) / r.height) });
}
function onDown(e: PointerEvent) {
  if (!props.mouse || e.button !== 0) return;
  canvas.value!.setPointerCapture(e.pointerId);
  down = true;
  tellPhone({ action: 'down', ...at(e) });
}
function onMove(e: PointerEvent) {
  if (down) tellPhone({ action: 'move', ...at(e) });
}
function onUp(e: PointerEvent) {
  if (!down) return;
  down = false;
  tellPhone({ action: 'up', ...at(e) });
}
function onContext() {
  if (props.mouse) tellPhone({ action: 'back' });
}

let turned = 0;
let turning = 0;
function onWheel(e: WheelEvent) {
  if (!props.mouse || down) return;
  const lines = e.deltaMode === 1 ? 24 : 1;
  turned -= (e.deltaY * lines * 1000) / canvas.value!.clientHeight;
  const spot = at(e);
  if (turning) return;
  turning = window.setTimeout(() => {
    turning = 0;
    const value = Math.round(Math.max(-400, Math.min(400, turned)));
    turned = 0;
    if (value) tellPhone({ action: 'wheel', value, ...spot });
  }, 30);
}
</script>

<template>
  <div ref="place" class="phone-place">
    <canvas
      ref="canvas"
      :class="{ usable: mouse }"
      :style="shown"
      role="img"
      :aria-label="$t('airmic.phone.picture')"
      @pointerdown="onDown"
      @pointermove="onMove"
      @pointerup="onUp"
      @pointercancel="onUp"
      @contextmenu.prevent="onContext"
      @wheel.prevent="onWheel"
    />
    <p v-if="failed" class="oops">{{ $t('airmic.phone.cannotShow') }}</p>
  </div>
</template>
