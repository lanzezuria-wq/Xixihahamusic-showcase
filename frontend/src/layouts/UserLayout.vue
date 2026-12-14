<script setup>
import { computed,ref,provide,onMounted,onUnmounted,watch,nextTick } from 'vue';import {useRouter,useRoute,RouterLink,RouterView} from 'vue-router';
import { Compass,Disc3,Mic2,ShieldCheck,Search,ArrowUpRight,Play,Pause,SkipBack,SkipForward,Volume2,ListMusic,LogOut,Menu,X,Repeat,Repeat1,Shuffle,Radio,Users,Bell,ClipboardList } from 'lucide-vue-next';
import {api,session,adminSession,notify,clearSession,media} from '../api';import Artwork from '../components/Artwork.vue';
import AppleMusicPlayer from '../components/AppleMusicPlayer.vue';
import NowPlayingPanel from '../components/NowPlayingPanel.vue';
import {parseLrc,currentLine} from '../composables/useLrc';
import {useLyrics} from '../composables/useLyrics';
import mvs from '../catalog/mvs.json';
import LoadBar from '../components/LoadBar.vue';
const router=useRouter(),route=useRoute();const audio=ref(),privatePlayback=ref(false),current=ref(null),queue=ref([]),playing=ref(false),time=ref(0),duration=ref(0),volume=ref(.7),unread=ref(null),search=ref(''),queueOpen=ref(false),navOpen=ref(false),playError=ref(''),mode=ref(localStorage.getItem('music.playMode')||'sequence');let blob=null;
const sidebarRef=ref(null),menuButtonRef=ref(null),queuePanelRef=ref(null);
const lyricsOpen=ref(false);
const navMedia=window.matchMedia('(max-width: 800px)'),compactNav=ref(navMedia.matches);
const navModal=computed(()=>compactNav.value&&navOpen.value);
let savedOverflow=null,queueTrigger=null;
function closeNavigation(){navOpen.value=false;}
function syncNavigation(event){compactNav.value=event.matches;if(!event.matches)closeNavigation();}
function restoreScroll(){if(savedOverflow!==null){document.body.style.overflow=savedOverflow;savedOverflow=null;}}
function onLayoutKeydown(event){
 if(event.key==='Escape'){
  if(navModal.value){event.preventDefault();closeNavigation();}
  else if(queueOpen.value){event.preventDefault();queueOpen.value=false;}
  return;
 }
 if(event.key!=='Tab'||!navModal.value)return;
 const items=[...sidebarRef.value.querySelectorAll('a[href],button:not([disabled])')].filter(el=>el.getClientRects().length);
 const first=items[0],last=items.at(-1);
 if(!first)return;
 if(event.shiftKey&&(document.activeElement===first||!sidebarRef.value.contains(document.activeElement))){event.preventDefault();last.focus();}
 else if(!event.shiftKey&&(document.activeElement===last||!sidebarRef.value.contains(document.activeElement))){event.preventDefault();first.focus();}
}
watch(navModal,async open=>{
 if(open){
  savedOverflow=document.body.style.overflow;document.body.style.overflow='hidden';
  await nextTick();if(navModal.value)sidebarRef.value?.querySelector('.nav-close')?.focus();
 }else{
  restoreScroll();await nextTick();
  if(compactNav.value)menuButtonRef.value?.focus();else document.getElementById('main')?.focus({preventScroll:true});
 }
},{flush:'post'});
watch(queueOpen,async open=>{
 if(open){queueTrigger=document.activeElement;await nextTick();if(queueOpen.value)queuePanelRef.value?.querySelector('button')?.focus();}
 else if(queueTrigger?.isConnected)queueTrigger.focus({preventScroll:true});
},{flush:'post'});
const appleSong=ref(null),activePlayback=ref('');
const featuredAudio=song=>({id:song.id,songName:song.title,singerName:song.artist,coverUrl:song.coverUrl,audioUrl:mvs[song.id]?.src,detailUrl:'/track/'+song.id,featured:true});
const visibleSong=computed(()=>appleSong.value?featuredAudio(appleSong.value):current.value);
const clock=n=>`${Math.floor((n||0)/60)}:${String(Math.floor((n||0)%60)).padStart(2,'0')}`;
const {text:lyricText,status:lyricStatus,error:lyricError,retry:retryLyrics}=useLyrics(current,api);
const lyricLines=computed(()=>parseLrc(lyricText.value));
const inlineLyric=computed(()=>current.value&&!appleSong.value?currentLine(lyricLines.value,time.value):null);
/** 点击封面进入全屏歌词；Apple Music 弹窗播放时不接管。 */
function openLyrics(){if(!current.value||appleSong.value)return;queueOpen.value=false;lyricsOpen.value=true;}
function claimPlayback(owner){if(owner!=='native')audio.value?.pause();if(owner!=='apple')appleSong.value=null;activePlayback.value=owner;}
function closeApple(){appleSong.value=null;if(activePlayback.value==='apple')activePlayback.value='';}
function openApple(song){claimPlayback('apple');queueOpen.value=false;appleSong.value=song;}
/** 精选音源解析的会话缓存：key = khalil.json 的 id，value = 命中的在线音源或 null（确认没有）。 */
const featuredCache=new Map(),featuredPending=new Map();
const featuredLoading=ref(''),featuredMiss=ref(new Set());let featuredIntent=0;
const featuredStatus=id=>featuredLoading.value===String(id)?'loading':(featuredMiss.value.has(String(id))?'missing':'idle');
/** 把一个 Apple 目录条目包装成播放器认识的曲目：封面仍用 Apple 的，音频走在线流。 */
function toFeaturedPlayable(track,hit){return{id:track.id,khalilId:String(track.id),songName:track.title,singerName:track.artist,
 coverUrl:track.coverUrl,audioUrl:media(`/song/online/stream/${hit.platform}/${hit.id}?quality=320`),
 detailUrl:'/track/'+track.id,featured:true,online:true,platform:hit.platform,onlineId:hit.id,
 duration:track.duration||0};}
