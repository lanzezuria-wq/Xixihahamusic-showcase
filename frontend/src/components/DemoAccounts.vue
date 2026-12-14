<script setup>
const props = defineProps({
  disabled: Boolean,
  // 默认只给用户端看「用户 / 音乐人」；管理员账号只在后台登录页出现，避免在音乐平台上暴露第三个角色。
  roles: { type: Array, default: () => ['user','creator'] },
});
const emit = defineEmits(['fill']);
// Demo credentials belong only to the local development UI; production builds remove this branch.
const pool = [
  { role:'user', label:'用户', username:'listener_demo', password:'MusicDemo123!' },
  { role:'creator', label:'音乐人', username:'creator_demo', password:'MusicDemo123!' },
  { role:'admin', label:'管理员', username:'admin', password:'MusicDev123!' },
];
const accounts = import.meta.env.DEV && ['localhost','127.0.0.1','[::1]'].includes(window.location.hostname)
  ? pool.filter(account => props.roles.includes(account.role))
  : [];
// 点任意演示按钮都只在当前页填充账号密码，不做任何跳转。
function select(account) {
  if (!props.disabled) emit('fill', { username:account.username, password:account.password });
}
</script>

<template>
  <div v-if="accounts.length" class="demo-accounts">
    <span class="muted">演示账号填充</span>
    <div class="demo-options" role="group" aria-label="演示账号快捷填充">
      <button v-for="account in accounts" :key="account.role" type="button" :disabled="disabled" :aria-label="'填充' + account.label + '演示账号'" @click="select(account)">{{ account.label }}</button>
    </div>
  </div>
</template>

<style scoped>
.demo-accounts{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px;margin:0 0 18px;font-size:12px}.demo-accounts>.muted{margin:0}.demo-options{display:flex;gap:8px}.demo-options button{min-height:36px;padding:7px 15px;border-radius:999px;background:#242424;color:#eee;font-size:12px}.demo-options button:hover{background:#333}.demo-options button:focus-visible{outline:2px solid var(--accent);outline-offset:3px}@media(max-width:520px){.demo-options button{min-height:44px}}
</style>
