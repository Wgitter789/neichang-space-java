<script setup lang="ts">
import BrandLogo from './BrandLogo.vue';
</script>
<template>
<section class="auth-entry" id="auth-entry" aria-labelledby="auth-title">
      <div class="auth-card">
        <BrandLogo variant="full" class="auth-brand-logo" />
        <h1 id="auth-title" tabindex="-1">登录</h1>
        <p id="auth-context" hidden></p>
        <div id="auth-content"><p role="status">正在检查登录状态…</p></div>
      </div>
    </section>
</template>
