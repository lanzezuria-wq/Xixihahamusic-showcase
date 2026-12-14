<script setup>
import {RouterLink} from "vue-router";
import {ref,watch,inject,computed} from 'vue';import{useRoute}from'vue-router';import{Play,ArrowUpRight,RefreshCw,Music2,ChevronLeft,ChevronRight}from'lucide-vue-next';import{api,media,session}from'../api';import Artwork from '../components/Artwork.vue';
import FeaturedSongs from '../components/FeaturedSongs.vue';
import khalilSongs from '../catalog/khalil.json';
import mvs from '../catalog/mvs.json';
const route=useRoute(),player=inject('player'),songs=ref([]),total=ref(0),page=ref(1),sort=ref('latest'),loading=ref(true),error=ref('');let seq=0;
const commentCounts=ref({}),countedIds=new Set();
const featuredSongs=computed(()=>{
 if(sort.value!=='latest'||page.value!==1)return [];
 const q=String(route.query.q||'').trim().toLocaleLowerCase();
 return khalilSongs.filter(s=>[s.title,s.originalTitle,s.artist,'Khalil Fong',s.album,s.originalAlbum].join(' ').toLocaleLowerCase().includes(q))
  .sort((a,b)=>Number(!!mvs[b.id])-Number(!!mvs[a.id]));
});
async function load(){const id=++seq;loading.value=true;error.value='';try{const r=await api('/song/public/page?'+new URLSearchParams({q:route.query.q||'',sort:sort.value,current:page.value,size:12}));if(id===seq){songs.value=r.records;total.value=r.total;loadCounts(r.records.map(s=>s.id));}}catch(e){if(id===seq)error.value=e.message;}finally{if(id===seq)loading.value=false;}}
watch([()=>route.query.q,sort],()=>{page.value=1;load();},{immediate:true});watch(page,load);
/** 一次批量取当前页所有作品的评论数，避免每张卡片单独请求。查过的不再重复查。 */
async function loadCounts(ids){
 const need=[...new Set(ids.map(Number))].filter(id=>id>0&&!countedIds.has(id));
 if(!need.length)return;
 need.forEach(id=>countedIds.add(id));
 try{const r=await api('/comment/public/counts',{method:'POST',body:{songIds:need}});commentCounts.value={...commentCounts.value,...(r?.counts||{})};}
 catch{need.forEach(id=>countedIds.delete(id));}
}
const recommend=ref([]),recommendStrategy=ref(''),searchResult=ref(null);
/** 网易云热歌榜：首页「今天大家在听」用真实榜单，不再只循环站内那几首 */
async function onlineChart(size){
 const r=await api('/song/online/hot?'+new URLSearchParams({chart:'hot',platform:'wyy',page:1}));
 return (r.records||[]).slice(0,size).map(s=>({...s,coverUrl:onlineCover(s),online:true,reason:'热歌榜',detailUrl:'/online',audioUrl:`/song/online/stream/${s.platform}/${s.id}?quality=320`}));
}
async function loadRecommend(){
 if(route.query.q)return;
 try{
  let list=[];
  if(session.user){
   try{const r=await api('/song/recommend/daily?size=8');list=r.records||[];recommendStrategy.value=r.strategy;}catch{list=[];}
  }
  if(list.length<4){
   const chart=await onlineChart(8);
   const mixed=list.length>0;
   list=list.concat(chart).slice(0,8);
   recommendStrategy.value=mixed?'mixed':'chart';
  }
  recommend.value=list;
  loadCounts(list.filter(s=>!s.online).map(s=>s.id));
 }catch{recommend.value=[];}
}
const ranking=ref([]),rankType=ref('week'),rankingLoading=ref(false);
const rankTabs=[{key:'week',label:'周榜'},{key:'rising',label:'飙升榜'},{key:'new',label:'新歌榜'}];
/** 排行榜：三类榜单共用一份渲染，只换排序依据。取 6 条，首页不铺太长。 */
async function loadRanking(){
 if(route.query.q){ranking.value=[];return;}
 rankingLoading.value=true;
 try{const r=await api('/song/public/ranking?'+new URLSearchParams({type:rankType.value,size:6}));ranking.value=r.records||[];loadCounts(ranking.value.map(s=>s.id));}
 catch{ranking.value=[];}
 finally{rankingLoading.value=false;}
}
async function loadSearch(){const q=String(route.query.q||'').trim();if(!q){searchResult.value=null;return;}try{searchResult.value=await api('/song/search?'+new URLSearchParams({q,limit:6}));}catch{searchResult.value=null;}}
/** 顶部搜索同时覆盖在线音源：站内没有的歌，这里也能直接听。 */
const onlineSongs=ref([]),onlineTotal=ref(0),onlineLoading=ref(false);
async function loadOnline(){
 const q=String(route.query.q||'').trim();
 if(!q){onlineSongs.value=[];onlineTotal.value=0;return;}
 onlineLoading.value=true;
 try{const r=await api('/song/online/search?'+new URLSearchParams({q,platform:'wyy',page:1}));
  onlineSongs.value=(r.records||[]).slice(0,8).map(s=>({...s,coverUrl:onlineCover(s)}));
  onlineTotal.value=r.total||0;
 }catch{onlineSongs.value=[];onlineTotal.value=0;}
 finally{onlineLoading.value=false;}
}
const onlineCover=s=>{const u=s.coverUrl||'';if(!u)return '';return '/song/online/cover?src='+encodeURIComponent(u.includes('music.126.net')?u+(u.includes('?')?'&':'?')+'param=300y300':u);};
function playOnline(song){
 const list=onlineSongs.value.map(s=>({...s,online:true,detailUrl:'/online',audioUrl:`/song/online/stream/${s.platform}/${s.id}?quality=320`}));
 player.play(list.find(s=>s.id===String(song.id))||list[0],list);
}
const clock=n=>`${Math.floor((n||0)/60)}:${String(Math.floor((n||0)%60)).padStart(2,'0')}`;
watch(()=>route.query.q,()=>{loadRecommend();loadSearch();loadOnline();loadRanking();},{immediate:true});
watch(rankType,loadRanking);
</script>
<template><div class="page-heading"><div><h1>{{route.query.q?'搜索结果':'发现音乐'}}<span class="heading-dot">.</span></h1><p class="muted">{{route.query.q?'与「'+route.query.q+'」有关的歌曲、音乐人与歌单':'新鲜的声音，值得被听见。'}}</p></div><RouterLink to="/studio" class="text-link">让灵感成为作品 <ArrowUpRight :size="17"/></RouterLink></div>
<section v-if="route.query.q && (onlineLoading || onlineSongs.length)" class="online-search" aria-labelledby="online-heading">
<div class="section-top"><div><h2 id="online-heading">在线音乐</h2><p class="muted rec-sub">来自网易云，点播放直接收听</p></div>
<RouterLink :to="{path:'/online',query:{q:route.query.q}}" class="text-link">查看全部 <ArrowUpRight :size="16"/></RouterLink></div>
<div v-if="onlineLoading" class="album-grid"><div class="skeleton" v-for="i in 4" :key="i"></div></div>
<div v-else class="album-grid"><article v-for="s in onlineSongs" :key="s.platform+s.id" class="album online-card">
<div class="album-image"><Artwork :song="s"/><button class="album-play" :aria-label="'播放'+s.songName" @click="playOnline(s)"><Play :size="20" fill="currentColor"/></button></div>
<div class="album-info"><div><strong class="song-title">{{s.songName}}</strong><p>{{s.singerName}}</p></div><span class="meta">{{clock(s.duration)}}</span></div>
</article></div>
</section>
<FeaturedSongs :songs="featuredSongs"/>
<section v-if="!route.query.q && recommend.length" class="recommend" aria-labelledby="daily-heading">
<div class="section-top"><div><h2 id="daily-heading">{{recommendStrategy==='personalized'?'今日为你推荐':'今天大家在听'}}</h2>
<p class="muted rec-sub">{{recommendStrategy==='personalized'?'按你近 30 天的收听记录挑选，尽量避开已经听过的作品。':recommendStrategy==='mixed'?'按你的口味挑了几首，其余来自网易云热歌榜。':'来自网易云热歌榜，发现此刻的热门旋律。'}}</p></div>
<RouterLink to="/online" class="text-link">更多在线音乐 <ArrowUpRight :size="16"/></RouterLink></div>
<div class="recommend-grid"><article v-for="s in recommend" :key="(s.online?'o':'s')+s.id" class="rec-card">
<RouterLink :to="s.online?'/online':'/song/'+s.id" class="rec-cover" :aria-label="'查看'+s.songName"><Artwork :song="s"/></RouterLink>
<div class="rec-body"><RouterLink :to="s.online?'/online':'/song/'+s.id" class="song-title">{{s.songName}}</RouterLink>
<p class="rec-singer">{{s.singerName}}<span v-if="!s.online&&commentCounts[s.id]" class="cmt-note"> · {{commentCounts[s.id]}} 条评论</span></p><span class="rec-reason">{{s.reason}}</span></div>
<button class="icon-btn rec-play" :aria-label="'播放'+s.songName" @click="player.play(s,recommend)"><Play :size="16" fill="currentColor"/></button>
</article></div>
</section>
<section v-if="!route.query.q && (ranking.length || rankingLoading)" class="ranking" aria-labelledby="ranking-heading">
<div class="section-top"><div><h2 id="ranking-heading">排行榜</h2>
<p class="muted rec-sub">周榜按近 7 天播放次数；飙升榜看比上一个 7 天多涨了多少。</p></div>
<div class="tabs" role="group" aria-label="榜单切换"><button v-for="t in rankTabs" :key="t.key" :class="{active:rankType===t.key}" :aria-pressed="rankType===t.key" @click="rankType=t.key">{{t.label}}</button></div></div>
<ol class="rank-list"><li v-for="(s,i) in ranking" :key="s.id" class="rank-item">
<span class="rank-no" :class="{top:i<3}">{{i+1}}</span>
<RouterLink :to="'/song/'+s.id" class="rank-cover" :aria-label="'查看'+s.songName"><Artwork :song="s"/></RouterLink>
<div class="rank-body"><RouterLink :to="'/song/'+s.id" class="song-title">{{s.songName}}</RouterLink>
<p class="rec-singer">{{s.singerName}}<span v-if="s.weekPlays" class="meta"> · 近 7 天 {{s.weekPlays}} 次</span><span v-if="commentCounts[s.id]" class="cmt-note"> · {{commentCounts[s.id]}} 条评论</span></p></div>
<button class="icon-btn rec-play" :aria-label="'播放'+s.songName" @click="player.play(s,ranking)"><Play :size="16" fill="currentColor"/></button>
</li></ol>
</section>
<div class="section-top"><div class="tabs" role="group" aria-label="作品排序"><button :class="{active:sort==='latest'}" :aria-pressed="sort==='latest'" @click="sort='latest'">新近发布</button><button :class="{active:sort==='popular'}" :aria-pressed="sort==='popular'" @click="sort='popular'">热门作品</button></div><span class="meta">{{total}} 首站内作品</span></div>
<h2 v-if="featuredSongs.length" class="original-heading">站内曲库 · 完整播放</h2>
<div v-if="loading" class="album-grid" aria-label="正在加载音乐"><div class="skeleton" v-for="i in 4" :key="i"></div></div><div v-else-if="error" class="empty-state" role="alert"><RefreshCw/><h2>音乐暂时没连上</h2><p>{{error}}</p><button class="button" @click="load">重新加载</button></div><div v-else-if="!songs.length" class="empty-state"><Music2/><h2>{{route.query.q?(featuredSongs.length?'站内曲库暂无匹配作品':'没有找到这段旋律'):'第一首原创，由你开启'}}</h2><p>{{route.query.q?'试试其他歌曲名或音乐人名称。':'通过歌手入驻，上传作品，审核后就能在这里听见。'}}</p><RouterLink to="/studio" class="button">进入创作者工作室</RouterLink></div>
<template v-else><div class="album-grid"><article v-for="song in songs" :key="song.id" class="album"><div class="album-image"><RouterLink :to="'/song/'+song.id" :aria-label="'查看'+song.songName"><Artwork :song="song"/></RouterLink><button class="album-play" :aria-label="'播放'+song.songName" @click="player.play(song,songs)"><Play :size="20" fill="currentColor"/></button></div><div class="album-info"><div><RouterLink :to="'/song/'+song.id" class="song-title">{{song.songName}}</RouterLink><p>{{song.singerName}}<span v-if="commentCounts[song.id]" class="cmt-note"> · {{commentCounts[song.id]}} 条评论</span></p><small v-if="song.lyric?.startsWith('开放授权音乐')" class="demo-label">开放授权 · 完整版</small><small v-if="song.lyric?.startsWith('演示作品')" class="demo-label">演示作品 · 自生成音频</small></div><span class="meta">{{Math.floor(song.duration/60)}}:{{String(song.duration%60).padStart(2,'0')}}</span></div></article></div><div v-if="total>12" class="pagination"><button class="icon-btn" :disabled="page===1" aria-label="上一页" @click="page--"><ChevronLeft/></button><span>{{page}} / {{Math.ceil(total/12)}}</span><button class="icon-btn" :disabled="page*12>=total" aria-label="下一页" @click="page++"><ChevronRight/></button></div></template>

