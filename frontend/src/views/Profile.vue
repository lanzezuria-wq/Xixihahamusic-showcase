<script setup>
import {onMounted, ref} from 'vue';
import {useRouter} from 'vue-router';
import {api, session, adminSession, login, clearSession, notify, media} from '../api';
import Loading from '../components/Loading.vue';

const router=useRouter(),loading=ref(true),busy=ref(false),error=ref(''),passwordError=ref('');
const form=ref({nickname:'',email:'',phone:''}),avatar=ref(''),file=ref(null),avatarInput=ref(null);
const passwords=ref({oldPassword:'',newPassword:'',confirm:''});
function display(me,restoreForm=true){
  if(restoreForm)form.value={nickname:me.nickname||'',email:me.email||'',phone:me.phone||''};
  const revision=Date.now();
  avatar.value=me.avatar?media(me.avatar)+'?v='+revision:'';
  login({...session.user,...me,avatarRevision:revision});
}
async function load(){loading.value=true;error.value='';try{display(await api('/user/me'));}catch(e){error.value=e.message;}finally{loading.value=false;}}
async function save(){
  busy.value=true;error.value='';
  try{await api('/user/update',{method:'PUT',body:{...form.value,id:session.user.userId||session.user.id}});display(await api('/user/me'));notify('个人资料已保存');}
  catch(e){error.value=e.message;}finally{busy.value=false;}
}
async function uploadAvatar(){
  if(!file.value)return;
  busy.value=true;error.value='';
  try{
    const body=new FormData();body.append('file',file.value);
    const uploaded=await api('/file/upload/image',{method:'POST',body});
    await api('/user/avatar',{method:'POST',body:{fileId:uploaded.id}});
    file.value=null;if(avatarInput.value)avatarInput.value.value='';
    display(await api('/user/me'),false);notify('头像已更新');
  }catch(e){error.value=e.message;}finally{busy.value=false;}
}
async function changePassword(){
  passwordError.value='';
  if(passwords.value.newPassword!==passwords.value.confirm){passwordError.value='两次新密码不一致';return;}
  busy.value=true;
  try{
    await api('/auth/password',{method:'POST',body:{oldPassword:passwords.value.oldPassword,newPassword:passwords.value.newPassword}});
    passwords.value={oldPassword:'',newPassword:'',confirm:''};
    const uid=session.user.userId||session.user.id;
    if((adminSession.user?.userId||adminSession.user?.id)===uid)clearSession(true);
    clearSession();notify('密码已修改，请使用新密码重新登录');router.replace('/login');
  }catch(e){passwordError.value=e.message;}finally{busy.value=false;}
}
onMounted(load);
</script>
<template>
  <div class="page-heading"><div><h1>个人中心</h1><p class="muted">维护你的资料和账号安全。</p></div></div>
  <p v-if="error" class="error" role="alert">{{error}} <button class="text-link" @click="load">重新加载</button></p>
  <Loading v-if="loading" :rows="4"/>
  <div v-else class="profile-sections">
    <section class="panel"><h2>个人头像</h2>
      <div class="avatar-editor"><img v-if="avatar" :src="avatar" alt="我的头像"><span v-else class="avatar">{{form.nickname.slice(0,1)||'悦'}}</span>
      <div><p class="muted">头像会公开展示。请选择5MB以内的PNG或JPG。</p>
        <label>选择头像<input ref="avatarInput" type="file" accept=".png,.jpg,.jpeg" :disabled="busy" @change="file=$event.target.files[0]||null"></label>
        <button class="button secondary" :disabled="busy||!file" @click="uploadAvatar">更新头像</button>
      </div></div>
    </section>
    <form class="panel" @submit.prevent="save"><h2>个人资料</h2>
      <p class="muted">账号：{{session.user?.username}}。邮箱和手机号仅本人及管理员可查看。</p>
      <label>昵称<input v-model="form.nickname" required maxlength="50" autocomplete="nickname"></label>
      <label>邮箱<input v-model="form.email" type="email" maxlength="100" autocomplete="email" placeholder="选填"></label>
      <label>手机号<input v-model="form.phone" type="tel" pattern="[0-9]{6,11}" maxlength="11" autocomplete="tel" placeholder="选填，6–11位数字"></label>
      <button class="button" :disabled="busy">保存资料</button>
    </form>
    <form class="panel" @submit.prevent="changePassword"><h2>修改密码</h2>
      <p class="muted">修改后，本账号的用户端和管理员会话均需重新登录。</p>
      <label>原密码<input v-model="passwords.oldPassword" type="password" required maxlength="32" autocomplete="current-password"></label>
      <label>新密码<input v-model="passwords.newPassword" type="password" required minlength="8" maxlength="32" autocomplete="new-password" placeholder="8–32位，与原密码不同"></label>
      <label>确认新密码<input v-model="passwords.confirm" type="password" required minlength="8" maxlength="32" autocomplete="new-password"></label>
      <p v-if="passwordError" class="error" role="alert">{{passwordError}}</p>
      <button class="button" :disabled="busy">修改密码并重新登录</button>
    </form>
  </div>
</template>
<style scoped>
.profile-sections{max-width:760px;display:grid;gap:24px}.profile-sections h2{margin-top:0}.avatar-editor{display:flex;align-items:center;gap:24px}.avatar-editor>img,.avatar-editor>.avatar{width:88px;height:88px;border-radius:50%;object-fit:cover;flex-shrink:0}.avatar-editor>div{min-width:0}.avatar-editor input{max-width:100%}@media(max-width:520px){.avatar-editor{align-items:flex-start;flex-direction:column;gap:16px}}
</style>
