<script setup>
import Loading from '../components/Loading.vue';
import{ref,onMounted,onUnmounted,inject}from'vue';import{Upload,Plus,RefreshCw,Mic2,ArrowRight}from'lucide-vue-next';import{api,notify,privateMedia,protectedMedia}from'../api';
const player=inject('player'),singer=ref(null),songs=ref([]),loading=ref(true),busy=ref(false),error=ref(''),editing=ref(null),showForm=ref(false),audioFile=ref(null),coverFile=ref(null),audioInput=ref(null),coverInput=ref(null),uploading=ref('');
const stats=ref({}),profileOpen=ref(false),avatarFile=ref(null),avatarUrl=ref(''),confirmDelete=ref(null);let loadSeq=0;
const application=ref({singerName:'',introduction:''}),form=ref({songName:'',audioFileId:null,coverFileId:null,duration:0,lyric:''});
const states=['待审核','已发布','已下架','未通过'];
async function load(){
 const run=++loadSeq;loading.value=true;error.value='';
 try{
  const [artist,works,counts]=await Promise.all([api('/singer/me'),api('/song/mine'),api('/song/mine/stats')]);
  if(run!==loadSeq)return;singer.value=artist;songs.value=works;stats.value=counts;
  if(artist)application.value={singerName:artist.singerName,introduction:artist.introduction};
  if(avatarUrl.value)URL.revokeObjectURL(avatarUrl.value);avatarUrl.value='';
  if(artist?.singerAvatar){
   const url=await protectedMedia(artist.singerAvatar);
   if(run===loadSeq)avatarUrl.value=url;else URL.revokeObjectURL(url);
  }
 }catch(e){if(run===loadSeq)error.value=e.message;}finally{if(run===loadSeq)loading.value=false;}
}
async function saveProfile(){
 busy.value=true;error.value='';
 try{await api('/singer/profile',{method:'PUT',body:application.value});profileOpen.value=false;notify('音乐人资料已保存，修改艺名后需重新审核');await load();}
 catch(e){error.value=e.message;}finally{busy.value=false;}
}
async function saveAvatar(){
 if(!avatarFile.value)return;busy.value=true;error.value='';
 try{const body=new FormData();body.append('file',avatarFile.value);await api('/singer/avatar',{method:'POST',body});avatarFile.value=null;notify('音乐人头像已更新');await load();}
 catch(e){error.value=e.message;}finally{busy.value=false;}
}
async function deleteSong(){
 const song=confirmDelete.value;if(!song)return;busy.value=true;error.value='';
 try{await api('/song/'+song.id,{method:'DELETE'});if(player.current.value?.id===song.id)player.stop();confirmDelete.value=null;notify('作品已删除');await load();}
 catch(e){error.value=e.message;}finally{busy.value=false;}
}
async function apply(){busy.value=true;error.value='';try{await api('/singer/save',{method:'POST',body:application.value});notify('入驻申请已提交，请等待审核');await load();}catch(e){error.value=e.message;}finally{busy.value=false;}}
function edit(song=null){editing.value=song?.id||null;form.value=song?{songName:song.songName,audioFileId:song.audioFileId,coverFileId:song.coverFileId,duration:song.duration,lyric:song.lyric||''}:{songName:'',audioFileId:null,coverFileId:null,duration:0,lyric:''};audioFile.value=null;coverFile.value=null;showForm.value=true;error.value='';}
function selectAudio(e){audioFile.value=e.target.files[0]||null;}
async function upload(file,type){const data=new FormData();data.append('file',file);return await api('/file/upload/'+type,{method:'POST',body:data});}
async function getDuration(file){return await new Promise((resolve,reject)=>{const a=new Audio(),url=URL.createObjectURL(file);const stop=()=>{URL.revokeObjectURL(url);a.removeAttribute('src');};a.onloadedmetadata=()=>{const n=Math.round(a.duration);stop();Number.isFinite(n)&&n>0?resolve(n):reject(new Error('无法读取音频时长'));};a.onerror=()=>{stop();reject(new Error('音频无法解析，请选择有效MP3或WAV'));};a.src=url;});}
async function submit(){busy.value=true;error.value='';try{if(audioFile.value){form.value.duration=await getDuration(audioFile.value);uploading.value='正在上传音频…';form.value.audioFileId=(await upload(audioFile.value,'song')).id;audioFile.value=null;}if(coverFile.value){uploading.value='正在上传封面…';form.value.coverFileId=(await upload(coverFile.value,'image')).id;coverFile.value=null;}if(!form.value.audioFileId)throw new Error('请选择音频文件');uploading.value='正在提交审核…';await api(editing.value?'/song/'+editing.value:'/song/submit',{method:editing.value?'PUT':'POST',body:form.value});showForm.value=false;notify('作品已提交审核');await load();}catch(e){error.value=e.message;}finally{busy.value=false;uploading.value='';}}
async function withdraw(song){busy.value=true;try{await api('/song/'+song.id+'/withdraw',{method:'POST'});if(player.current.value?.id===song.id)player.stop();notify('作品已下架');await load();}catch(e){error.value=e.message;}finally{busy.value=false;}}
async function preview(song){try{await player.play(song,[song],await privateMedia(song.audioFileId));}catch(e){error.value=e.message;}}
onMounted(load);onUnmounted(()=>{loadSeq++;if(avatarUrl.value)URL.revokeObjectURL(avatarUrl.value);});
</script>
<template><div class="page-heading"><div><h1>创作者工作室<span class="heading-dot">.</span></h1><p class="muted">让未被听见的灵感，有一个开始。</p></div><button v-if="singer?.status===1&&!showForm" class="button" @click="edit()"><Plus :size="17"/>发布作品</button></div><p v-if="error" class="error" role="alert">{{error}} <button v-if="loading" @click="load">重试</button></p><Loading v-if="loading" :rows="4"/>
<template v-else-if="singer?.status!==1"><div class="workflow"><span class="active">01 提交入驻</span><span :class="{active:singer?.status===0}">02 管理员审核</span><span>03 发布作品</span></div><section v-if="singer?.status===0" class="panel pending"><span class="status pending-status">入驻审核中</span><h2>{{singer.singerName}}，你的声音值得期待。</h2><p class="muted">申请已送达审核工作台，通过后即可上传作品。</p><button class="button secondary" @click="load"><RefreshCw :size="16"/>刷新审核结果</button></section><form v-else class="panel creator-apply" @submit.prevent="apply"><Mic2 :size="26"/><h2>{{singer?.status===2?'修改入驻申请':'成为悦享音乐人'}}</h2><p class="muted">分享原创作品，从介绍自己开始。</p><p v-if="singer?.status===2" class="error">审核未通过：{{singer.reviewReason}}</p><label>艺名<input v-model="application.singerName" required maxlength="50" placeholder="你的创作名字"></label><label>创作介绍<textarea v-model="application.introduction" required maxlength="1000" rows="5" placeholder="介绍你的音乐风格、创作经历或想表达的故事"></textarea></label><button class="button" :disabled="busy">{{busy?'提交中…':singer?'重新提交申请':'提交入驻申请'}}<ArrowRight :size="17"/></button></form></template>
<template v-else><div class="studio-identity"><span class="live-dot"></span><strong>{{singer.singerName}}</strong><span class="meta">认证音乐人</span><span class="meta">{{songs.length}} 首作品</span><button class="text-link" :disabled="busy" @click="profileOpen=!profileOpen">音乐人资料</button></div>
<dl class="studio-stats"><div><dt>待审核</dt><dd>{{stats.pending||0}}</dd></div><div><dt>已发布</dt><dd>{{stats.published||0}}</dd></div><div><dt>已下架</dt><dd>{{stats.offline||0}}</dd></div><div><dt>未通过</dt><dd>{{stats.rejected||0}}</dd></div><div><dt>累计播放</dt><dd>{{stats.playCount||0}}</dd></div></dl>
<section v-if="profileOpen" class="panel studio-profile"><h2>音乐人资料</h2>
<p class="muted">简介修改直接生效。修改艺名后需重新审核，审核期间作品暂不公开。</p>
<form @submit.prevent="saveProfile"><label>艺名<input v-model="application.singerName" required maxlength="50"></label><label>创作介绍<textarea v-model="application.introduction" maxlength="1000" rows="4"></textarea></label><button class="button secondary" :disabled="busy">保存音乐人资料</button></form>
<form @submit.prevent="saveAvatar"><img v-if="avatarUrl" :src="avatarUrl" alt="我的音乐人头像" class="studio-avatar"><label>音乐人头像<input type="file" accept=".png,.jpg,.jpeg" @change="avatarFile=$event.target.files[0]||null"></label><p class="muted">PNG或JPG，最大5MB。通过审核的音乐人头像会公开展示。</p><button class="button secondary" :disabled="busy||!avatarFile">更新音乐人头像</button></form></section>
<section v-if="confirmDelete" class="panel confirm-box"><h2>删除作品</h2><p>确定删除“{{confirmDelete.songName}}”？删除后不会再显示在你的作品中，原音频保留用于追溯。</p><div class="row-actions"><button class="button" :disabled="busy" @click="deleteSong">确认删除作品</button><button class="text-link" :disabled="busy" @click="confirmDelete=null">取消</button></div></section>
<form v-if="showForm" class="panel upload-form" @submit.prevent="submit"><div class="section-top"><h2>{{editing?'编辑并重新审核':'发布新作品'}}</h2><button type="button" class="text-link" :disabled="busy" @click="showForm=false">取消</button></div><p class="muted">{{editing?'修改后将重新进入审核，原作品会停止公开播放。':'确认拥有发布权后提交，审核通过即可被听见。'}}</p><div class="form-columns"><div><label>作品名称<input v-model="form.songName" required maxlength="100" placeholder="为这段旋律取个名字"></label><label>歌词 / 作品说明<textarea v-model="form.lyric" maxlength="20000" rows="6" placeholder="可选，填写歌词或创作说明"></textarea></label></div><div><label class="file-zone"><Upload :size="24"/><strong>{{audioFile?.name||(form.audioFileId?'已保留上传音频，点击更换':'选择音频文件')}}</strong><span>MP3 / WAV · 最大50MB</span><input ref="audioInput" type="file" accept=".mp3,.wav" :required="!form.audioFileId" @change="selectAudio"></label><label class="file-zone compact"><Plus :size="20"/><strong>{{coverFile?.name||(form.coverFileId?'已保留封面，点击更换':'添加作品封面（可选）')}}</strong><span>PNG / JPG · 最大5MB</span><input ref="coverInput" type="file" accept=".png,.jpg,.jpeg" @change="coverFile=$event.target.files[0]"></label></div></div><label class="checkbox"><input type="checkbox" required>我确认拥有音频与封面的发布权，同意提交审核。</label><button class="button" :disabled="busy">{{busy?uploading:'提交作品审核'}}<ArrowRight v-if="!busy" :size="17"/></button></form>
<section v-else><div class="section-top"><h2>我的作品</h2><span class="meta">审核结果会显示在作品中</span></div><div v-if="!songs.length" class="empty-state"><Upload/><h2>你的第一首作品，即将登场</h2><p>上传音频，写下故事，然后把剩下的交给音乐。</p><button class="button" @click="edit()">上传作品</button></div><div v-for="song in songs" :key="song.id" class="work-row"><div class="work-name"><strong>{{song.songName}}</strong><small v-if="song.reviewReason" class="error-text">审核说明：{{song.reviewReason}}</small><small v-else class="muted">{{song.singerName}} · {{song.duration}}秒</small></div><span class="status" :class="'status-'+song.status">{{states[song.status]}}</span><div class="row-actions"><button class="text-link" @click="preview(song)" :aria-label="'试听'+song.songName">试听</button><button class="text-link" :disabled="busy" @click="edit(song)">编辑</button><button v-if="song.status===1" class="text-link" :disabled="busy" @click="withdraw(song)">下架</button><button v-else class="text-link" :disabled="busy" @click="confirmDelete=song">删除</button></div></div></section></template></template>

<style scoped>
.studio-stats{display:flex;flex-wrap:wrap;gap:16px 28px;margin:24px 0 32px}.studio-stats>div{display:flex;gap:10px;align-items:baseline}.studio-stats dt{color:var(--muted)}.studio-stats dd{margin:0;font-variant-numeric:tabular-nums}.studio-profile form+form{margin-top:28px;padding-top:24px;border-top:1px solid #333}.studio-avatar{width:88px;height:88px;object-fit:cover;border-radius:50%;margin-top:12px}.studio-identity{flex-wrap:wrap}.studio-profile{margin-bottom:28px}
</style>
