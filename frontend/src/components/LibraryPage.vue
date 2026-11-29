<script setup lang="ts">
import { ArrowLeft } from '@lucide/vue';
import AiRecommendationWorkspace from './AiRecommendationWorkspace.vue';
</script>

<template>
<section id="library" hidden>
      <button class="secondary section-back" id="library-back" type="button" hidden><ArrowLeft :size="17" aria-hidden="true" />返回馆藏目录</button>
      <div class="page-intro"><div><p class="eyebrow">THE COLLECTION</p><h1>馆藏与借阅</h1><p class="page-description">找到下一本好书，让阅读融入学习日常。</p></div><div class="actions"><button class="secondary" id="refresh-library" type="button">刷新</button><button class="secondary" id="add-book" type="button" hidden>新增馆藏</button></div></div>
      <nav class="forum-controls" id="library-tabs" aria-label="馆藏功能"></nav>
      <div id="library-recommendations"><AiRecommendationWorkspace /></div>
      <p class="lending-policy" id="lending-policy"></p>
      <p class="example-note" id="library-demo-note" hidden>演示馆藏 · 书架位置与库存用于功能体验，不代表真实入藏信息。</p>
      <nav class="category-tabs" id="book-category-tabs" aria-label="馆藏分类筛选"></nav>
      <form class="list-filters" id="library-filters"><label class="search-field"><span class="visually-hidden">检索馆藏或借阅</span><input id="book-search" type="search" placeholder="搜索书名、作者或 ISBN"></label><label id="book-category-label"><span class="visually-hidden">馆藏分类</span><select id="book-category"><option value="">全部分类</option></select></label><label id="available-label" class="check-line"><input id="book-available" type="checkbox">仅看可借</label><label id="loan-status-label" hidden><span class="visually-hidden">借阅状态</span><select id="loan-status"><option value="">全部状态</option><option value="requested">待取书</option><option value="borrowed">借阅中</option><option value="returning">待确认归还</option><option value="overdue">已逾期</option><option value="returned">已归还</option><option value="cancelled">已取消</option><option value="rejected">已拒绝</option><option value="expired">取书超时</option></select></label></form>
      <div id="library-content"></div>
    </section>
</template>
