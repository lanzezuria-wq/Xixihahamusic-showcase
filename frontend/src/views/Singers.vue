<script setup>
import {computed, inject, ref, watch} from 'vue';
import {RouterLink,useRoute} from 'vue-router';
import {api,media} from '../api';
import Pager from '../components/Pager.vue';
import Loading from '../components/Loading.vue';
import Artwork from '../components/Artwork.vue';
const route=useRoute(),player=inject('player'),detail=computed(()=>!!route.params.id);
const singer=ref(null),rows=ref([]),total=ref(0),page=ref(1),q=ref(''),loading=ref(true),error=ref('');
let seq=0;
async function load(p=1){
  const run=++seq;page.value=p;loading.value=true;error.value='';
  try{
    let data;
    if(detail.value){
      const artist=await api('/singer/public/'+route.params.id);
      data=await api('/song/public/page?'+new URLSearchParams({singerId:route.params.id,size:12,current:p}));
      if(run!==seq)return;singer.value=artist;
    }else data=await api('/singer/public/page?'+new URLSearchParams({q:q.value,size:12,current:p}));
    if(run!==seq)return;rows.value=data.records;total.value=data.total;
  }catch(e){if(run===seq){error.value=e.message;rows.value=[];singer.value=null;}}
  finally{if(run===seq)loading.value=false;}
}
watch(()=>route.params.id,()=>load(),{immediate:true});
</script>
<template>
  <RouterLink v-if="detail" to="/singers" class="text-link back">返回音乐人</RouterLink>
  <p v-if="error" class="error" role="alert">{{error}} <button class="text-link" @click="load(page)">重试</button></p>
  <Loading v-if="loading" :rows="4"/>
  <template v-else>
    <section v-if="detail&&singer" class="artist-heading">
      <img v-if="singer.singerAvatar" :src="media(singer.singerAvatar)" :alt="singer.singerName+'的头像'">
      <span v-else class="avatar artist-placeholder">{{singer.singerName.slice(0,1)}}</span>
      <div><h1>{{singer.singerName}}</h1><p class="artist-intro">{{singer.introduction||'这位音乐人还没有填写介绍。'}}</p>
      <p class="muted">{{singer.songCount}} 首已发布作品 · {{singer.playCount}} 次播放</p>
      <button class="button" :disabled="!rows.length" @click="player.play(rows[0],rows)">播放本页作品</button></div>
    </section>
    <template v-if="!detail"><div class="page-heading"><div><h1>发现音乐人</h1><p class="muted">认识创作者，听见他们的作品。</p></div></div>
      <form class="filters" @submit.prevent="load(1)"><input v-model="q" aria-label="搜索音乐人" placeholder="搜索艺名" maxlength="100"><button class="button secondary">搜索</button></form>
    </template>
    <p v-if="!rows.length&&!error" class="empty-state">{{detail?'这位音乐人还没有公开作品。':'没有找到音乐人，试试其他艺名。'}}</p>
    <div v-if="detail" class="album-grid"><article v-for="song in rows" :key="song.id" class="album"><div class="album-image"><RouterLink :to="'/song/'+song.id" :aria-label="'查看'+song.songName"><Artwork :song="song"/></RouterLink><button class="album-play" :aria-label="'播放'+song.songName" @click="player.play(song,rows)">播放</button></div><div class="album-info"><RouterLink :to="'/song/'+song.id" class="song-title">{{song.songName}}</RouterLink><span class="meta">{{song.duration}}秒</span></div></article></div>
    <div v-else class="artists-list"><RouterLink v-for="artist in rows" :key="artist.id" :to="'/singer/'+artist.id" class="artist-row">
      <img v-if="artist.singerAvatar" :src="media(artist.singerAvatar)" alt=""><span v-else class="avatar">{{artist.singerName.slice(0,1)}}</span>
      <div><h2>{{artist.singerName}}</h2><p class="muted">{{artist.introduction||'暂无介绍'}}</p><span class="meta">{{artist.songCount}} 首作品 · {{artist.playCount}} 次播放</span></div>
    </RouterLink></div>
    <Pager :page="page" :total="total" :size="12" @change="load"/>
  </template>
</template>
<style scoped>
.artist-heading{display:flex;align-items:center;gap:28px;margin:28px 0 40px}.artist-heading>img,.artist-placeholder{width:160px;height:160px;object-fit:cover;border-radius:50%;flex-shrink:0}.artist-placeholder{font-size:48px}.artist-intro{max-width:65ch;white-space:pre-wrap;overflow-wrap:anywhere}.artist-heading h1{margin-top:0}.artists-list{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:0 32px}.artist-row{display:flex;gap:18px;padding:24px 0;border-bottom:1px solid #252525;min-width:0}.artist-row>img,.artist-row>.avatar{width:64px;height:64px;border-radius:50%;object-fit:cover;flex-shrink:0}.artist-row>div{min-width:0}.artist-row h2{margin:0;font-size:20px}.artist-row p{margin:8px 0;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;overflow-wrap:anywhere}@media(max-width:640px){.artists-list{grid-template-columns:1fr}.artist-heading{align-items:flex-start;flex-direction:column;gap:20px}.artist-heading>img,.artist-placeholder{width:112px;height:112px}}
</style>
