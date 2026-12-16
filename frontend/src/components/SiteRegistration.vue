<script setup lang="ts">
const icpNumber = import.meta.env.VITE_ICP_NUMBER?.trim() ?? '';
</script>

<template>
  <footer v-if="icpNumber" class="site-registration" aria-label="网站备案信息">
    <a href="https://beian.miit.gov.cn/" target="_blank" rel="noopener noreferrer">{{ icpNumber }}</a>
  </footer>
</template>

<style scoped>
.site-registration {
  padding: 16px 20px;
  text-align: center;
  font-size: 12px;
  color: var(--muted, #535d51);
}
.site-registration a { color: inherit; text-decoration: none; }
.site-registration a:hover { text-decoration: underline; }
</style>
