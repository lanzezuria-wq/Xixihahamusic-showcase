<script setup>
import Loading from './Loading.vue';
import { ref, watch, computed } from 'vue';
import { RouterLink } from 'vue-router';
import { MessageCircle, Heart, Trash2 } from 'lucide-vue-next';
import { api, session, notify } from '../api';

const props = defineProps({ songId: { type: [String, Number], required: true } });
/** 把总数抛给父组件（详情页头部要用），避免父组件再单独请求一次。 */
const emit = defineEmits(['total-change']);
const list = ref([]);
const total = ref(0);
const page = ref(1);
const size = 10;
const loading = ref(false);
const error = ref('');
const text = ref('');
const busy = ref(false);

const canSubmit = computed(() => {
  const n = text.value.trim().length;
  return n > 0 && n <= 500 && !busy.value;
});

async function load(reset = true) {
  loading.value = true;
  error.value = '';
  try {
    const current = reset ? 1 : page.value;
    const r = await api(`/comment/public/${props.songId}?current=${current}&size=${size}`);
    list.value = reset ? r.records : list.value.concat(r.records);
    total.value = r.total;
    emit('total-change', r.total);
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}

watch(() => props.songId, () => {
  page.value = 1;
  text.value = '';
  list.value = [];
  load(true);
}, { immediate: true });

async function submit() {
  if (!canSubmit.value) return;
  busy.value = true;
  try {
    await api(`/comment/${props.songId}`, { method: 'POST', body: { content: text.value.trim() } });
    text.value = '';
    page.value = 1;
    await load(true);
    notify('评论已发布');
  } catch (e) {
    notify(e.message);
  } finally {
    busy.value = false;
  }
}

async function toggleLike(c) {
  if (!session.user) {
    notify('登录后才能点赞');
    return;
  }
  try {
    const r = await api(`/comment/${c.id}/like`, { method: c.liked ? 'DELETE' : 'PUT' });
    c.liked = r.liked;
    c.likeCount = r.likeCount;
  } catch (e) {
    notify(e.message);
  }
}

async function remove(c) {
  if (!window.confirm('删除这条评论？')) return;
  try {
    await api(`/comment/${c.id}`, { method: 'DELETE' });
    page.value = 1;
    await load(true);
    notify('评论已删除');
  } catch (e) {
    notify(e.message);
  }
}

function more() {
  page.value += 1;
  load(false);
}
</script>

<template>
  <section class="comments" aria-labelledby="comments-heading">
    <div class="section-top">
      <h2 id="comments-heading">评论<span v-if="total" class="count">{{ total }}</span></h2>
      <span v-if="session.user" class="meta">{{ session.user.nickname || session.user.username }}，说点什么</span>
    </div>

    <div v-if="session.user" class="compose">
      <textarea v-model="text" rows="3" maxlength="500" aria-label="评论内容"
        placeholder="这条旋律让你想起了什么？（最多 500 字）"></textarea>
      <div class="compose-foot">
        <span class="meta">{{ text.trim().length }} / 500</span>
        <button class="button small" :disabled="!canSubmit" @click="submit">
          {{ busy ? '发布中…' : '发表评论' }}
        </button>
      </div>
    </div>
    <p v-else class="login-hint">
      <RouterLink to="/login" class="text-link">登录</RouterLink>
      <span class="muted">后可以参与讨论，评论会带上你的昵称。</span>
    </p>

    <Loading v-if="loading && !list.length" :rows="2"/>
    <p v-else-if="error" class="error" role="alert">{{ error }}</p>
    <div v-else-if="!list.length" class="empty-comment">
      <MessageCircle :size="26" />
      <p>还没有人留言，做第一个听见它的人。</p>
    </div>

    <ul v-else class="comment-list">
      <li v-for="c in list" :key="c.id" class="comment">
        <span class="avatar">{{ c.nickname?.slice(0, 1) || '悦' }}</span>
        <div class="comment-body">
          <div class="comment-head">
            <strong>{{ c.nickname }}</strong>
            <span v-if="c.mine" class="status status-1">我</span>
            <span class="meta">{{ c.createTime }}</span>
          </div>
          <p class="comment-text">{{ c.content }}</p>
          <div class="comment-actions">
            <button class="action" :class="{ on: c.liked }" :aria-pressed="!!c.liked"
              :aria-label="c.liked ? '取消点赞' : '点赞'" @click="toggleLike(c)">
              <Heart :size="15" :fill="c.liked ? 'currentColor' : 'none'" />{{ c.likeCount || 0 }}
            </button>
            <button v-if="c.mine || session.user?.role === 1" class="action" @click="remove(c)">
              <Trash2 :size="15" />删除
            </button>
          </div>
        </div>
      </li>
    </ul>

    <div v-if="list.length < total" class="pagination">
      <button class="button secondary small" :disabled="loading" @click="more">
        {{ loading ? '加载中…' : '加载更多' }}
      </button>
    </div>
  </section>
</template>

<style scoped>
.comments{margin-top:44px;padding-top:26px;border-top:1px solid var(--line)}
.count{margin-left:9px;font-size:13px;color:var(--faint);font-weight:400}
.compose{margin-bottom:22px}
.compose textarea{width:100%;background:#161616;border:1px solid #2e2e2e;border-radius:12px;padding:13px 14px;color:#fff;font-size:13px;line-height:1.8;resize:vertical;min-height:78px}
.compose textarea:focus{outline:2px solid var(--accent);outline-offset:2px}
.compose-foot{display:flex;align-items:center;justify-content:space-between;margin-top:10px;gap:12px}
.login-hint{font-size:13px;margin-bottom:20px;display:flex;gap:6px;align-items:center;flex-wrap:wrap}
.loading{font-size:13px}
.empty-comment{display:flex;flex-direction:column;align-items:center;gap:10px;padding:44px 0;color:var(--faint);font-size:13px}
.empty-comment svg{color:var(--accent)}
.comment-list{list-style:none;margin:0;padding:0}
.comment{display:flex;gap:13px;padding:16px 0;border-bottom:1px solid var(--line)}
.comment-body{flex:1;min-width:0}
.comment-head{display:flex;align-items:center;gap:9px;flex-wrap:wrap}
.comment-head strong{font-size:13px;font-weight:500}
.comment-text{margin:8px 0 10px;font-size:13px;line-height:1.85;color:#ddd;white-space:pre-wrap;overflow-wrap:anywhere}
.comment-actions{display:flex;align-items:center;gap:18px}
.action{display:inline-flex;align-items:center;gap:6px;font-size:12px;color:var(--faint);padding:2px 0}
.action:hover{color:#fff}
.action.on{color:var(--accent)}
.action:focus-visible{outline:2px solid var(--accent);outline-offset:3px}
</style>
