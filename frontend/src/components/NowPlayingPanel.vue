<script setup>
import { computed, ref, onBeforeUnmount, onMounted } from 'vue';
import { X, Play, Pause } from 'lucide-vue-next';
import Lyrics from './Lyrics.vue';
import { media } from '../api';

const props = defineProps({
  song: { type: Object, default: null },
  /** 外部解析好的 LRC 文本。在线音源的歌词不在 song 上，由播放器按歌名去配，这里统一收口。 */
  lyric: { type: String, default: '' },
  lyricStatus: { type: String, default: 'ready' },
  lyricError: { type: String, default: '' },
  time: { type: Number, default: 0 },
  duration: { type: Number, default: 0 },
  playing: { type: Boolean, default: false }
});
const emit = defineEmits(['close', 'seek', 'toggle', 'retry']);

const cover = computed(() => {
  const c = props.song?.coverUrl;
  if (!c) return '';
  return props.song.featured ? c : media(c);
});

const clock = n => {
  const v = Number(n) || 0;
  return `${Math.floor(v / 60)}:${String(Math.floor(v % 60)).padStart(2, '0')}`;
};

const progress = computed(() => {
  if (!props.duration) return 0;
  return Math.min(100, Math.max(0, (props.time / props.duration) * 100));
});

function containTab(event) {
  const items = [...dialog.value.querySelectorAll('button:not([disabled]),input:not([disabled]),a[href]')];
  const first = items[0], last = items.at(-1);
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault(); last?.focus();
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault(); first?.focus();
  }
}

function retryLyrics() {
  closeButton.value?.focus();
  emit('retry');
}

function onSeekInput(e) {
  emit('seek', Number(e.target.value));
}

const dialog = ref(null), closeButton = ref(null);
let savedOverflow = null, returnFocus = null;

onMounted(() => {
  returnFocus = document.activeElement;
  savedOverflow = document.body.style.overflow;
  document.body.style.overflow = 'hidden';
  dialog.value.showModal();
  closeButton.value?.focus();
});
onBeforeUnmount(() => {
  dialog.value?.close();
  if (savedOverflow !== null) document.body.style.overflow = savedOverflow;
  if (returnFocus?.isConnected) returnFocus.focus({ preventScroll: true });
});
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" class="np-panel" aria-label="正在播放与歌词" @cancel.prevent="emit('close')" @keydown.tab="containTab">
      <div class="np-backdrop" aria-hidden="true">
        <img v-if="cover" :src="cover" alt="">
        <span class="np-veil"></span>
      </div>

      <header class="np-head">
        <div class="np-meta">
          <img v-if="cover" class="np-thumb" :src="cover" alt="">
          <div>
            <h2>{{ song?.songName || '正在播放' }}</h2>
            <p>{{ song?.singerName || '' }}</p>
          </div>
        </div>
        <button ref="closeButton" autofocus class="icon-btn np-close" aria-label="关闭歌词" @click="emit('close')"><X :size="20" /></button>
      </header>

      <main class="np-body">
        <p v-if="lyricStatus==='loading'" class="muted" role="status">正在获取歌词…</p>
        <div v-else-if="lyricStatus==='error'" class="np-error"><p role="alert">{{lyricError || '歌词暂时无法加载'}}</p><button class="button secondary" @click="retryLyrics">重新加载歌词</button></div>
        <Lyrics v-else :lyric="lyric || song?.lyric || ''" :time="time" active variant="full" @seek="emit('seek', $event)" />
      </main>

      <footer class="np-foot">
        <button class="np-play" :aria-label="playing ? '暂停' : '播放'" @click="emit('toggle')">
          <Pause v-if="playing" :size="20" fill="currentColor" />
          <Play v-else :size="20" fill="currentColor" />
        </button>
        <span class="np-time">{{ clock(time) }}</span>
        <input class="np-range" type="range" aria-label="播放进度" min="0" :max="duration || 1" step="0.1"
          :value="time" @input="onSeekInput" :style="{ '--np-progress': progress + '%' }">
        <span class="np-time">{{ clock(duration) }}</span>
      </footer>
    </dialog>
  </Teleport>
</template>

