<script setup>
import { ref, watch } from 'vue';
import { ArrowUpRight, X } from 'lucide-vue-next';
const props = defineProps({ song: { type: Object, required: true }, closable: Boolean });
defineEmits(['close']);
const loaded = ref(false), attempt = ref(0);
watch(() => props.song.id, () => { loaded.value = false; attempt.value = 0; });
function reload() { loaded.value = false; attempt.value++; }
</script>

<template>
  <section class="apple-player" :aria-label="song.title + ' 音源播放器'">
    <div class="section-top"><div><h2>{{ song.title }}</h2><p class="muted">{{ song.artist }} · Apple Music</p></div><button v-if="closable" class="icon-btn" aria-label="关闭音源播放器" @click="$emit('close')"><X :size="20"/></button></div>
    <p v-if="!loaded" class="apple-loading muted" role="status">正在加载音源播放器…</p>
    <iframe :key="song.id + '-' + attempt" :src="song.embedUrl" :title="song.title + ' — Apple Music 官方播放器'" allow="autoplay *; encrypted-media *; fullscreen *" referrerpolicy="strict-origin-when-cross-origin" @load="loaded = true"/>
    <p class="apple-note muted">请使用上方播放键收听。完整歌曲播放取决于 Apple Music 会员、地区及浏览器授权。</p>
    <div class="apple-links"><a :href="song.sourceUrl" target="_blank" rel="noopener noreferrer">在 Apple Music 打开 <ArrowUpRight :size="14"/></a><button @click="reload">重新加载播放器</button></div>
  </section>
</template>

<style scoped>
.apple-player{background:var(--panel);border-radius:12px;padding:22px;min-width:0}.apple-player .section-top{align-items:flex-start;margin-bottom:14px}.apple-player .section-top p{font-size:13px;margin-top:4px}.apple-player iframe{display:block;width:100%;height:175px;border:0;border-radius:10px;background:#181818}.apple-loading{font-size:13px;margin-bottom:12px}.apple-note{font-size:13px;margin:14px 0;line-height:1.75}.apple-links{display:flex;flex-wrap:wrap;align-items:center;gap:14px 22px;font-size:13px}.apple-links a{display:inline-flex;align-items:center;gap:5px}.apple-links a:hover,.apple-links button:hover{text-decoration:underline}.apple-links button{padding:0;color:var(--muted);text-align:left}.apple-links a:focus-visible,.apple-links button:focus-visible{outline:2px solid var(--accent);outline-offset:4px}@media(max-width:520px){.apple-player{padding:18px}.apple-links a,.apple-links button{min-height:36px}}
</style>