/** 同一首的并发点击只发一次请求；确认「没有」也要缓存，避免每点一次都打上游。 */
async function resolveFeatured(track){
 const key=String(track.id);
 if(featuredCache.has(key))return featuredCache.get(key);
 if(featuredPending.has(key))return featuredPending.get(key);
 featuredLoading.value=key;
 const q=new URLSearchParams({title:track.title,artist:track.artist,album:track.album||'',duration:String(track.duration||0),platform:'kuwo'});
 const task=api('/song/online/match?'+q).then(r=>{
  const hit=r?.matched?r.song:null;featuredCache.set(key,hit);
  if(!hit)featuredMiss.value=new Set(featuredMiss.value).add(key);
  return hit;
 }).finally(()=>{featuredPending.delete(key);if(featuredLoading.value===key)featuredLoading.value='';});
 featuredPending.set(key,task);return task;
}
async function playFeaturedOnline(track,list=[track]){
 const key=String(track.id);
 if(current.value?.khalilId===key&&!appleSong.value&&!featuredLoading.value)return toggle();
 if(featuredLoading.value===key)return;
 const intent=++featuredIntent;claimPlayback('native');
 let hit;try{hit=await resolveFeatured(track);}
 catch{if(intent===featuredIntent)notify('音源解析失败，请稍后再试');return;}
 if(intent!==featuredIntent)return;                     // 已被后一次点击取代，别抢播
 if(!hit){notify('暂无可播放音源');return;}
 const picked=toFeaturedPlayable(track,hit);
 const rest=list.filter(s=>String(s.id)!==key).filter(s=>featuredCache.get(String(s.id)))
  .map(s=>toFeaturedPlayable(s,featuredCache.get(String(s.id))));
 return play(picked,[picked,...rest]);
}
async function playFeatured(song,list=[song]){
 if(!mvs[song.id])return playFeaturedOnline(song,list);  // 没有站内音源 → 去在线音源匹配
 if(current.value?.featured&&current.value.id===song.id&&!appleSong.value)return toggle();
 return play(featuredAudio(song),list.filter(s=>mvs[s.id]).map(featuredAudio));
}
async function play(song,list=[song],privateUrl=null){
 claimPlayback('native');
 if(blob){URL.revokeObjectURL(blob);blob=null;} if(privateUrl)blob=privateUrl;
 privatePlayback.value=!!privateUrl;counted=null;current.value=song;queue.value=privateUrl?[]:list;playError.value='';time.value=0;duration.value=0;
 audio.value.src=privateUrl||(/^\/api\//.test(song.audioUrl||'')||song.featured?song.audioUrl:media(song.audioUrl));audio.value.volume=volume.value;
 await startPlayback(song);
}
/** 播放失败分三种：被新的点击打断（忽略）、在线音源抖动（自动重试一次）、确实放不出来 */
async function startPlayback(song,retry=true){
 playError.value='';
 try{await audio.value.play();}
 catch(e){
  if(e&&e.name==='AbortError')return;
  if(current.value!==song)return;
  if(song.online&&retry){
   playError.value='在线音源有点慢，正在重试…';
   setTimeout(()=>{if(current.value===song){audio.value.load();startPlayback(song,false);}},900);
   return;
  }
  playError.value=song.online?'这首歌的音源暂时取不到，换一首试试':'无法播放，请检查作品状态后重试';
 }
}
function toggle(){if(!current.value)return;if(audio.value.paused){claimPlayback('native');audio.value.play().catch(()=>playError.value='播放失败，请重试');}else audio.value.pause();}
function ended(){if(privatePlayback.value){playing.value=false;return;}if(mode.value==='repeat'){audio.value.currentTime=0;audio.value.play().catch(()=>playError.value='播放失败，请重试');return;}if(mode.value==='shuffle'&&queue.value.length>1){let i=Math.floor(Math.random()*queue.value.length);if(queue.value[i].id===current.value?.id)i=(i+1)%queue.value.length;play(queue.value[i],queue.value);return;}next();}
function cycleMode(){mode.value=mode.value==='sequence'?'shuffle':mode.value==='shuffle'?'repeat':'sequence';localStorage.setItem('music.playMode',mode.value);notify(mode.value==='sequence'?'列表循环':mode.value==='shuffle'?'随机播放':'单曲循环');}
function seek(t){if(!Number.isFinite(t)||!audio.value)return;audio.value.currentTime=Math.max(0,t);time.value=Math.max(0,t);}
function next(offset=1){if(!queue.value.length)return;const i=queue.value.findIndex(s=>s.id===current.value?.id);play(queue.value[(i+offset+queue.value.length)%queue.value.length],queue.value);}
let counted=null;
function onPlaying(){claimPlayback('native');playing.value=true;if(!blob&&current.value&&!current.value.featured&&!current.value.online&&counted!==audio.value.src){counted=audio.value.src;api('/song/public/'+current.value.id+'/play',{method:'POST'}).catch(()=>{});if(session.user)api('/user/history/'+current.value.id,{method:'POST'}).catch(()=>{});}}
function logout(){api('/auth/logout',{method:'POST'}).catch(()=>{}).finally(()=>{clearSession();router.push('/');notify('已退出登录');});}
function reset(){audio.value?.pause();if(audio.value)audio.value.removeAttribute('src');current.value=null;appleSong.value=null;activePlayback.value='';privatePlayback.value=false;queue.value=[];time.value=0;duration.value=0;lyricsOpen.value=false;if(blob)URL.revokeObjectURL(blob);blob=null;counted=null;}
function doSearch(){const q=search.value.trim();if(route.path==='/online')return router.push({path:'/online',query:q?{q}:{}});router.push({path:'/',query:q?{q}:{}});}
let unreadTimer;async function refreshUnread(){if(!session.user){unread.value=null;return;}try{unread.value=await api('/notice/unread-count');}catch{unread.value=null;}}
watch(()=>session.user?.token,refreshUnread);
provide('player',{play,playFeatured,playFeaturedOnline,featuredStatus,featuredLoading,openApple,claimPlayback,activePlayback,current,playing,pause:()=>audio.value?.pause(),stop:reset,time,duration,seek,mode,cycleMode,next});watch(()=>route.fullPath,()=>{navOpen.value=false;search.value=route.query.q||'';});
onMounted(async()=>{navMedia.addEventListener('change',syncNavigation);document.addEventListener('keydown',onLayoutKeydown);window.addEventListener('music-logout',reset);window.addEventListener('music-notices-changed',refreshUnread);refreshUnread();unreadTimer=setInterval(refreshUnread,30000);if(session.user){try{const me=await api('/user/me');Object.assign(session.user,me);}catch(e){notify(e.message);}}});
onUnmounted(()=>{navMedia.removeEventListener('change',syncNavigation);document.removeEventListener('keydown',onLayoutKeydown);restoreScroll();clearInterval(unreadTimer);window.removeEventListener('music-notices-changed',refreshUnread);reset();window.removeEventListener('music-logout',reset);if(blob)URL.revokeObjectURL(blob);});
</script>
<template>
<a href="#main" class="skip-link" :inert="navModal">跳到主内容</a>
<LoadBar/>
<div class="shell user-shell">
 <button v-if="navModal" class="nav-backdrop" tabindex="-1" aria-label="关闭导航遮罩" @click="closeNavigation"></button>
 <aside id="user-navigation" ref="sidebarRef" class="sidebar" :class="{open:navModal}" :inert="compactNav&&!navOpen" :role="navModal?'dialog':undefined" :aria-modal="navModal?true:undefined" aria-label="音乐导航">
 <div class="nav-mobile-heading"><strong>悦享音乐</strong><button class="icon-btn nav-close" aria-label="关闭导航" @click="closeNavigation"><X :size="21"/></button></div><RouterLink to="/" class="brand" aria-label="悦享音乐首页"><span class="brand-icon"><Disc3 :size="23"/></span><span>悦享音乐<small>MUSIC DREAMER</small></span></RouterLink>
 <div class="nav-label">音乐空间</div>
 <nav aria-label="主导航">
  <div class="nav-group" role="group" aria-label="发现音乐">
   <RouterLink to="/" exact-active-class="selected"><Compass :size="19"/>发现音乐</RouterLink>
   <RouterLink to="/singers" active-class="selected"><Users :size="19"/>发现音乐人</RouterLink>
   <RouterLink to="/playlists" active-class="selected"><Disc3 :size="19"/>发现歌单</RouterLink>
   <RouterLink to="/online" active-class="selected"><Radio :size="19"/>在线音乐</RouterLink>
  </div>
  <div class="nav-group" role="group" aria-label="我的音乐">
   <RouterLink to="/library" active-class="selected"><ListMusic :size="19"/>我的音乐库</RouterLink>
   <RouterLink to="/messages" active-class="selected"><Bell :size="19"/>消息中心 <span v-if="unread" class="badge">{{unread}}</span></RouterLink>
  </div>
  <div class="nav-group" role="group" aria-label="创作与审核">
   <RouterLink to="/studio" active-class="selected"><Mic2 :size="19"/>创作者工作室</RouterLink>
   <RouterLink to="/audits" active-class="selected"><ClipboardList :size="19"/>我的审核记录</RouterLink>
   <RouterLink :to="adminSession.user?'/admin':'/admin/login'" active-class="selected"><ShieldCheck :size="19"/>审核工作台</RouterLink>
  </div>
 </nav>
 <div class="side-note"><span class="live-dot"></span> 为每一种灵感留声<RouterLink to="/studio">发布我的作品 <ArrowUpRight :size="16"/></RouterLink></div>
 <div class="side-footer">音乐，属于每个人。<br><span>悦享音乐 · 课程演示版</span></div></aside>
 <header class="topbar" :inert="navModal"><button ref="menuButtonRef" class="icon-btn mobile-menu" @click="navOpen=!navOpen" :aria-expanded="navModal" aria-controls="user-navigation" aria-label="打开导航"><Menu :size="21"/></button><form class="search" @submit.prevent="doSearch"><Search :size="18"/><input v-model="search" aria-label="搜索歌曲或音乐人" placeholder="搜索歌曲、音乐人" maxlength="100"><button v-if="search" type="button" class="icon-btn" @click="search='';doSearch()" aria-label="清空搜索"><X :size="15"/></button></form><div class="account"><template v-if="session.user"><RouterLink to="/profile" class="account-profile" active-class="profile-selected" aria-label="进入个人中心" title="个人中心"><img v-if="session.user.avatar" class="avatar" :src="media(session.user.avatar)+'?v='+encodeURIComponent(session.user.avatarRevision||session.user.updateTime||'')" alt=""><span v-else class="avatar">{{session.user.nickname?.slice(0,1)||'悦'}}</span><span class="profile-copy"><span class="account-name">{{session.user.nickname||session.user.username}}</span><span class="profile-entry">个人中心</span></span></RouterLink><button class="icon-btn" @click="logout" aria-label="退出登录"><LogOut :size="18"/></button></template><RouterLink v-else to="/login" class="button small">登录 / 注册</RouterLink></div></header>
 <main id="main" tabindex="-1" :inert="navModal"><RouterView v-slot="{Component}"><Transition name="page" mode="out-in"><component :is="Component"/></Transition></RouterView></main>
</div>

<div v-if="queueOpen" id="playback-queue" ref="queuePanelRef" class="queue-panel" role="region" aria-label="接下来播放" :inert="navModal"><div class="section-top"><h2>接下来播放</h2><button class="icon-btn" aria-label="关闭播放队列" @click="queueOpen=false"><X/></button></div><p v-if="!queue.length" class="muted">选择一首作品，开启今天的音乐。</p><button v-for="(song,i) in queue" :key="song.id" class="queue-row" @click="play(song,queue)"><span class="muted">{{String(i+1).padStart(2,'0')}}</span><span>{{song.songName}}<small>{{song.singerName}}</small></span><span v-if="current?.id===song.id" class="green">播放中</span></button></div>
<div v-if="appleSong" class="apple-popover" :inert="navModal"><AppleMusicPlayer :song="appleSong" closable @close="closeApple"/></div>
<footer class="player user-player" aria-label="音乐播放器" :inert="navModal"><div class="now-playing"><button class="np-cover" type="button" :disabled="!current||!!appleSong" aria-label="查看歌词" title="查看歌词" @click="openLyrics"><Artwork :song="visibleSong"/><span class="np-cover-hint" aria-hidden="true">歌词</span></button><div><RouterLink v-if="visibleSong&&(appleSong||!privatePlayback)" :to="visibleSong.detailUrl||'/song/'+visibleSong.id">{{visibleSong.songName}}</RouterLink><strong v-else>{{visibleSong?.songName||'今天，想听点什么？'}}</strong><small>{{appleSong?'Apple Music 官方音源':(playError || visibleSong?.singerName || '发现一首属于你的原创')}}</small></div></div><div v-if="!appleSong" class="playback"><div class="transport"><button class="icon-btn" :disabled="!queue.length" aria-label="上一首" @click="next(-1)"><SkipBack :size="18"/></button><button class="play-button" :disabled="!current" :aria-label="playing?'暂停':'播放'" @click="toggle"><Pause v-if="playing" :size="19" fill="currentColor"/><Play v-else :size="19" fill="currentColor"/></button><button class="icon-btn" :disabled="!queue.length" aria-label="下一首" @click="next()"><SkipForward :size="18"/></button><button class="icon-btn" :aria-label="mode==='sequence'?'列表循环':mode==='shuffle'?'随机播放':'单曲循环'" :title="mode==='sequence'?'列表循环':mode==='shuffle'?'随机播放':'单曲循环'" @click="cycleMode"><Shuffle v-if="mode==='shuffle'" :size="17"/><Repeat1 v-else-if="mode==='repeat'" :size="17"/><Repeat v-else :size="17"/></button><button class="icon-btn mobile-queue" :aria-expanded="queueOpen" aria-controls="playback-queue" aria-label="播放队列" @click="queueOpen=!queueOpen"><ListMusic :size="18"/></button></div><div v-if="inlineLyric" class="player-lyric" aria-label="当前歌词"><span :key="inlineLyric.text">{{inlineLyric.text}}</span></div><div class="timeline"><span>{{clock(time)}}</span><input type="range" aria-label="播放进度" min="0" :max="duration||1" step="0.1" :value="time" :disabled="!current" @input="audio.currentTime=Number($event.target.value)"><span>{{clock(duration)}}</span></div></div><div v-if="!appleSong" class="player-tools"><Volume2 :size="18"/><input type="range" aria-label="音量" min="0" max="1" step=".01" v-model="volume" @input="audio.volume=Number(volume)"><button class="icon-btn" :aria-expanded="queueOpen" aria-controls="playback-queue" aria-label="播放队列" @click="queueOpen=!queueOpen"><ListMusic :size="20"/></button></div><p v-if="appleSong" class="apple-footer-note">使用音源播放器中的播放、进度与音量控制</p><audio ref="audio" @playing="onPlaying" @pause="playing=false" @timeupdate="time=audio.currentTime" @loadedmetadata="duration=audio.duration" @ended="ended" @error="playError='音频不可用，作品可能已下架';playing=false"></audio></footer>
<NowPlayingPanel v-if="lyricsOpen&&current&&!appleSong" :song="current" :lyric="lyricText" :lyric-status="lyricStatus" :lyric-error="lyricError" :time="time" :duration="duration" :playing="playing" @close="lyricsOpen=false" @seek="seek" @toggle="toggle" @retry="retryLyrics"/>
</template>

<style scoped>
.user-shell .sidebar{overflow-y:auto;overscroll-behavior:contain}
.user-shell .nav-label{margin-top:34px;font-size:12px}
.nav-group{display:grid;gap:4px}
.nav-group+.nav-group{margin-top:12px;padding-top:12px;border-top:1px solid var(--line)}
.nav-group a{min-height:44px;font-size:13px;padding:11px 12px}
.nav-group a svg{flex-shrink:0}
.user-shell .side-note{margin-top:28px;font-size:12px}
.side-note a{min-height:44px}
.nav-mobile-heading,.nav-backdrop{display:none}
.account-profile{display:flex;align-items:center;gap:10px;min-height:44px}
.account-profile img{object-fit:cover}
.profile-copy{display:grid;gap:3px;line-height:1.4}
.profile-entry{font-size:12px;color:var(--muted);white-space:nowrap}
.account-profile:hover .profile-entry,.profile-selected .profile-entry{color:var(--accent)}
.topbar .icon-btn{width:44px;height:44px}
.user-player .transport .icon-btn,.user-player .play-button{width:44px;height:44px}
.user-player .transport{gap:8px;margin-bottom:0}
.user-player .now-playing strong,.user-player .now-playing a{font-size:13px}
.user-player .now-playing small{font-size:12px}
.user-player .timeline input{height:24px}
/* 封面可点击：进入全屏歌词 */
.np-cover{position:relative;width:52px;min-width:52px;padding:0;border-radius:7px;overflow:hidden;line-height:0;display:block;flex-shrink:0}
.np-cover:disabled{cursor:default}
.np-cover .artwork{width:100%;border-radius:0}
.np-cover:not(:disabled):hover .artwork>img{transform:scale(1.07)}
.np-cover-hint{position:absolute;inset:0;display:grid;place-items:center;font-size:11px;line-height:1;color:#fff;background:rgb(0 0 0 / 52%);opacity:0;transition:opacity .18s ease;letter-spacing:.5px}
.np-cover:not(:disabled):hover .np-cover-hint,.np-cover:not(:disabled):focus-visible .np-cover-hint{opacity:1}
/* 进度条上方的当前歌词：单行轮播，切换时轻微上移淡入 */
.player-lyric{height:20px;display:flex;align-items:center;justify-content:center;overflow:hidden;margin-top:-2px}
.player-lyric span{font-size:12px;line-height:20px;color:var(--accent);white-space:nowrap;overflow:hidden;text-overflow:ellipsis;max-width:100%;animation:lyric-in .28s cubic-bezier(.2,.7,.3,1)}
@keyframes lyric-in{from{opacity:0;transform:translateY(8px)}to{opacity:1;transform:none}}
@media(max-width:520px){.player-lyric{display:none}}
@media(prefers-reduced-motion:reduce){.player-lyric span{animation:none}}
.apple-popover{position:fixed;right:24px;bottom:108px;width:560px;max-width:calc(100vw - 32px);max-height:calc(100dvh - 132px);overflow:auto;z-index:55;border:1px solid #333;border-radius:12px;background:#111}
.apple-footer-note{grid-column:2/-1;text-align:right;color:var(--muted);font-size:13px}
@media(max-height:850px){.user-shell .side-note{display:none}.user-shell .side-footer{padding-top:18px}}
@media(max-width:800px){
 .nav-backdrop{display:block;position:fixed;inset:0;z-index:70;background:rgb(0 0 0 / 65%);border-radius:0}
 .user-shell .sidebar.open{top:0;bottom:0;width:min(300px,calc(100vw - 48px));z-index:80;padding:18px 20px}
 .nav-mobile-heading{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:14px}
 .nav-mobile-heading strong{font-size:18px}
 .nav-close{width:44px;height:44px}
 .user-shell .sidebar .nav-label{margin-top:10px}
 .user-shell .side-footer{padding-bottom:12px}
}
@media(max-width:520px){
 .user-shell{padding-bottom:calc(176px + env(safe-area-inset-bottom,0px))}
 .user-player{height:calc(160px + env(safe-area-inset-bottom,0px));padding:10px 16px calc(44px + env(safe-area-inset-bottom,0px));display:flex;flex-direction:column;align-items:stretch;gap:6px}
 .user-player .now-playing{min-height:44px;gap:12px}
 .user-player .playback{width:100%;position:static}
 .user-player .transport{gap:12px;margin:0;justify-content:center}
 .user-player .transport .icon-btn,.user-player .play-button{width:44px;height:44px;min-width:44px}
 .user-player .timeline{bottom:calc(4px + env(safe-area-inset-bottom,0px));left:16px;right:16px;min-height:44px;font-size:12px}
 .user-player .timeline input{height:44px;margin:0}
 .queue-panel{bottom:calc(172px + env(safe-area-inset-bottom,0px));max-height:calc(100dvh - 200px)}
 .apple-popover{right:16px;bottom:calc(172px + env(safe-area-inset-bottom,0px));max-height:calc(100dvh - 200px)}
 .apple-footer-note{font-size:12px;text-align:left;line-height:1.6}
 .profile-copy .account-name{display:none}
 .account-profile{gap:0}
 .profile-copy{display:none}
}
</style>
