import { test } from 'node:test';
import assert from 'node:assert/strict';
import { effectScope, nextTick, ref } from 'vue';
import { useLyrics } from '../src/composables/useLyrics.js';

const song = (id = '1', extra = {}) => ({ id, online: true, songName: '测试歌曲', singerName: '测试歌手', ...extra });
const flush = async () => { await nextTick(); await new Promise(resolve => setImmediate(resolve)); };
function mount(t, request, initial = song()) {
  const scope = effectScope(), current = ref(initial);
  const lyrics = scope.run(() => useLyrics(current, request));
  t.after(() => scope.stop());
  return { current, ...lyrics, scope };
}

test('临时失败显示错误，重试成功，不把失败缓存成无歌词', async t => {
  let calls = 0;
  const lyrics = mount(t, async () => {
    if (++calls === 1) throw new Error('服务暂时不可用');
    return { matched: true, lrc: '[00:00]测试第一行' };
  });
  await flush();
  assert.equal(lyrics.status.value, 'error');
  assert.equal(lyrics.error.value, '服务暂时不可用');
  await lyrics.retry();
  assert.equal(calls, 2);
  assert.equal(lyrics.status.value, 'ready');
  assert.equal(lyrics.error.value, '');
});

test('明确无匹配可以缓存，切回后不会重复请求', async t => {
  let calls = 0;
  const lyrics = mount(t, async () => { calls++; return { matched: false }; });
  await flush();
  assert.equal(lyrics.status.value, 'missing');
  lyrics.current.value = null; await flush();
  lyrics.current.value = song(); await flush();
  assert.equal(calls, 1);
  assert.equal(lyrics.status.value, 'missing');
});

test('并发切回同一曲目复用请求，旧歌曲的晚响应不会覆盖', async t => {
  const pending = [];
  const lyrics = mount(t, () => new Promise(resolve => pending.push(resolve)));
  lyrics.current.value = song('2', { songName: '另一首' }); await flush();
  lyrics.current.value = song(); await flush();
  assert.equal(pending.length, 2);
  pending[0]({ matched: true, lrc: '正确歌词' }); await flush();
  pending[1]({ matched: true, lrc: '迟到的另一首歌词' }); await flush();
  assert.equal(lyrics.text.value, '正确歌词');
});

test('不同来源即使 ID 相同，也更新歌词并忽略上一首的响应', async t => {
  const pending = [];
  const lyrics = mount(t, () => new Promise(resolve => pending.push(resolve)));
  lyrics.current.value = song('1', { songName: '同 ID 的新曲目', singerName: '另一歌手' }); await flush();
  pending[1]({ matched: true, lrc: '新曲目歌词' }); await flush();
  pending[0]({ matched: true, lrc: '旧曲目歌词' }); await flush();
  assert.equal(lyrics.text.value, '新曲目歌词');
});

test('已有站内歌词直接展示；缺失时从详情接口获取', async t => {
  const paths = [];
  const lyrics = mount(t, async path => { paths.push(path); return { lyric: '详情歌词' }; }, { id: 9, lyric: '已提供歌词' });
  assert.equal(lyrics.text.value, '已提供歌词');
  assert.equal(paths.length, 0);
  lyrics.current.value = { id: 10 }; await flush();
  assert.deepEqual(paths, ['/song/public/10']);
  assert.equal(lyrics.text.value, '详情歌词');
});

test('卸载后晚响应不再更新状态', async t => {
  let resolve;
  const lyrics = mount(t, () => new Promise(done => { resolve = done; }));
  lyrics.scope.stop();
  resolve({ matched: true, lrc: '不应显示' }); await flush();
  assert.equal(lyrics.text.value, '');
});
