#!/usr/bin/env python3
"""Import the four reviewed CC BY tracks through this checkout's real publishing APIs.
Download the original MP3s listed in frontend/src/catalog/open-music.json into
.local/open-music/<slug>.mp3 first. This script never overwrites existing songs.
"""
import argparse
import hashlib
import json
import math
import os
import secrets
import subprocess
from pathlib import Path
import workflow_check as w

ROOT = Path(__file__).resolve().parent.parent
CATALOG = ROOT / 'frontend/src/catalog/open-music.json'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--confirm-local-import', action='store_true', required=True)
    parser.parse_args()
    tracks = json.loads(CATALOG.read_text())
    files = []
    # Verify every original before creating any account or uploading files.
    for track in tracks:
        path = ROOT / '.local/open-music' / (track['slug'] + '.mp3')
        content = path.read_bytes()
        assert len(content) == track['bytes'], f"音源尚未下载完整：{track['title']}"
        assert hashlib.sha256(content).hexdigest() == track['sha256'], f"音源校验失败：{track['title']}"
        probe = json.loads(subprocess.check_output([
            'ffprobe', '-v', 'error', '-show_entries', 'format=duration', '-of', 'json', str(path)
        ], text=True))
        assert abs(float(probe['format']['duration']) - track['duration']) < 1
        files.append((content, path.with_suffix('.png').read_bytes()))
    admin = w.login('admin', 'MusicDev123!')
    assert admin['role'] == 1, '请使用本地演示管理员'
    credentials = ROOT / '.local/open-music-importer.json'
    if not credentials.exists():
        identity = {'username': 'open_music_scott', 'password': secrets.token_urlsafe(24),
                    'nickname': '开放授权曲库导入'}
        # Persist before registration so an interrupted run can recover the same identity.
        fd = os.open(credentials, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        with os.fdopen(fd, 'w') as out:
            json.dump(identity, out)
        w.call('/auth/register', 'POST', identity)
    identity = json.loads(credentials.read_text())
    token = w.login(identity['username'], identity['password'])['token']
    singer = w.call('/singer/me', token=token)
    if singer is None:
        singer = w.call('/singer/save', 'POST', {
            'singerName': 'Scott Buckley',
            'introduction': '项目开放授权曲库导入记录，非作者本人账号。音乐来自作者官网的 CC BY 4.0 完整 MP3；保留原名、原作者及逐曲署名。'
        }, token)
    if singer['status'] == 0:
        w.call(f"/singer/audit/{singer['id']}?status=1&revision={singer['revision']}", 'PUT', token=admin['token'])
    assert w.call('/singer/me', token=token)['status'] == 1
    existing = w.call('/song/mine', token=token)
    for track, (content, cover) in zip(tracks, files):
        old = next((s for s in existing if s['songName'] == track['title']), None)
        if old:
            assert old['status'] == 1 and track['sourceUrl'] in old['lyric'], '已有作品状态不同，请人工检查；不会覆盖'
            print(f"保留已有作品：{track['title']} (id={old['id']})")
            continue
        audio = w.upload(content, track['slug'] + '.mp3', 'song', token)
        artwork = w.upload(cover, track['slug'] + '-waveform.png', 'image', token)
        attribution = ("开放授权音乐 · CC BY 4.0 · 完整纯音乐\n" + track['description'] + '\n\n' +
                       track['attribution'] + '\n来源：' + track['sourceUrl'] + '\n许可：' +
                       track['licenseUrl'] + '\n音频未剪辑、未重新编码。封面为本项目根据音频生成的波形图，非原专辑封面。由项目曲库导入，非作者本人投稿或对平台背书。')
        song = w.call('/song/submit', 'POST', {
            'songName': track['title'], 'audioFileId': audio['id'], 'coverFileId': artwork['id'],
            'duration': math.ceil(track['duration']), 'lyric': attribution
        }, token)
        w.call(f"/song/{song['id']}/audit?status=1&revision=1", 'PUT', token=admin['token'])
        public = w.call('/song/public/' + str(song['id']))
        assert public['singerName'] == track['artist'] and track['attribution'] in public['lyric']
        assert w.call(public['coverUrl'])[0] == cover
        partial, headers = w.call(public['audioUrl'], status=206, headers={'Range': 'bytes=0-255'})
        assert partial == content[:256] and headers['Content-Range'].endswith('/' + str(len(content)))
        tail, _ = w.call(public['audioUrl'], status=206, headers={'Range': 'bytes=-256'})
        assert tail == content[-256:], '曲尾音频不完整'
        print(f"已发布并验证 Range：{track['title']}，{math.ceil(track['duration'])}秒，id={song['id']}")
    print('开放授权曲库导入完成。重复执行保留已有歌曲；文件和导入凭证仅保存在被忽略的 .local 中。')


if __name__ == '__main__':
    main()
