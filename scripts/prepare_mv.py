#!/usr/bin/env python3
"""Import a supplied H.264/AAC MP4 into the featured catalog, or verify local MV assets."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
PUBLIC = ROOT / 'frontend/public'
MANIFEST = ROOT / 'frontend/src/catalog/mvs.json'
CATALOG = ROOT / 'frontend/src/catalog/khalil.json'
MAX_BYTES = 200 * 1024 * 1024


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def probe(path):
    if not path.is_file() or not 0 < path.stat().st_size <= MAX_BYTES:
        raise ValueError('视频不存在、为空或超过 200MB')
    result = subprocess.run(['ffprobe', '-v', 'error', '-show_streams', '-show_format',
                             '-of', 'json', str(path)], check=True, capture_output=True, text=True)
    info = json.loads(result.stdout)
    video = next((s for s in info['streams'] if s['codec_type'] == 'video'
                  and not s.get('disposition', {}).get('attached_pic')), None)
    audio = next((s for s in info['streams'] if s['codec_type'] == 'audio'), None)
    if (not video or video['codec_name'] != 'h264' or video.get('pix_fmt') != 'yuv420p'
            or not audio or audio['codec_name'] != 'aac'
            or 'mp4' not in info['format']['format_name'].split(',')):
        raise ValueError('本轮支持自带声音的 H.264 / yuv420p + AAC MP4')
    duration = float(info['format']['duration'])
    if not math.isfinite(duration) or not 0 < duration <= 7200:
        raise ValueError('视频时长必须在 0–7200 秒之间')
    return duration, video


def verify(entries, tracks):
    for track_id, entry in entries.items():
        if track_id not in tracks:
            raise ValueError('MV 未关联精选曲目：' + track_id)
        paths = []
        for key, hash_key in [('src', 'sha256'), ('poster', 'posterSha256')]:
            path = (PUBLIC / entry[key].lstrip('/')).resolve()
            if not path.is_relative_to((PUBLIC / 'media/mv').resolve()):
                raise ValueError('MV 路径超出媒体目录')
            if digest(path) != entry[hash_key]:
                raise ValueError('MV 文件校验失败：' + entry[key])
            paths.append(path)
        duration, video = probe(paths[0])
        if (abs(duration - entry['duration']) > .1 or video['width'] != entry['width']
                or video['height'] != entry['height'] or paths[0].stat().st_size != entry['bytes']):
            raise ValueError('MV 元数据与视频不一致')
        print(f"{tracks[track_id]['title']}：{duration:.2f}s，{video['width']}×{video['height']}，文件校验通过")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('track_id', nargs='?')
    parser.add_argument('source', nargs='?', type=Path)
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    tracks = {str(t['id']): t for t in json.loads(CATALOG.read_text())}
    entries = json.loads(MANIFEST.read_text())
    if args.check:
        if args.track_id or args.source:
            parser.error('--check 不接受导入参数')
        verify(entries, tracks)
        return
    if args.track_id not in tracks or not args.source:
        parser.error('请提供精选曲目 ID 和本地 MP4 路径')
    source = args.source.expanduser().resolve()
    duration, video = probe(source)
    output = PUBLIC / 'media/mv'
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output) as tmp:
        mp4, poster = Path(tmp) / 'video.mp4', Path(tmp) / 'poster.jpg'
        # Copy the original streams; move the MP4 index forward for progressive playback.
        subprocess.run(['ffmpeg', '-v', 'error', '-nostdin', '-i', str(source),
                        '-map', '0:' + str(video['index']), '-map', '0:a:0', '-c', 'copy',
                        '-map_metadata', '-1', '-movflags', '+faststart', str(mp4)], check=True)
        subprocess.run(['ffmpeg', '-v', 'error', '-nostdin', '-ss', str(min(12, duration / 2)),
                        '-i', str(mp4), '-frames:v', '1', '-vf', 'scale=960:-2',
                        '-q:v', '3', str(poster)], check=True)
        sha = digest(mp4)
        stem = args.track_id + '-' + sha[:12]
        entries[args.track_id] = {
            'src': f'/media/mv/{stem}.mp4', 'poster': f'/media/mv/{stem}.jpg',
            'duration': duration, 'width': video['width'], 'height': video['height'],
            'bytes': mp4.stat().st_size, 'sha256': sha, 'posterSha256': digest(poster),
        }
        mp4.replace(output / (stem + '.mp4'))
        poster.replace(output / (stem + '.jpg'))
    temporary = MANIFEST.with_suffix('.tmp')
    temporary.write_text(json.dumps(entries, ensure_ascii=False, indent=2) + '\n')
    temporary.replace(MANIFEST)
    verify(entries, tracks)


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        raise SystemExit('MV 处理失败：' + str(error))
