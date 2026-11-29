<script setup lang="ts">
import { computed, ref } from 'vue';
import { BookOpen } from '@lucide/vue';
import { bookCoverUrl } from '../book-cover';

const props = defineProps<{ title: string; isbn?: string | null }>();
const image = computed(() => bookCoverUrl(props.isbn));
const failed = ref('');
const loaded = ref('');
</script>

<template>
  <span class="catalog-cover" aria-hidden="true">
    <span class="catalog-cover-label"><BookOpen :size="20" />{{ title }}</span>
    <img v-if="image && image !== failed" :key="image" :src="image" alt="" loading="lazy"
      :data-loaded="loaded === image" referrerpolicy="no-referrer" @load="loaded = image" @error="failed = image" />
  </span>
</template>
