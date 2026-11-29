<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { Armchair, ArrowRight, Bookmark, Presentation, Search } from '@lucide/vue';
import { aiState, restoreAgent } from '../aiTasks';
import { request } from '../api';
import BookCover from './BookCover.vue';

type Book = { id: number; title: string; author: string; category: string; isbn?: string; available: number; reserved: number; created_at?: number; createdAt?: number };
const shown = ref(false);
const loading = ref(false);
const error = ref('');
const query = ref('');
const books = ref<Book[]>([]);
const shortcuts = [
  { href: '#library/loans', label: '我的借阅', icon: Bookmark },
  { href: '#seats', label: '自习选座', icon: Armchair },
  { href: '#rooms', label: '预约研讨间', icon: Presentation },
];
let pending: AbortController | undefined;
let currentUser: number | undefined;
const recommendations = computed(() => aiState.tasks.user.result?.items ?? []);
const picked = computed(() => {
  const byId = new Map(books.value.map(book => [book.id, book]));
  return recommendations.value.map((item: { bookId: number }) => byId.get(item.bookId)).filter(Boolean).slice(0, 4) as Book[];
});
const featured = computed(() => picked.value.length ? picked.value : [...books.value]
  .filter(book => book.available > 0)
  .sort((a, b) => (b.createdAt ?? b.created_at ?? b.id) - (a.createdAt ?? a.created_at ?? a.id))
  .slice(0, 4));
const featureTitle = computed(() => picked.value.length
  ? recommendations.value.slice(0, 4).every((item: { lane: string }) => item.lane === '热门馆藏') ? '热门馆藏' : '为你推荐'
  : '近期可借');
const activeLoans = computed(() => [...books.value].filter(book => book.reserved > 0)
  .sort((a, b) => b.reserved - a.reserved || a.id - b.id).slice(0, 4));

async function loadBooks() {
  pending?.abort();
  const controller = new AbortController();
  pending = controller;
  loading.value = true;
  error.value = '';
  try {
    const result = await request<{ items: Book[] }>('library/books', undefined, controller.signal);
    if (pending === controller) books.value = result.items;
  } catch (problem) {
    if (!controller.signal.aborted) error.value = (problem as Error).message;
  } finally {
    if (pending === controller) loading.value = false;
  }
}

function session(event: Event) {
  const { page, user } = (event as CustomEvent).detail;
  if (currentUser !== user?.id) {
    books.value = [];
    query.value = '';
    currentUser = user?.id;
  }
  const entering = !shown.value && page === 'home' && Boolean(user);
  shown.value = page === 'home' && Boolean(user);
  if (entering) void loadBooks();
  else if (!shown.value) pending?.abort();
}

function search() {
  const term = query.value.trim();
  location.hash = term ? `library?${new URLSearchParams({ q: term })}` : 'library';
}

onMounted(() => window.addEventListener('space:session', session));
onUnmounted(() => {
  pending?.abort();
  window.removeEventListener('space:session', session);
});
</script>

<template>
  <section v-if="shown" class="library-home" aria-labelledby="home-title">
    <div class="home-hero">
      <div class="home-search">
        <h1 id="home-title">学习空间<span>馆藏检索与空间预约</span></h1>
        <form role="search" @submit.prevent="search">
          <label for="home-search">检索馆藏</label>
          <div class="home-search-box"><Search :size="21" /><input id="home-search" v-model="query" type="search" placeholder="书名、作者或 ISBN" maxlength="120" /><button class="primary">搜索</button></div>
        </form>
      </div>
      <figure class="home-photo">
        <img src="/reading-room.jpg" alt="宾夕法尼亚大学费舍尔美术图书馆阅览室" width="960" height="783" />
        <figcaption><a href="https://commons.wikimedia.org/wiki/File:Furness_Lib_apse_interior_UPenn.JPG" target="_blank" rel="noopener noreferrer">费舍尔美术图书馆 · 阅览室</a></figcaption>
      </figure>
    </div>

    <nav class="home-shortcuts" aria-label="常用功能">
      <a v-for="link in shortcuts" :key="link.href" :href="link.href">
        <component :is="link.icon" :size="23" :stroke-width="1.7" />{{ link.label }}<ArrowRight :size="17" />
      </a>
    </nav>

    <section class="home-collection" aria-labelledby="home-collection-title">
      <header>
        <h2 id="home-collection-title">{{ featureTitle }}</h2>
        <a class="text-action" href="#library" @click.prevent="restoreAgent('user')">图书推荐 <ArrowRight :size="16" /></a>
      </header>
      <p v-if="loading" role="status">正在读取馆藏…</p>
      <p v-else-if="error" role="alert">{{ error }} <button class="quiet" type="button" @click="loadBooks">重试</button></p>
      <ul v-else-if="featured.length" class="home-books">
        <li v-for="book in featured" :key="book.id">
          <a :href="'#library/books/' + book.id">
            <BookCover :title="book.title" :isbn="book.isbn" />
            <strong>{{ book.title }}</strong><span>{{ book.author }}</span>
          </a>
        </li>
      </ul>
      <p v-else>当前没有符合条件的图书。 <a class="text-action" href="#library">查看馆藏目录</a></p>
    </section>
    <section v-if="shown && activeLoans.length" class="home-collection" aria-labelledby="home-popular-title">
      <header><h2 id="home-popular-title">借阅活跃</h2><span class="home-collection-note">按当前借出与预留册数排序</span></header>
      <ol class="home-active-list">
        <li v-for="book in activeLoans" :key="book.id"><a :href="'#library/books/' + book.id"><strong>{{ book.title }}</strong><span>{{ book.author }}</span></a></li>
      </ol>
    </section>
  </section>
