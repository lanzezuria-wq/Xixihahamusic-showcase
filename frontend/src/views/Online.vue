<script setup>
import {computed, inject, onMounted, ref, watch} from 'vue';
import {useRoute, useRouter} from 'vue-router';
import {ChevronLeft, ChevronRight, Download, Play, Radio} from 'lucide-vue-next';
import Artwork from '../components/Artwork.vue';
import {api, media} from '../api';

const route = useRoute(), router = useRouter();
const player = inject('player');
const keyword = ref('');
const quality = ref('320');
const songs = ref([]);
const total = ref(0);
const page = ref(1);
const loading = ref(false);
const error = ref('');
const mode = ref('chart');
const chart = ref('hot');
const chartName = ref('');
const searched = ref(false);
let seq = 0;

/** 默认内容：网易云官方榜单，进页面就能听，不用先搜。 */
const charts = [
  {key: 'hot', label: '热歌榜'},
  {key: 'new', label: '新歌榜'},
  {key: 'rising', label: '飙升榜'},
  {key: 'original', label: '原创榜'},
];

const clock = n => `${Math.floor((n || 0) / 60)}:${String(Math.floor((n || 0) % 60)).padStart(2, '0')}`;
/** 封面统一走本站转发；网易云原图 500KB+，让 CDN 直接给 300px 的小图 */
const coverUrl = url => {
  if (!url) return '';
  let src = url;
  if (url.includes('music.126.net')) src = url + (url.includes('?') ? '&' : '?') + 'param=300y300';
  return '/song/online/cover?src=' + encodeURIComponent(src);
};
const pages = computed(() => Math.max(1, Math.ceil(total.value / 20)));
const heading = computed(() => mode.value === 'search' ? `「${keyword.value.trim()}」的搜索结果` : chartName.value || '热门推荐');

function apply(data) {
  songs.value = (data.records || []).map(s => ({...s, coverUrl: coverUrl(s.coverUrl)}));
  total.value = data.total || 0;
  chartName.value = data.chartName || '';
}

async function loadChart(key = chart.value, target = 1) {
  const id = ++seq;
  mode.value = 'chart';
  chart.value = key;
  page.value = target;
  loading.value = true;
  error.value = '';
  searched.value = false;
  try {
    const query = new URLSearchParams({chart: key, platform: 'wyy', page: target});
    const data = await api('/song/online/hot?' + query);
    if (id !== seq) return;
    apply(data);
  } catch (e) {
    if (id !== seq) return;
    songs.value = [];
    total.value = 0;
    error.value = e.message;
  } finally {
    if (id === seq) loading.value = false;
  }
}

async function search(target = 1) {
  const q = keyword.value.trim();
  if (!q) { error.value = '请输入歌曲或歌手'; return; }
  const id = ++seq;
  mode.value = 'search';
  page.value = target;
  loading.value = true;
  error.value = '';
  try {
    const query = new URLSearchParams({q, platform: 'wyy', page: target});
    const data = await api('/song/online/search?' + query);
    if (id !== seq) return;
    apply(data);
    searched.value = true;
  } catch (e) {
    if (id !== seq) return;
    songs.value = [];
    total.value = 0;
    error.value = e.message;
  } finally {
    if (id === seq) loading.value = false;
  }
}

/** 顶部搜索框跳过来时（/online?q=），自动按关键词搜一次。 */
function fromRoute() {
  const q = String(route.query.q || '').trim();
  if (q) { keyword.value = q; search(1); }
  else loadChart('hot', 1);
}

/** 切榜单等于退出搜索：清掉关键词和地址栏里的 q，避免刷新又跳回搜索。 */
function goChart(key) {
  keyword.value = '';
  if (route.query.q) router.replace({path: '/online'});
  loadChart(key, 1);
}

