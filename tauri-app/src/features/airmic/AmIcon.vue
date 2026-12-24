<script setup lang="ts">
import { ICONS, type IconName } from './icons';

defineProps<{ name: IconName }>();
</script>

<template>
  <!-- eslint-disable-next-line vue/no-v-html : constant drawings from icons.ts -->
  <svg :viewBox="ICONS[name][0]" :class="{ spin: name === 'loop' }" aria-hidden="true" v-html="ICONS[name][1]" />
</template>
