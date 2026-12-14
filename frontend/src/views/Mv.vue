<script setup>
import { computed, inject, onBeforeUnmount, ref, watch } from 'vue';
import { RouterLink, useRoute } from 'vue-router';
import { ArrowLeft, ArrowUpRight, Play, Pause, Headphones, Loader2 } from 'lucide-vue-next';
import songs from '../catalog/khalil.json';
import mvs from '../catalog/mvs.json';

const route = useRoute(), player = inject('player');
const song = computed(() => songs.find(s => String(s.id) === route.params.trackId));
const mv = computed(() => song.value && mvs[song.value.id]);
const others = computed(() => songs.filter(s => s.id !== song.value?.id).sort((a,b) => Number(!!mvs[b.id])-Number(!!mvs[a.id])));
const video = ref(), playing = ref(false), failed = ref(false);
/** 无 MV 曲目的音源解析状态：idle / loading / missing（由播放器统一维护）。 */
const audioStatus = computed(() => song.value ? player.featuredStatus(song.value.id) : 'idle');
const originalTitle = document.title;
const clock = seconds => `${Math.floor(seconds / 60)}:${String(Math.floor(seconds % 60)).padStart(2, '0')}`;

function pauseVideo() { video.value?.pause(); }
function onPlay() {
  player.claimPlayback('mv-detail');
  playing.value = true;
}
async function toggle() {
  if (!video.value) return;
  if (!video.value.paused) return pauseVideo();
  try { await video.value.play(); } catch { failed.value = true; }
}
function retry() { failed.value = false; video.value?.load(); }
watch(() => route.params.trackId, () => {
  pauseVideo();
  playing.value = false;
  failed.value = false;
  // 只有 MV 页才抢占播放（会暂停底部播放器）；无 MV 页进来不打断正在放的音乐
  if (song.value && mv.value) player.claimPlayback('track-detail');
  document.title = song.value ? `${song.value.title} · 专辑详情 — 悦享音乐` : '作品暂不可用 — 悦享音乐';
}, { immediate: true });
watch(player.activePlayback, owner => {
  if (owner !== 'mv-detail') pauseVideo();
});
onBeforeUnmount(() => {
  pauseVideo();
  if (['mv-detail','track-detail'].includes(player.activePlayback.value)) player.claimPlayback('');
  document.title = originalTitle;
});
</script>

<template>
  <RouterLink to="/" class="text-link mv-back"><ArrowLeft :size="16"/>返回发现音乐</RouterLink>
  <div v-if="!song" class="empty-state">
    <h1>作品暂不可用</h1><p>没有找到这首作品，请返回发现音乐选择歌曲。</p>
    <RouterLink to="/" class="button">发现音乐</RouterLink>
  </div>
  <template v-else>
    <header class="mv-heading"><h1>{{ song.title }}</h1><p class="muted">{{ song.artist }} · {{ song.album }} · {{ song.year }}<template v-if="mv"> · MV {{ clock(mv.duration) }}</template></p></header>
    <div class="mv-workspace">
      <section aria-label="歌曲播放区" class="mv-main">
        <template v-if="mv">
          <video :key="song.id" ref="video" class="mv-video" :src="mv.src" :poster="mv.poster"
            :aria-label="song.title + ' MV 播放器'" controls playsinline preload="metadata"
            @play="onPlay" @pause="playing = false" @ended="playing = false" @error="failed = true"/>
          <div v-if="failed" class="error" role="alert">视频暂时无法播放，请重新加载。<button class="text-link" @click="retry">重新加载 MV</button></div>
          <div class="mv-actions"><button class="button" :disabled="failed" @click="toggle"><Pause v-if="playing" :size="17"/><Play v-else :size="17" fill="currentColor"/>{{ playing ? '暂停 MV' : '播放 MV' }}</button><button class="button secondary" @click="player.playFeatured(song)"><Headphones :size="17"/>仅收听音轨</button></div>
          <div class="mv-description"><h2>关于这支 MV</h2><p class="muted">《{{ song.title }}》的视频已收录到悦享音乐，可拖动进度、调节音量或切换全屏。仅收听时使用这段视频自带的音轨。</p></div>
          <section class="mv-listen" aria-labelledby="mv-listen-title"><div><h2 id="mv-listen-title">原曲音源</h2><p class="muted">Apple Music 中国大陆曲库 · 原曲 {{ clock(song.duration) }}</p></div><button class="button secondary" @click="player.openApple(song)">Apple Music 收听</button></section>
        </template>
        <template v-else>
          <div class="mv-album"><img :src="song.coverUrl" :alt="song.album + '专辑封面'" referrerpolicy="no-referrer"><div><h2>{{ song.album }}</h2><p class="muted">{{ song.artist }} · {{ song.year }}</p><p class="muted">歌曲时长 {{ clock(song.duration) }}</p></div></div>
          <div class="mv-audio-actions">
            <button class="button" :disabled="audioStatus==='loading'" :aria-busy="audioStatus==='loading'" @click="player.playFeaturedOnline(song)">
              <Loader2 v-if="audioStatus==='loading'" class="spin" :size="17"/>
              <Play v-else :size="17" fill="currentColor"/>
              {{ audioStatus==='loading' ? '正在匹配音源…' : '收听音源' }}
            </button>
            <a class="text-link" :href="song.sourceUrl" target="_blank" rel="noopener noreferrer">在 Apple Music 打开 <ArrowUpRight :size="14"/></a>
          </div>
          <p v-if="audioStatus==='missing'" class="muted mv-audio-note">暂无可播放音源，可前往 Apple Music 收听原版。</p>
        </template>
      </section>
      <aside class="mv-related" aria-labelledby="mv-related-title">
        <h2 id="mv-related-title">更多方大同作品</h2>
        <RouterLink v-for="track in others" :key="track.id" :to="'/track/' + track.id" class="mv-related-track">
          <img :src="track.coverUrl" :alt="track.album + '专辑封面'" loading="lazy" referrerpolicy="no-referrer">
          <span><strong>{{ track.title }}</strong><small :class="{green:mvs[track.id]}">{{ mvs[track.id] ? '音源 / MV' : '在线音源' }}</small></span>
        </RouterLink>
      </aside>
    </div>
  </template>
