<script setup lang="ts">
import { ArrowLeft, PenLine, Search } from '@lucide/vue';
</script>

<template>
<section id="forum" hidden>
      <a id="forum-back" class="secondary section-back" href="#forum" hidden><ArrowLeft :size="17" aria-hidden="true" />返回帖子列表</a>
      <div class="page-intro forum-heading"><h1 id="forum-title" tabindex="-1">图书馆论坛</h1><button class="primary compact-action" id="new-post" type="button"><PenLine :size="17" />发布帖子</button></div>
      <nav class="forum-controls" id="forum-controls" aria-label="论坛版块">
      </nav>
      <form id="forum-search-form" class="forum-search" role="search"><label class="search-field catalog-search"><Search :size="19" /><span class="visually-hidden">搜索论坛</span><input id="forum-search" type="search" maxlength="80" placeholder="搜索帖子标题或正文"></label><button type="submit" class="secondary">搜索</button></form>
      <div class="records-card discussion-list" id="forum-content"></div>
    </section>
</template>
