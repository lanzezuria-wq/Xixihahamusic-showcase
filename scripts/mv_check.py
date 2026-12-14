#!/usr/bin/env python3
"""Check imported MV integrity, byte ranges, and rejected imports (frontend must be running)."""
import argparse
import hashlib
import json
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path
import prepare_mv


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', default='http://127.0.0.1:5174')
    args = parser.parse_args()
    before = prepare_mv.MANIFEST.read_bytes()
    entries = json.loads(before)
    tracks = {str(s['id']): s for s in json.loads(prepare_mv.CATALOG.read_text())}
    prepare_mv.verify(entries, tracks)
    assert entries, '尚未导入 MV'
    for entry in entries.values():
        path = prepare_mv.PUBLIC / entry['src'].lstrip('/')
        size = path.stat().st_size
        ranges = [('bytes=0-1023', 0, 1023),
                  (f'bytes={size-1024}-{size-1}', size-1024, size-1),
                  ('bytes=-1024', size-1024, size-1), ('bytes=-1', size-1, size-1)]
        for span, start, end in ranges:
            request = urllib.request.Request(args.base + entry['src'], headers={'Range': span})
            with urllib.request.urlopen(request, timeout=10) as response, path.open('rb') as local:
                local.seek(start)
                assert response.status == 206
                assert response.headers['Content-Type'].startswith('video/mp4')
                assert response.headers['Content-Range'] == f'bytes {start}-{end}/{size}'
                assert response.read() == local.read(end-start+1)
        for span in ['bytes=-0', f'bytes={size}-']:
            try:
                urllib.request.urlopen(urllib.request.Request(args.base + entry['src'], headers={'Range': span}), timeout=10)
                raise AssertionError('非法范围未拒绝：' + span)
            except urllib.error.HTTPError as error:
                assert error.code == 416 and error.headers['Content-Range'] == f'bytes */{size}'
        with urllib.request.urlopen(args.base + entry['poster'], timeout=10) as response:
            assert response.headers['Content-Type'].startswith('image/jpeg')
            assert hashlib.sha256(response.read()).hexdigest() == entry['posterSha256']
    for track_id, source in [('unknown', str(prepare_mv.PUBLIC / 'favicon.svg')),
                             (next(iter(entries)), str(prepare_mv.PUBLIC / 'favicon.svg'))]:
        result = subprocess.run([sys.executable, str(Path(__file__).with_name('prepare_mv.py')), track_id, source], capture_output=True)
        assert result.returncode != 0 and prepare_mv.MANIFEST.read_bytes() == before
    print('MV 检查通过：文件完整性、首尾与后缀 Range、无效范围、封面及错误导入保护')


if __name__ == '__main__':
    main()
