import type { DictationView } from '@/platform';
import type { PhonePhase } from './usePhone';

export type MicPhase = 'off' | 'starting' | 'waiting' | 'live' | 'blocked';
export type DictationPhase =
  | 'off' | 'none' | 'download' | 'loading' | 'ready' | 'listening' | 'writing' | 'phone' | 'muted';

/** Dot colours: grey, amber, green, red, blue. */
export const MIC_TONE: Record<MicPhase, string> = { off: '', starting: 'a', waiting: 'a', live: 'g', blocked: 'r' };
export const PHONE_TONE: Record<PhonePhase, string> = { none: '', old: 'a', off: 'g', ask: 'a', live: 'g' };
export const DICTATION_TONE: Record<DictationPhase, string> = {
  off: '', none: '', download: 'b', loading: 'b', ready: 'g', listening: 'r', writing: 'b', phone: 'a', muted: 'a',
};

/** What dictation can do right now, given the phone. */
export function dictationPhase(view: DictationView | null, phoneLive: boolean, muted: boolean): DictationPhase {
  if (!view) return 'off';
  if (view.phase === 'none') return view.download && !view.download.gpu ? 'download' : 'none';
  if (!view.enabled) return 'off';
  if (view.phase !== 'ready') return view.phase;
  if (!phoneLive) return 'phone';
  return muted ? 'muted' : 'ready';
}
