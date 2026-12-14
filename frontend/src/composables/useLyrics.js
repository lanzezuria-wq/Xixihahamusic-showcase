import { onScopeDispose, ref, watch } from 'vue';

/** 当前曲目的歌词状态；只缓存明确响应，临时失败允许重新请求。 */
export function useLyrics(current, request) {
  const text = ref(''), status = ref('idle'), error = ref('');
  const cache = new Map();
  let sequence = 0;

  function onlineLyrics(song) {
    const params = {
      title: song.songName, artist: song.singerName,
      album: song.albumName || song.album || '', duration: String(song.duration || 0)
    };
    const key = JSON.stringify(params);
    if (cache.has(key)) return cache.get(key);
    const task = request('/song/online/lyric?' + new URLSearchParams(params))
      .then(result => result?.matched ? result.lrc : '')
      .catch(cause => { cache.delete(key); throw cause; });
    cache.set(key, task);
    return task;
  }

  async function load() {
    const intent = ++sequence, song = current.value;
    text.value = ''; error.value = '';
    if (!song?.id) { status.value = 'idle'; return; }
    if (song.lyric) { text.value = song.lyric; status.value = 'ready'; return; }
    status.value = 'loading';
    try {
      const lyric = song.online || song.featured
        ? await onlineLyrics(song)
        : (await request('/song/public/' + song.id))?.lyric;
      if (intent !== sequence) return;
      text.value = lyric || '';
      status.value = text.value ? 'ready' : 'missing';
    } catch (cause) {
      if (intent !== sequence) return;
      status.value = 'error';
      error.value = cause?.message || '歌词暂时无法加载，请重试';
    }
  }

  // 曲目身份包括来源与版本，同一 ID 的新对象也要取消旧请求。
  watch(current, load, { immediate: true });
  onScopeDispose(() => { sequence++; });
  return { text, status, error, retry: load };
}