</template>

<style scoped>
.mv-back{margin-bottom:22px;min-height:28px}.mv-heading{margin-bottom:24px}.mv-heading h1{font-size:28px}.mv-heading p{margin-top:8px;font-size:14px}.mv-workspace{display:grid;grid-template-columns:minmax(0,1fr) 240px;gap:32px;align-items:start}.mv-main{min-width:0}.mv-video{display:block;width:100%;aspect-ratio:4/3;max-height:58vh;object-fit:contain;background:#0c0c0c;border-radius:12px}.mv-video:focus-visible{outline:2px solid var(--accent);outline-offset:4px}.mv-actions{display:flex;align-items:center;flex-wrap:wrap;gap:14px;margin:20px 0}.mv-description{margin-top:28px}.mv-description p{margin-top:10px;font-size:14px;max-width:65ch}.mv-related h2{margin:0 0 18px}.mv-related-track{display:flex;align-items:center;gap:12px;min-height:76px;padding:10px 0}.mv-related-track img{width:56px;height:56px;object-fit:cover;border-radius:6px;background:#181818}.mv-related-track strong{font-size:14px;font-weight:500}.mv-related-track small{display:block;margin-top:6px;color:var(--faint)}.mv-related-track .green{color:var(--accent)}.mv-related-track:hover strong{text-decoration:underline}.mv-album{display:flex;align-items:center;gap:24px;margin-bottom:24px}.mv-album img{width:160px;max-width:35%;aspect-ratio:1;object-fit:cover;border-radius:8px}.mv-album p{margin-top:8px;font-size:14px}.mv-listen{display:flex;align-items:center;justify-content:space-between;gap:20px;margin-top:28px;padding:22px;background:var(--panel);border-radius:12px}.mv-listen p{font-size:13px;margin-top:6px}.mv-audio-actions{display:flex;align-items:center;flex-wrap:wrap;gap:16px}.mv-audio-actions .text-link{color:var(--faint)}.mv-audio-actions .text-link:hover{color:#fff}.mv-audio-note{font-size:13px;margin-top:14px}.mv-audio-actions .spin{animation:md-spin 1s linear infinite}.mv-main .error .text-link{display:block;margin-top:8px;color:#fff;text-decoration:underline}
@media(max-width:1100px){.mv-workspace{grid-template-columns:1fr}.mv-related{margin-top:4px}.mv-related-track{display:inline-flex;width:50%;padding-right:16px}.mv-video{max-height:60vh}}
@media(max-width:520px){.mv-heading h1{font-size:24px}.mv-heading p{font-size:13px}.mv-back{min-height:44px;margin-bottom:16px}.mv-heading{margin-bottom:20px}.mv-video{border-radius:8px;max-height:none}.mv-actions .button,.mv-listen .button{min-height:44px}.mv-listen{align-items:flex-start;flex-direction:column;padding:20px}.mv-album{gap:18px}.mv-album img{width:120px;max-width:40%}.mv-related-track{width:100%}}
</style>
