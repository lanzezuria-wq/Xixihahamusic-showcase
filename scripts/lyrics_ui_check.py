#!/usr/bin/env python3
"""用独立 Chrome 验证歌词组件；使用自生成歌词，不修改数据库或用户会话。"""
import json
import os
import subprocess
import uuid

BROWSER = os.environ.get('AGENT_BROWSER', 'agent-browser')
SESSION = 'lyrics-ui-' + uuid.uuid4().hex[:8]
BASE = os.environ.get('MUSIC_WEB_URL', 'http://127.0.0.1:5174')


def browser(*args):
    result = subprocess.run([BROWSER, '--session', SESSION, *args],
                            text=True, capture_output=True, timeout=40)
    if result.returncode:
        raise RuntimeError(result.stderr or result.stdout)
    return result.stdout.strip()


def evaluate(source):
    result = json.loads(browser('--json', 'eval', source))
    assert result['success'], result
    return result['data']['result']


def verify(name, source):
    assert evaluate(source), name
    print('PASS:', name, flush=True)


def centered():
    browser('wait', '--fn', '''(()=>{const box=document.querySelector('.lyric-box'),line=box?.querySelector('.line.on');
      if(!line)return false;const b=box.getBoundingClientRect(),r=line.getBoundingClientRect();
      return Math.abs((r.top+r.bottom-b.top-b.bottom)/2)<4;})()''')


def run():
    browser('--executable-path', '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
            'open', BASE + '/tests/lyrics.html')
    browser('set', 'viewport', '1440', '900')
    browser('wait', '--fn', "!!document.querySelector('#open-lyrics')")
    browser('snapshot', '-i')
    browser('click', '#open-lyrics')
    centered()
    verify('暂停在中段首次打开即定位当前句', "document.querySelectorAll('.line')[24].getAttribute('aria-current')==='true'")
    verify('焦点进入关闭按钮', "document.activeElement.ariaLabel==='关闭歌词'")
    verify('原生模态已进入顶层', "document.querySelector('dialog').matches(':modal')")
    evaluate("document.querySelector('#background-action').focus(); true")
    verify('背景不能取得焦点', "!!document.activeElement.closest('dialog')")
    browser('press', 'Shift+Tab')
    verify('反向焦点循环留在面板', "document.activeElement.classList.contains('np-range')")
    browser('press', 'Tab')
    verify('正向焦点循环回到关闭按钮', "document.activeElement.ariaLabel==='关闭歌词'")
    browser('scrollintoview', '.line:nth-child(10)')
    browser('click', '.line:nth-child(10)')
    centered()
    verify('点击歌词准确跳至45秒', "window.lyricsFixture.time===45&&document.querySelectorAll('.line')[9].getAttribute('aria-current')==='true'")
    evaluate("window.lyricsFixture.lyric=window.lyricsFixture.lyric.replaceAll('验证行','更新后的歌词验证行');true")
    centered()
    verify('替换歌词后同一索引仍定位', "document.querySelector('.line.on').textContent.includes('更新后的')")
    browser('press', 'Escape')
    verify('关闭后恢复焦点和滚动', "!document.querySelector('dialog')&&document.activeElement.id==='open-lyrics'&&document.body.style.overflow===''")
    browser('click', '#open-lyrics')
    centered()
    verify('暂停后重开仍定位', "document.querySelectorAll('.line')[9].getAttribute('aria-current')==='true'")
    browser('press', 'Escape')
    evaluate("window.lyricsFixture.status='error';true")
    browser('click', '#open-lyrics')
    browser('wait', '--text', '临时请求失败')
    browser('find', 'role', 'button', 'click', '--name', '重新加载歌词', '--exact')
    centered()
    verify('错误有明确提示且支持重试', "window.lyricsFixture.retries===1&&!!document.querySelector('.line.on')&&!!document.activeElement.closest('dialog')")
    browser('set', 'viewport', '390', '844')
    # 截图提交绘制帧，避免无头 Chrome 隐藏页延后派发 resize。
    browser('screenshot', '/tmp/music-lyrics-mobile.png')
    centered()
    verify('手机面板不溢出且进度热区44px', "document.documentElement.scrollWidth<=innerWidth&&document.querySelector('.np-range').getBoundingClientRect().height>=44")
    browser('press', 'Escape')
    verify('手机关闭后释放滚动锁', "document.body.style.overflow===''")
    assert not browser('errors'), '浏览器出现页面错误'


if __name__ == '__main__':
    try:
        run()
    except Exception:
        print(browser('eval', """(()=>{const b=document.querySelector('.lyric-box'),e=b?.querySelector('.line.on');return {
        focused:document.activeElement?.className,time:window.lyricsFixture?.time,scroll:b?.scrollTop,
        box:b?.getBoundingClientRect().toJSON(),line:e?.getBoundingClientRect().toJSON(),
        offset:e?.offsetTop,height:b?.clientHeight,expected:e?e.offsetTop-b.clientHeight/2+e.offsetHeight/2:null};})()"""),flush=True)
        browser('screenshot','/tmp/music-lyrics-failed.png')
        raise
    finally:
        browser('close')