<style scoped>
.np-panel {
  position: fixed;
  inset: 0;
  margin: 0;
  border: 0;
  width: 100%;
  max-width: none;
  height: 100dvh;
  max-height: none;
  color: #fff;
  z-index: 95;
  display: grid;
  grid-template-rows: auto minmax(0, 1fr) auto;
  padding: 26px clamp(20px, 5vw, 64px) 30px;
  background: #070707;
  animation: np-in .26s cubic-bezier(.2, .7, .3, 1);
  overflow: hidden;
}

@keyframes np-in {
  from { opacity: 0; transform: translateY(14px) scale(.994); }
  to { opacity: 1; transform: none; }
}

.np-panel:not([open]){display:none}
.np-error{text-align:center;color:var(--muted)}
.np-error .button{margin-top:16px}

.np-backdrop { position: absolute; inset: 0; z-index: 0; overflow: hidden; }
.np-backdrop img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  filter: blur(64px) saturate(1.25) brightness(.55);
  transform: scale(1.25);
}
.np-veil {
  position: absolute;
  inset: 0;
  background:
    radial-gradient(120% 80% at 50% 0%, rgb(0 0 0 / 30%), rgb(0 0 0 / 78%) 55%, #050505 100%);
}

.np-head, .np-body, .np-foot { position: relative; z-index: 1; }

.np-head { display: flex; align-items: center; justify-content: space-between; gap: 18px; }
.np-meta { display: flex; align-items: center; gap: 14px; min-width: 0; }
.np-thumb { width: 52px; height: 52px; border-radius: 10px; object-fit: cover; box-shadow: 0 8px 24px -12px #000; }
.np-meta h2 {
  font-size: 17px;
  font-weight: 600;
  letter-spacing: -.3px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 46vw;
}
.np-meta p { font-size: 12px; color: #a8a8a8; margin-top: 4px; }
.np-close {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: rgb(255 255 255 / 7%);
  color: #fff;
  flex-shrink: 0;
  transition: background .16s ease, transform .16s ease;
}
.np-close:hover { background: rgb(255 255 255 / 14%); transform: rotate(90deg); }

.np-body {
  display: grid;
  width: 100%;
  margin: 0;
  align-items: center;
  justify-items: center;
  min-height: 0;
  overflow: hidden;
  padding: 8px 0;
}
.np-body :deep(.lyric-box) { width: min(760px, 100%); }

.np-foot {
  display: flex;
  align-items: center;
  gap: 14px;
  max-width: 820px;
  width: 100%;
  margin: 0 auto;
  padding-top: 8px;
}
.np-play {
  width: 44px;
  height: 44px;
  min-width: 44px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: var(--accent);
  color: #0a0a0a;
  transition: transform .15s ease, box-shadow .2s ease;
  box-shadow: 0 8px 22px -10px rgb(198 242 78 / 70%);
}
.np-play:hover { transform: scale(1.05); }
.np-play:active { transform: scale(.96); }
.np-time { font-size: 11px; color: #9c9c9c; font-variant-numeric: tabular-nums; min-width: 34px; }

.np-range {
  flex: 1;
  min-width: 0;
  height: 44px;
  appearance: none;
  background: transparent;
  cursor: pointer;
}
.np-range::-webkit-slider-runnable-track{height:4px;border-radius:3px;background:linear-gradient(to right,var(--accent) var(--np-progress,0%),rgb(255 255 255 / 18%) var(--np-progress,0%))}
.np-range::-moz-range-track{height:4px;border-radius:3px;background:linear-gradient(to right,var(--accent) var(--np-progress,0%),rgb(255 255 255 / 18%) var(--np-progress,0%))}
.np-range::-webkit-slider-thumb {
  margin-top: -4px;
  appearance: none;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: var(--accent);
  box-shadow: 0 0 0 4px rgb(198 242 78 / 16%);
}
.np-range::-moz-range-thumb {
  width: 12px;
  height: 12px;
  border: 0;
  border-radius: 50%;
  background: var(--accent);
}

@media (max-width: 800px) {
  .np-panel { padding: 18px 18px calc(20px + env(safe-area-inset-bottom, 0px)); }
  .np-meta h2 { font-size: 15px; max-width: 52vw; }
  .np-thumb { width: 44px; height: 44px; }
  .np-foot { gap: 10px; }
}

@media (prefers-reduced-motion: reduce) {
  .np-panel { animation: none; }
}
</style>