<template v-if="route.query.q && searchResult && (searchResult.singers.length || searchResult.playlists.length)">
<section v-if="searchResult.singers.length" class="search-group" aria-labelledby="singers-heading">
<div class="section-top"><h2 id="singers-heading">音乐人</h2><span class="meta">{{searchResult.singers.length}} 位</span></div>
<div class="singer-grid"><RouterLink v-for="a in searchResult.singers" :key="a.id" :to="'/singer/'+a.id" class="singer-card">
<span class="avatar singer-avatar">{{a.singerName?.slice(0,1)||'音'}}</span>
<div class="singer-meta"><strong>{{a.singerName}}</strong><p class="meta">{{a.songCount}} 首作品</p></div>
</RouterLink></div>
</section>
<section v-if="searchResult.playlists.length" class="search-group" aria-labelledby="playlists-heading">
<div class="section-top"><h2 id="playlists-heading">歌单</h2><span class="meta">{{searchResult.playlists.length}} 个</span></div>
<div class="playlist-grid"><RouterLink v-for="p in searchResult.playlists" :key="p.id" :to="'/playlist/'+p.id" class="pl-card">
<strong>{{p.playlistName}}</strong><p class="meta">{{p.songCount}} 首 · {{p.ownerName||'匿名用户'}}</p>
<p v-if="p.description" class="pl-desc">{{p.description}}</p>
</RouterLink></div>
</section>
</template>
<div class="discovery-note"><span class="live-dot"></span><span>站内作品经过发布审核；开放授权音乐保留原作者署名。</span><span class="meta">独立创作 / 自由表达</span></div></template>

