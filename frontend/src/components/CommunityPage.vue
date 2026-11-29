<script setup lang="ts">
import { ArrowLeft } from '@lucide/vue';
</script>

<template>
<section id="forum" hidden>
      <a id="forum-back" class="secondary section-back" href="#forum" hidden><ArrowLeft :size="17" aria-hidden="true" />返回帖子列表</a>
      <div class="page-intro forum-heading"><div><p class="eyebrow">THE COMMUNITY</p><h1 id="forum-title" tabindex="-1">图书馆论坛</h1><p class="page-description">分享学习日常，让好的想法在这里相遇。</p></div><button class="glass account" id="new-post" type="button">发布帖子</button></div>
      <nav class="glass forum-controls" id="forum-controls" aria-label="论坛版块">
      </nav>
      <form id="forum-search-form" class="forum-search"><label class="search-field"><span class="visually-hidden">搜索论坛</span><input id="forum-search" type="search" maxlength="80" placeholder="搜索帖子标题或正文"></label><button type="submit" class="secondary">搜索</button></form>
      <div class="map-card records-card" id="forum-content"></div>
    </section>
</template>
