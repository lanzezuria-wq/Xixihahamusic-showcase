<script setup>
import { computed, ref, watch, onMounted, onBeforeUnmount, nextTick } from 'vue';
import { parseLrc, activeIndex } from '../composables/useLrc';

const props = defineProps({
  lyric: { type: String, default: '' },
  time: { type: Number, default: 0 },
  active: { type: Boolean, default: false },
  /** inline：详情页里的小字歌词；full：全屏歌词面板里的大字歌词 */
  variant: { type: String, default: 'inline' }
});
const emit = defineEmits(['seek']);
const box = ref(null);

const lines = computed(() => parseLrc(props.lyric));
const plain = computed(() => lines.value.length < 2);

const index = computed(() => {
  if (!props.active || plain.value) return -1;
  return activeIndex(lines.value, props.time);
});

function scrollCurrent(behavior = 'smooth') {
  if (!box.value) return;
  const el = box.value.querySelector('.line.on');
  box.value.scrollTo({
    top: el ? Math.max(0, el.offsetTop - box.value.clientHeight / 2 + el.offsetHeight / 2) : 0,
    behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : behavior
  });
}
watch([index, lines], () => scrollCurrent(), { flush: 'post' });
// 窗口变化会改变字号和留白，即使当前行号不变也要重新定位。
const onResize = () => scrollCurrent('auto');
onMounted(async () => {
  window.addEventListener('resize', onResize);
  await nextTick();
  scrollCurrent('auto');
});
onBeforeUnmount(() => window.removeEventListener('resize', onResize));
</script>

<template>
  <div ref="box" class="lyric-box" :class="[plain ? 'plain' : '', 'v-' + variant]">
    <p v-if="plain" class="lyric-plain">
      {{ lyric || '把想说的话，交给旋律。此作品暂未提供歌词。' }}
    </p>
    <template v-else>
      <button v-for="(line, i) in lines" :key="i" class="line" :class="{ on: i === index, past: i < index }"
        :aria-current="i === index ? 'true' : undefined" @click="emit('seek', line.t)">
        {{ line.text }}
      </button>
    </template>
  </div>
</template>

<style scoped>
.lyric-box{position:relative;max-height:380px;overflow:auto;scrollbar-width:thin;margin-top:16px}
.lyric-box.plain{max-height:none;overflow:visible}
.lyric-plain{white-space:pre-wrap;overflow-wrap:anywhere;line-height:2.3;font-size:13px;color:var(--muted);margin:0}
.line{display:block;width:100%;text-align:left;padding:9px 0;font-size:14px;line-height:1.75;color:var(--muted);transition:color .18s,transform .18s,opacity .18s}
.line:hover{color:#fff}
.line.past{color:#6e6e6e}
.line.on{color:var(--accent);transform:translateX(4px);font-weight:500}
.line:focus-visible{outline:2px solid var(--accent);outline-offset:3px}
.lyric-hint{font-size:12px;color:var(--faint);margin-top:10px}

/* 全屏面板：字号放大、行距拉开，非当前行降低存在感，突出正在唱的那一句 */
.v-full{margin-top:0;max-height:min(48vh,440px);overflow:auto;text-align:center;scrollbar-width:none;padding:26vh 0}
.v-full::-webkit-scrollbar{display:none}
.v-full .line{text-align:center;font-size:20px;line-height:1.6;padding:11px 12px;border-radius:10px;color:#8f8f8f;opacity:.55;transform:none;transition:color .25s,opacity .25s,transform .25s}
.v-full .line:hover{color:#dcdcdc;opacity:.85;background:rgb(255 255 255 / 4%)}
.v-full .line.past{color:#6a6a6a;opacity:.4}
.v-full .line.on{color:var(--accent);opacity:1;font-weight:600;transform:scale(1.06)}
.v-full .lyric-plain{text-align:center;font-size:16px;color:#9a9a9a}
@media(max-width:800px){
  .v-full .line{font-size:17px;padding:9px 10px}
}
</style>
