#!/usr/bin/env python3
"""Browser regression for featured audio, detail links and exclusive playback (Chrome + agent-browser)."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess
import uuid

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', default='http://127.0.0.1:5174')
    args = parser.parse_args()
    binary = shutil.which('agent-browser') or str(Path.home() / '.local/bin/agent-browser')
    if not Path(binary).is_file():
        raise SystemExit('需要安装 agent-browser；此脚本使用独立的 Chrome 测试会话。')
    session = 'featured-check-' + uuid.uuid4().hex[:10]
    tracks = json.loads((ROOT/'frontend/src/catalog/khalil.json').read_text())
    mvs = json.loads((ROOT/'frontend/src/catalog/mvs.json').read_text())
    local = next(t for t in tracks if str(t['id']) in mvs)
    external = next(t for t in tracks if str(t['id']) not in mvs)

    def run(*command):
        result = subprocess.run([binary, '--session', session, *command], capture_output=True, text=True, timeout=60)
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)
        return result.stdout

    def check(condition):
        run('eval', f'(()=>{{if(!({condition}))throw Error("播放回归断言失败");return true;}})()')

    def click(name):
        run('find', 'role', 'button', 'click', '--name', name, '--exact')

    def wait(condition):
        run('wait', '--fn', condition)

    try:
        run('--executable-path', '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', 'open', args.base)
        wait('document.querySelectorAll(".featured-songs article").length===6')
        run('network', 'requests', '--clear')
        # 无 MV 的精选：点播放 → 在线音源匹配 → 底部播放器直接播，页面不跳转、不弹 iframe
        click('播放' + external['title'])
        wait('document.querySelector("audio").currentTime>0.5')
        check('location.pathname==="/" && !document.querySelector("audio").paused && document.querySelector("audio").currentSrc.includes("/song/online/stream/")')
        check('!document.querySelector("iframe")')
        # Apple 目录 id 不是站内作品，绝不能上报站内播放量
        assert 'No requests captured' in run('network', 'requests', '--filter', f'/song/public/{external["id"]}')
        click('暂停' + external['title'])
        wait('document.querySelector("audio").paused')
        # 详情页无 MV 分支：不再内嵌官方播放器，改为「收听音源」按钮 + Apple 外链
        run('open', args.base + '/track/' + str(external['id']))
        check('!document.querySelector("main iframe") && !document.querySelector("video")')
        click('收听音源')
        wait('!document.querySelector("audio").paused && !document.querySelector("main iframe")')
        # MV 页三条链路保持原样：视频、仅收听音轨（mp4 音轨）、官方收听浮层
        run('open', args.base + '/mv/' + str(local['id']))
        wait('document.querySelector("video")?.readyState>=1')
        click('播放 MV')
        wait('!document.querySelector("video").paused')
        click('仅收听音轨')
        wait('document.querySelector("video").paused && !document.querySelector("audio").paused')
        check('document.querySelector("audio").currentSrc.includes("/media/mv/")')
        click('Apple Music 收听')
        wait('!!document.querySelector(".apple-popover iframe")')
        check('document.querySelector("audio").paused')
        print('PASS：首页精选走在线音源匹配、不上报站内播放、详情页无内嵌 iframe、MV 三条链路与官方入口未受影响')
        print('说明：在线音源来自第三方聚合；上游不可用时匹配返回 matched=false，页面提示「暂无可播放音源」。')
    finally:
        subprocess.run([binary, '--session', session, 'close'], capture_output=True, timeout=15)


if __name__ == '__main__':
    main()
