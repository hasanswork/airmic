<script setup lang="ts">
import { ref, watch } from 'vue';

const show = defineModel<boolean>('show', { required: true });
const emit = defineEmits<{ select: [payload: { action: 'hide' | 'exit'; remember: boolean }] }>();
const remember = ref(false);
watch(show, (open) => { if (open) remember.value = false; });

function select(action: 'hide' | 'exit') {
  emit('select', { action, remember: remember.value });
  show.value = false;
}
</script>

<template>
  <div v-if="show" class="veil" @click.self="show = false" @keydown.esc="show = false">
    <div class="ask" role="dialog" aria-modal="true" :aria-label="$t('airmic.general.closeTitle')">
      <h3>{{ $t('airmic.general.closeTitle') }}</h3>
      <p class="sub">{{ $t('airmic.general.closeNote') }}</p>
      <div class="btns">
        <button class="btn p" autofocus @click="select('hide')">{{ $t('airmic.general.keep') }}</button>
        <button class="btn" @click="select('exit')">{{ $t('airmic.general.quit') }}</button>
      </div>
      <label><input v-model="remember" type="checkbox" />{{ $t('airmic.general.remember') }}</label>
    </div>
  </div>
</template>