<style scoped>
.original-heading{margin-bottom:22px}
.recommend{margin-bottom:38px}
.rec-sub{font-size:13px;margin-top:8px}
.recommend-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px 28px}
.rec-card{display:flex;align-items:center;gap:12px;padding:10px 0;border-bottom:1px solid var(--line);min-width:0}
.rec-cover{width:52px;min-width:52px;display:block}
.rec-body{min-width:0;flex:1}
.rec-body .song-title{font-size:13px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;display:block}
.rec-singer{font-size:12px;color:var(--faint);margin-top:4px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.rec-reason{display:inline-block;margin-top:4px;font-size:12px;color:var(--faint);max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.rec-play{width:44px;height:44px;min-width:44px}
.ranking{margin-bottom:38px}
.rank-list{list-style:none;margin:0;padding:0;display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}
.rank-item{display:flex;align-items:center;gap:12px;padding:9px 12px;background:#111;border:1px solid var(--line);border-radius:12px;min-width:0}
.rank-no{width:22px;min-width:22px;text-align:center;font-size:13px;color:var(--faint);font-variant-numeric:tabular-nums}
.rank-no.top{color:var(--accent);font-weight:600}
.rank-cover{width:40px;min-width:40px;display:block}
.rank-body{min-width:0;flex:1}
.rank-body .song-title{font-size:13px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;display:block}
.search-group{margin-top:38px}
.singer-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px}
.singer-card{display:flex;align-items:center;gap:12px;padding:13px 14px;background:#111;border:1px solid var(--line);border-radius:12px;min-width:0}
.singer-card:hover{border-color:#3a3a3a}
.singer-avatar{width:40px;height:40px;min-width:40px;font-size:14px}
.singer-meta{min-width:0}
.singer-meta strong{font-size:13px;font-weight:500;display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.playlist-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px}
.pl-card{padding:14px;background:#111;border:1px solid var(--line);border-radius:12px;min-width:0}
.pl-card:hover{border-color:#3a3a3a}
.pl-card strong{font-size:13px;font-weight:500;display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.pl-desc{font-size:12px;color:var(--faint);margin-top:8px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
@media(max-width:1100px){.recommend-grid{grid-template-columns:repeat(2,minmax(0,1fr))}.singer-grid,.playlist-grid{grid-template-columns:repeat(2,minmax(0,1fr))}}
@media(max-width:900px){.rank-list{grid-template-columns:1fr}}
@media(max-width:640px){.recommend-grid,.singer-grid,.playlist-grid{grid-template-columns:1fr}.recommend-grid{gap:0}.section-top{align-items:flex-start;flex-wrap:wrap}.rec-sub{line-height:1.7}}
</style>
