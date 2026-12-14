<script setup>
import {RouterLink} from "vue-router";
import DemoAccounts from '../components/DemoAccounts.vue';
import {ref} from 'vue';import{useRouter,useRoute}from'vue-router';import{ArrowRight,Disc3}from'lucide-vue-next';import{api,login,notify}from'../api';const router=useRouter(),route=useRoute(),register=ref(false),busy=ref(false),error=ref(''),form=ref({username:'',password:'',nickname:''});
const pointer=ref({x:0,y:0,rx:0,ry:0});
/** 鼠标位置换算成聚光点和轻微倾斜，数值都很小，输入时不晃眼 */
function track(e){const el=e.currentTarget.getBoundingClientRect();const x=e.clientX-el.left,y=e.clientY-el.top;pointer.value={x,y,rx:(((y/el.height)-.5)*-1.6).toFixed(2),ry:(((x/el.width)-.5)*1.9).toFixed(2)};}
function reset(){pointer.value={x:0,y:0,rx:0,ry:0};}
async function submit(){busy.value=true;error.value='';try{if(register.value){await api('/auth/register',{method:'POST',body:form.value});register.value=false;notify('账号已创建，正在登录');}const user=await api('/auth/login',{method:'POST',body:{username:form.value.username,password:form.value.password}});login(user);notify(register.value?'账号已创建，欢迎加入悦享':'欢迎回来');const next=typeof route.query.next==='string'&&route.query.next.startsWith('/')&&!route.query.next.startsWith('//')?route.query.next:'/';router.push(next);}catch(e){error.value=e.message;}finally{busy.value=false;}}
function fillDemo(account){Object.assign(form.value,account);error.value='';}
</script>
<template>
<section class="auth-wrap">
<div class="auth-layout" @mousemove="track" @mouseleave="reset" :style="{'--mx':pointer.x+'px','--my':pointer.y+'px','--rx':pointer.rx+'deg','--ry':pointer.ry+'deg'}">
<aside class="auth-story">
<div class="auth-vinyl" aria-hidden="true"><div class="record"><i></i></div><span class="vinyl-arm"></span></div>
<p class="eyebrow">MUSIC DREAMER</p>
<h1>好音乐，<br>从你开始。</h1>
<p class="muted">听见新的灵感，也分享自己的声音。</p>
<div class="auth-eq" aria-hidden="true"><i v-for="n in 7" :key="n" :style="{'--i':n}"></i></div>
<span class="auth-note n1" aria-hidden="true">♪</span>
<span class="auth-note n2" aria-hidden="true">♫</span>
<span class="auth-note n3" aria-hidden="true">♪</span>
</aside>
<form class="auth-form" @submit.prevent="submit">
<div class="auth-mark"><Disc3 :size="22"/></div>
<h2>{{register?'创建悦享账号':'欢迎回来'}}</h2>
<p class="muted">{{register?'成为听众，也可以成为创作者。':'登录后，继续你的音乐旅程。'}}</p>
<DemoAccounts v-if="!register" :disabled="busy" @fill="fillDemo"/>
<div class="auth-fields">
<label>账号<input v-model="form.username" required minlength="4" maxlength="20" pattern="[A-Za-z0-9_]{4,20}" autocomplete="username" placeholder="4–20位字母、数字或下划线"></label>
<label v-if="register">昵称<input v-model="form.nickname" maxlength="50" required autocomplete="nickname" placeholder="怎么称呼你？"></label>
<label>密码<input v-model="form.password" type="password" required :minlength="register?8:1" maxlength="32" :autocomplete="register?'new-password':'current-password'" placeholder="8–32位密码"></label>
</div>
<p v-if="error" class="error" role="alert">{{error}}</p>
<button class="button wide auth-submit" :disabled="busy">{{busy?'正在处理…':register?'注册并进入':'登录'}}<ArrowRight :size="17"/></button>
<p class="auth-switch">{{register?'已经有账号？':'还没有账号？'}}<button type="button" class="text-link" @click="register=!register;error=''">{{register?'去登录':'立即注册'}}</button></p>
<RouterLink to="/" class="auth-back">先听听音乐 →</RouterLink>
</form>
</div>
</section>
</template>
