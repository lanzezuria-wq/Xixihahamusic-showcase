<script setup>
import Loading from '../components/Loading.vue';
import openMusic from '../catalog/open-music.json';
import { RouterLink, useRoute } from 'vue-router';
import { ref, watch, inject, computed } from 'vue';
import { Play, Pause, ArrowLeft } from 'lucide-vue-next';
import { api } from '../api';
import SongActions from '../components/SongActions.vue';
import Artwork from '../components/Artwork.vue';
import Lyrics from '../components/Lyrics.vue';
import CommentSection from '../components/CommentSection.vue';

const route = useRoute();
const player = inject('player');
const song = ref(null);
const error = ref('');
const loading = ref(true);
/** 评论数：由 CommentSection 加载后回传，为 null 时头部不显示，避免先闪一个 0。 */
const commentCount = ref(null);

async function load() {
  loading.value = true;
  error.value = '';
  commentCount.value = null;
  try {
    song.value = await api('/song/public/' + route.params.id);
  } catch (e) {
    song.value = null;
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}
watch(() => route.params.id, load, { immediate: true });

const license = computed(() => openMusic.find(t =>
  t.title === song.value?.songName &&
  t.artist === song.value?.singerName &&
  song.value?.lyric?.includes(t.attribution)));

/** 当前播放的正是这首歌时，歌词才跟着走。 */
const isCurrent = computed(() => player?.current?.value?.id === song.value?.id);
const playing = computed(() => isCurrent.value && !!player?.playing?.value);
const playhead = computed(() => (isCurrent.value ? (player?.time?.value || 0) : 0));

function playIt() {
  if (!player || !song.value) return;
  if (isCurrent.value && playing.value) player.pause();
  else player.play(song.value);
}
function seek(t) {
  if (isCurrent.value) player?.seek?.(t);
}
</script>

<template>
  <RouterLink to="/" class="text-link back"><ArrowLeft :size="16" />返回发现</RouterLink>

  <Loading v-if="loading" variant="detail"/>
  <div v-else-if="error" class="empty-state" role="alert">
    <h1>作品暂不可用</h1>
    <p>{{ error }}</p>
    <button class="button secondary" @click="load">重试</button>
  </div>

  <template v-else-if="song">
    <section class="song-detail">
      <Artwork :song="song" />
      <div>
        <h1>{{ song.songName }}</h1>
        <p class="muted"><RouterLink v-if="song.singerId" :to="'/singer/'+song.singerId">{{song.singerName}}</RouterLink><span v-else>{{song.singerName}}</span> · {{ song.duration }} 秒 · {{ song.playCount }} 次播放<span
            v-if="commentCount !== null"> · {{ commentCount }} 条评论</span></p>
        <button class="button" @click="playIt">
          <Pause v-if="playing" :size="17" fill="currentColor" />
          <Play v-else :size="17" fill="currentColor" />
          {{ playing ? '暂停' : '播放作品' }}
        </button>
      </div>
    </section>

    <section v-if="license" class="music-license" aria-labelledby="license-heading">
      <h2 id="license-heading">开放授权 · 完整音源</h2>
      <p>{{ license.attribution }}</p>
      <p class="muted">音频未剪辑、未重新编码。项目曲库导入，非作者本人投稿。</p>
      <div class="license-links">
        <a :href="license.sourceUrl" target="_blank" rel="noopener noreferrer">原作者与作品来源 ↗</a>
        <a :href="license.licenseUrl" target="_blank" rel="noopener noreferrer">CC BY 4.0 许可证 ↗</a>
        <a :href="'/api' + song.audioUrl" :download="license.slug + '.mp3'">下载完整 MP3</a>
      </div>
    </section>

    <SongActions :song="song" />

    <section class="lyrics">
      <div class="lyric-head">
        <h2>歌词</h2>
        <span class="meta">{{ isCurrent ? '点击任意一行可跳转播放位置' : '播放后歌词会随进度滚动' }}</span>
      </div>
      <Lyrics :lyric="song.lyric" :time="playhead" :active="isCurrent" @seek="seek" />
    </section>

    <CommentSection :song-id="song.id" @total-change="n => (commentCount = n)" />
  </template>
</template>

<style scoped>
.music-license{margin:24px 0;padding:20px;background:#111;border-radius:12px}
.music-license p{font-size:13px;margin-top:10px;overflow-wrap:anywhere}
.license-links{display:flex;flex-wrap:wrap;gap:14px 22px;margin-top:14px;font-size:13px}
.license-links a{text-decoration:underline;text-underline-offset:4px}
.lyric-head{display:flex;align-items:baseline;justify-content:space-between;gap:14px;flex-wrap:wrap}
</style>
