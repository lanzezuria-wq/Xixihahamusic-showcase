<script setup>
import { inject, ref } from 'vue';
import { RouterLink } from 'vue-router';
import { Play, Pause, Music2, Loader2 } from 'lucide-vue-next';
import mvs from '../catalog/mvs.json';

defineProps({ songs: { type: Array, required: true } });
const failedCovers = ref(new Set()), player = inject('player');
const isPlaying = song => player.current.value?.featured && player.current.value.id === song.id && player.playing.value;
const statusOf = song => player.featuredStatus ? player.featuredStatus(song.id) : 'idle';
</script>

<template>
  <section v-if="songs.length" class="featured-songs" aria-labelledby="featured-heading">
    <div class="featured-heading">
      <h2 id="featured-heading">方大同 · 作品精选</h2>
      <p class="muted">{{ songs.length }} 首作品 · 有 MV 的优先听见</p>
    </div>
    <p class="featured-hint">左右滑动，发现更多作品</p>
    <div class="album-grid featured-grid" :class="{'has-lead': songs.length > 1}" :style="{'--featured-rows': Math.max(1, songs.length - 1)}">
      <article v-for="song in songs" :key="song.id" class="album">
        <div class="album-image">
          <RouterLink class="featured-cover artwork" :to="'/track/' + song.id" :aria-label="'查看' + song.title + '的专辑详情'">
            <img v-if="!failedCovers.has(song.id)" :src="song.coverUrl" :alt="song.album + '专辑封面'" loading="lazy" referrerpolicy="no-referrer" @error="failedCovers.add(song.id)">
            <span v-else class="featured-cover-fallback"><Music2 :size="40"/>{{ song.album }}</span>
          </RouterLink>
          <button class="album-play" :disabled="statusOf(song)==='loading'" :aria-busy="statusOf(song)==='loading'"
            :aria-label="(statusOf(song)==='loading'?'正在匹配音源':isPlaying(song)?'暂停':'播放') + song.title" @click.stop="player.playFeatured(song, songs)">
            <Loader2 v-if="statusOf(song)==='loading'" class="spin" :size="18"/>
            <Pause v-else-if="isPlaying(song)" :size="20" fill="currentColor"/>
            <Play v-else :size="20" fill="currentColor"/>
          </button>
        </div>
        <RouterLink class="album-info" :to="'/track/' + song.id">
          <div>
            <span class="song-title featured-title">{{ song.title }}</span>
            <p>{{ song.artist }} · {{ song.album }}</p>
            <small v-if="mvs[song.id] || statusOf(song)==='missing'" class="mv-status" :class="{available:mvs[song.id],unavailable:!mvs[song.id]&&statusOf(song)==='missing'}">{{ mvs[song.id] ? '音源 / MV · 站内播放' : statusOf(song)==='missing' ? '暂无可播放音源' : '音源收听 · 在线匹配' }}</small>
          </div>
          <span class="meta">{{ song.year }}</span>
        </RouterLink>

      </article>
    </div>
  </section>
</template>

<style scoped>
.featured-songs{margin-bottom:40px}
.featured-heading{margin-bottom:20px}
.featured-heading h2{font-size:20px;letter-spacing:-.4px}
.featured-heading p{font-size:13px;margin-top:6px}
.featured-hint{display:none}
.featured-grid{grid-template-columns:minmax(0,300px);gap:8px 28px}
.featured-grid.has-lead{grid-template-columns:minmax(0,300px) minmax(0,1fr)}
.featured-grid .album{position:relative;min-width:0}
.featured-grid.has-lead .album:first-child{grid-row:1 / span var(--featured-rows);align-self:start}
.featured-grid.has-lead .album:not(:first-child){display:grid;grid-template-columns:52px minmax(0,1fr);gap:16px;align-items:center;padding:8px 56px 8px 0;border-bottom:1px solid var(--line)}
.featured-grid.has-lead .album:not(:first-child) .album-image{position:static}
.featured-grid.has-lead .album:not(:first-child) .album-play{right:0;bottom:calc(50% - 22px)}
.featured-grid.has-lead .album:not(:first-child) .album-info{margin-top:0}
.featured-cover img{object-fit:contain}
.featured-cover{display:block;padding:0;width:100%;text-align:left}
.featured-cover-fallback{display:flex;align-items:center;justify-content:center;flex-direction:column;gap:16px;height:100%;color:var(--muted);padding:8px;overflow-wrap:anywhere}
.featured-grid .album-info>div{min-width:0}
.featured-grid .album-info p{white-space:nowrap;overflow:hidden;text-overflow:ellipsis;font-size:13px}
.featured-title{padding:0;text-align:left;font-size:15px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.featured-grid .album:first-child .featured-title{font-size:20px}
.mv-status{display:block;font-size:12px;color:var(--faint);margin-top:6px}
.mv-status.available{color:var(--accent)}
.mv-status.unavailable{color:#c98a5a}
.featured-grid .album-play{width:44px;height:44px}
.album-play .spin{animation:md-spin 1s linear infinite}
@media(max-width:767px){
 .featured-heading{margin-bottom:12px}
 .featured-hint{display:block;font-size:12px;color:var(--faint);margin-bottom:14px}
 .featured-grid,.featured-grid.has-lead{display:flex;gap:16px;overflow-x:auto;scroll-snap-type:x mandatory;padding:4px 4px 14px;margin:0 -4px;scroll-padding-left:4px;scrollbar-width:thin;scrollbar-color:#444 transparent}
 .featured-grid .album,.featured-grid.has-lead .album:not(:first-child){flex:0 0 calc((100% - 16px) / 2);display:block;padding:0;border:0;scroll-snap-align:start}
 .featured-grid.has-lead .album:not(:first-child) .album-image{position:relative}
 .featured-grid.has-lead .album:not(:first-child) .album-play{right:12px;bottom:12px}
 .featured-grid .album-info,.featured-grid.has-lead .album:not(:first-child) .album-info{margin-top:12px}
 .featured-grid .featured-title,.featured-grid .album:first-child .featured-title{font-size:15px}
 .featured-grid .album-info .meta{display:none}
 .featured-grid .album-info p{font-size:12px}
 .featured-grid .album:hover{transform:none}
}
</style>
