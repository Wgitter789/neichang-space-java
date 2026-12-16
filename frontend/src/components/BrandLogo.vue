<script setup lang="ts">
withDefaults(defineProps<{ variant?: 'mark' | 'full'; decorative?: boolean }>(), {
  variant: 'mark', decorative: false,
});
</script>

<template>
  <img :src="variant === 'full' ? '/brand/libflow.svg#full' : '/brand/libflow.svg'"
    class="libflow-logo" :class="`libflow-logo--${variant}`"
    :alt="decorative ? '' : 'Libflow'" :aria-hidden="decorative ? true : undefined"
    decoding="async">
</template>
