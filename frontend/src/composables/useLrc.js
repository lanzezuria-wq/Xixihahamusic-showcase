/**
 * LRC 歌词解析与当前行计算。
 * 播放器内联歌词和全屏歌词面板都用这里，保证「同一时刻高亮同一行」。
 */

/** 把 LRC 文本解析成按时间升序的行数组；兼容 [mm:ss]、[mm:ss.xx]、[mm:ss.xxx] 与一行多时间戳。 */
export function parseLrc(raw) {
  if (!raw || !raw.includes('[')) return [];
  const out = [];
  for (const line of String(raw).split(/\r?\n/)) {
    // 跳过 [ar:]/[ti:]/[al:]/[by:]/[offset:] 这类元信息
    if (/^\[(ar|ti|al|by|offset|re|ve):/i.test(line.trim())) continue;
    const stamps = [...line.matchAll(/\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g)];
    if (!stamps.length) continue;
    const text = line.replace(/\[[^\]]*\]/g, '').replace(/\u000b/g, ' ').trim();
    if (!text) continue;
    for (const m of stamps) {
      const frac = m[3] ? Number('0.' + m[3].padEnd(2, '0')) : 0;
      out.push({ t: Number(m[1]) * 60 + Number(m[2]) + frac, text });
    }
  }
  return out.sort((a, b) => a.t - b.t);
}

/** 找出 time 时刻应该高亮的行下标；返回 -1 表示还没到第一行。 */
export function activeIndex(lines, time, lead = 0.25) {
  if (!lines?.length) return -1;
  const t = Number(time || 0) + lead;
  let hit = -1;
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].t <= t) hit = i;
    else break;
  }
  return hit;
}

/** 播放器里要显示的那一行：当前行；还没开始时显示第一行，避免整行空白。 */
export function currentLine(lines, time, lead = 0.25) {
  if (!lines?.length) return null;
  const i = activeIndex(lines, time, lead);
  if (i < 0) return lines[0];
  return lines[i] || null;
}