</template>

<style scoped>
.home-hero { display:grid; grid-template-columns:minmax(0, 1.5fr) minmax(270px, 1fr); background:var(--paper-raised); border-block:1px solid var(--line); }
.home-search { padding:clamp(28px, 4vw, 64px); align-self:center; min-width:0; }
.home-search h1 { color:var(--accent-deep); font:700 clamp(36px, 4.6vw, 68px)/1.12 var(--heading-font); letter-spacing:.035em; margin:0 0 34px; }
.home-search h1 span { display:block; color:var(--muted); font:450 15px/1.5 var(--sans-font); letter-spacing:.08em; margin-top:12px; }
.home-search label { display:block; margin-bottom:9px; font-weight:600; }
.home-search-box { border:1px solid var(--line-strong); background:var(--surface); display:flex; align-items:center; gap:10px; padding:5px; color:var(--accent); }
.home-search-box > svg { margin-left:10px; flex:none; }
.home-search-box input { flex:1; width:0; min-width:0; border:0; background:transparent; padding:9px 0; }
.home-search-box button { width:auto; flex:none; padding-inline:18px; }
.home-photo { margin:0; position:relative; min-height:320px; overflow:hidden; background:var(--paper-raised); }
.home-photo img { display:block; width:100%; height:100%; position:absolute; inset:0; object-fit:cover; object-position:50% 52%; }
.home-photo figcaption { position:absolute; inset:auto 12px 10px auto; font-size:11px; color:white; background:#24261dcc; padding:3px 7px; }
.home-shortcuts { display:grid; grid-template-columns:repeat(3, minmax(0, 1fr)); border-bottom:1px solid var(--line); }
.home-shortcuts a { display:flex; align-items:center; gap:12px; min-height:64px; font-weight:600; padding:12px 15px; color:var(--accent-deep); }
.home-shortcuts a + a { border-left:1px solid var(--line); }
.home-shortcuts a svg:last-child { margin-left:auto; flex:none; }
.home-shortcuts a:hover { background:var(--paper-raised); }
.home-collection { margin-top:36px; }
.home-collection header { display:flex; align-items:baseline; justify-content:space-between; gap:12px; border-bottom:1px solid var(--line); margin-bottom:20px; padding-bottom:10px; }
.home-collection h2 { font:650 27px/1.25 var(--heading-font); }
.home-books { list-style:none; padding:0; display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:clamp(15px, 3vw, 30px); }
.home-books a { display:grid; justify-items:start; gap:5px; }
.home-books a:hover strong { text-decoration:underline; }
.home-books .catalog-cover { width:min(140px, 100%); margin-bottom:5px; }
.home-books strong, .home-books a > span:not(.catalog-cover) { overflow-wrap:anywhere; }
.home-books a > span:not(.catalog-cover) { font-size:14px; color:var(--muted); }
.home-collection-note { font-size:13px; color:var(--muted); }
.home-active-list { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:6px 22px; margin:0; padding:0 0 0 24px; }
.home-active-list li { border-bottom:1px solid var(--line); color:var(--muted); }
.home-active-list a { display:flex; justify-content:space-between; gap:8px; padding:9px 0; }
.home-active-list a:hover strong { text-decoration:underline; }
.home-active-list strong { color:var(--accent-deep); }
@media (max-width: 780px) { .home-hero { grid-template-columns:1fr; } .home-photo { min-height:190px; max-height:250px; } .home-search h1 { margin-bottom:22px; } }
@media (max-width: 540px) { .home-shortcuts a { gap:7px; font-size:13px; padding-inline:5px; } .home-shortcuts a svg:last-child { display:none; } .home-books { grid-template-columns:repeat(2,minmax(0,1fr)); } .home-active-list { grid-template-columns:1fr; } }
</style>