function toPlayable(song) {
  return {
    id: Number(song.id),
    platform: song.platform,
    songName: song.songName,
    singerName: song.singerName,
    coverUrl: song.coverUrl,
    duration: song.duration,
    online: true,
    detailUrl: '/online',
    audioUrl: `/song/online/stream/${song.platform}/${song.id}?quality=${quality.value}`,
  };
}

function play(song) {
  const queue = songs.value.map(toPlayable);
  player.play(queue.find(s => s.id === Number(song.id)) || queue[0], queue);
}

const downloadUrl = song => media(`/song/online/download/${song.platform}/${song.id}?quality=${quality.value}`);
const goPage = target => mode.value === 'search' ? search(target) : loadChart(chart.value, target);

watch(() => route.query.q, q => {
  const value = String(q || '').trim();
  // 地址栏清空关键词 → 回到榜单；同一关键词不重复搜（避免切榜单时多打一次上游）
  if (!value) { if (mode.value === 'search') loadChart('hot', 1); return; }
  if (value === keyword.value.trim() && mode.value === 'search') return;
  keyword.value = value;
  search(1);
});
onMounted(fromRoute);
</script>

<template>
<div class="page-heading">
  <div>
    <h1>在线音乐</h1>
    <p class="muted">{{ heading }}</p>
  </div>
  <span v-if="!loading && total" class="meta">{{ total }} 首</span>
</div>

<form class="filters" @submit.prevent="search(1)">
  <input v-model="keyword" placeholder="搜索歌曲、歌手" aria-label="搜索在线音乐" maxlength="50">
  <select v-model="quality" aria-label="音质">
    <option value="320">320K</option>
    <option value="128">128K</option>
    <option value="flac">无损 FLAC</option>
  </select>
  <button class="button" :disabled="loading">{{ loading ? '搜索中…' : '搜索' }}</button>
</form>

<div class="tabs online-tabs">
  <button v-for="c in charts" :key="c.key" :class="{active: mode === 'chart' && chart === c.key}" :disabled="loading" @click="goChart(c.key)">{{ c.label }}</button>
  <button v-if="mode === 'search'" class="text-link tab-back" @click="router.push('/online')">返回热门推荐</button>
</div>

<p v-if="error" class="error" role="alert">{{ error }}</p>

<div v-if="loading" class="album-grid online-grid">
  <div v-for="i in 8" :key="i"><div class="skeleton"></div></div>
</div>

<div v-else-if="songs.length" class="album-grid online-grid">
  <article v-for="song in songs" :key="song.platform + song.id" class="album online-card">
    <div class="album-image">
      <Artwork :song="song"/>
      <button class="album-play" :aria-label="'播放 ' + song.songName" @click="play(song)"><Play :size="20" fill="currentColor"/></button>
    </div>
    <div class="album-info">
      <div style="min-width:0">
        <strong class="song-title">{{ song.songName }}</strong>
        <p>{{ song.singerName }}</p>
        <small class="meta">{{ clock(song.duration) }} · {{ song.albumName || '未知专辑' }}</small>
      </div>
      <a class="icon-btn online-download" :href="downloadUrl(song)" :title="'下载 ' + song.songName" :aria-label="'下载 ' + song.songName"><Download :size="16"/></a>
    </div>
  </article>
</div>

<div v-else-if="searched" class="empty-state">
  <Radio :size="32"/>
  <h2>没有找到相关歌曲</h2>
  <p>换个关键词试试。</p>
</div>

<div v-else class="empty-state">
  <Radio :size="32"/>
  <h2>榜单暂时取不到</h2>
  <p>稍后再试，或直接搜索歌名。</p>
</div>

<div v-if="pages > 1 && !loading" class="pagination">
  <button class="icon-btn" :disabled="page === 1" aria-label="上一页" @click="goPage(page - 1)"><ChevronLeft/></button>
  <span>{{ page }} / {{ pages }}</span>
  <button class="icon-btn" :disabled="page >= pages" aria-label="下一页" @click="goPage(page + 1)"><ChevronRight/></button>
</div>
</template>
