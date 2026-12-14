<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';import { media } from '../api';
const props=defineProps({song:Object});const variant=computed(()=>Number(props.song?.id||0)%4);
const ready=ref(false);watch(()=>props.song?.coverUrl,()=>{ready.value=false;});
/** 网络慢时 @load 可能迟迟不来，兜底 1.8s 后直接显示，避免卡片一直是色块 */
let timer=null;
function arm(){clearTimeout(timer);timer=setTimeout(()=>ready.value=true,1800);}
watch(()=>props.song?.coverUrl,arm);
onMounted(arm);
onBeforeUnmount(()=>clearTimeout(timer));
</script>
<template><div class="artwork" :class="'art-'+variant"><img v-if="song?.coverUrl" class="art-fade" :class="{ready}" :src="song.featured?song.coverUrl:media(song.coverUrl)" alt="" loading="lazy" @load="ready=true" @error="ready=true"><template v-else><div class="record"><i></i></div><span class="art-label">{{song?.lyric?.startsWith('开放授权音乐')?'CC BY 4.0':'MD / ORIGINALS'}}</span><span class="art-number">0{{variant+1}}</span></template></div></template>
