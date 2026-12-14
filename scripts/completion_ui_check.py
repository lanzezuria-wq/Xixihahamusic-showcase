#!/usr/bin/env python3
"""独立 Chrome 检查个人中心、音乐人主页和工作室；仅创建临时测试账号。"""
import json
import subprocess
import uuid
from pathlib import Path
import workflow_check as w

w.PREFIX='ui_'+uuid.uuid4().hex[:10]
BROWSER='agent-browser'
SESSION='completion-ui-'+uuid.uuid4().hex[:8]
BASE='http://127.0.0.1:5174'

def browser(*args):
    result=subprocess.run([BROWSER,'--session',SESSION,*args],text=True,capture_output=True,check=True,timeout=65)
    return result.stdout.strip()

def check(expression):
    browser('eval',f'(()=>{{if(!({expression}))throw new Error("UI assertion failed");return true}})()')

def wait(expression):browser('wait','--fn',expression)
def click(label):browser('find','role','button','click','--name',label,'--exact')
def fill(label,value):browser('find','label',label,'fill',value,'--exact')
def open_page(path):browser('open',BASE+path)
def screenshot(name):browser('screenshot','--full','/tmp/music-completion-'+name+'.png')

def run():
    password='UiComplete123!'
    w.call('/auth/register','POST',{'username':w.PREFIX+'a','password':password,'nickname':'页面补全测试'})
    user=w.login(w.PREFIX+'a',password);token=user['token']
    admin=w.call('/auth/admin/login','POST',{'username':'admin','password':'MusicDev123!'})
    artist=w.call('/singer/save','POST',{'singerName':w.PREFIX,'introduction':'页面验收专用音乐人'},token)
    sid=artist['id'];w.call(f'/singer/audit/{sid}?status=1&revision=1','PUT',token=admin['token'])
    audio=w.upload(w.wav_bytes(),'ui.wav','song',token)
    song=w.call('/song/submit','POST',{'songName':'页面删除测试','audioFileId':audio['id'],'duration':2,'lyric':''},token)['id']
    picture=Path('/tmp/music-completion-avatar.png');picture.write_bytes(w.png_bytes())
    browser('--executable-path','/Applications/Google Chrome.app/Contents/MacOS/Google Chrome','open',BASE+'/login')
    fill('账号',w.PREFIX+'a');fill('密码',password);click('登录');wait('JSON.parse(localStorage.getItem("music.session")||"null")?.username==='+json.dumps(w.PREFIX+'a'));browser('wait','--url',BASE+'/')
    # 同浏览器中的另一个管理员账号应保留独立登录态。
    browser('eval','sessionStorage.setItem("music.admin.session",'+json.dumps(json.dumps(admin))+');true')
    open_page('/profile');wait('document.querySelector("h1")?.textContent==="个人中心" && !document.querySelector(".loading")')
    wait('document.querySelector("input[autocomplete=nickname]")?.value==="页面补全测试"')
    fill('昵称','我的新昵称');fill('邮箱','ui@example.com');fill('手机号','13812345678');click('保存资料')
    wait('document.body.innerText.includes("个人资料已保存")')
    assert w.call('/user/me',token=token)['nickname']=='我的新昵称'
    browser('upload','input[type=file]',str(picture));click('更新头像')
    wait('document.querySelector("img[alt=我的头像]")?.naturalWidth>0')
    previous=json.loads(browser('eval','document.querySelector("img[alt=我的头像]").getAttribute("src")'))
    browser('upload','input[type=file]',str(picture));click('更新头像')
    wait('document.querySelector("img[alt=我的头像]")?.getAttribute("src")!=='+json.dumps(previous)+' && document.querySelector("img[alt=我的头像]")?.naturalWidth>0')
    check('document.querySelector("input[type=file]").value===""')
    for width in [1440,768,390]:
        browser('set','viewport',str(width),'900' if width==1440 else '844')
        check('document.documentElement.scrollWidth<=innerWidth')
        browser('eval','window.scrollTo(0,0);true')
        screenshot('profile-'+str(width))
    open_page('/studio');wait('document.body.innerText.includes("认证音乐人")')
    check('document.querySelector(".studio-stats")?.innerText.includes("待审核")')
    click('音乐人资料');fill('创作介绍','通过页面保存的介绍');click('保存音乐人资料')
    wait('document.body.innerText.includes("音乐人资料已保存")')
    assert w.call('/singer/me',token=token)['introduction']=='通过页面保存的介绍'
    click('音乐人资料');browser('upload','.studio-profile input[type=file]',str(picture));click('更新音乐人头像')
    wait('document.querySelector(".studio-avatar")?.naturalWidth>0')
    for width in [1440,768,390]:
        browser('set','viewport',str(width),'900' if width==1440 else '844')
        check('document.documentElement.scrollWidth<=innerWidth')
        browser('eval','window.scrollTo(0,0);true')
        screenshot('studio-'+str(width))
    click('删除');click('确认删除作品');wait('document.body.innerText.includes("作品已删除")')
    assert not any(x['id']==song for x in w.call('/song/mine',token=token))
    open_page('/singer/'+str(sid));wait('document.querySelector(".artist-heading img")?.naturalWidth>0')
    check('document.body.innerText.includes("通过页面保存的介绍")')
    check('document.documentElement.scrollWidth<=innerWidth');screenshot('artist-mobile')
    for width in [1440,768,390]:
        browser('set','viewport',str(width),'900' if width==1440 else '844')
        check('document.documentElement.scrollWidth<=innerWidth')
        screenshot('artist-'+str(width))
    open_page('/singers');wait('document.querySelector(".artist-row")!==null');screenshot('artists-desktop')
    open_page('/profile');wait('document.querySelector("input[autocomplete=nickname]")?.value==="我的新昵称"')
    fill('原密码',password);fill('新密码','UiChanged123!');fill('确认新密码','UiChanged123!');click('修改密码并重新登录')
    browser('wait','--url',BASE+'/login')
    check('!localStorage.getItem("music.session") && JSON.parse(sessionStorage.getItem("music.admin.session")).username==="admin"')
    w.call('/user/me',token=token,status=401)
    fresh=w.login(w.PREFIX+'a','UiChanged123!')['token'];w.call('/auth/logout','POST',token=fresh)
    w.call('/auth/logout','POST',token=admin['token'])
    assert not browser('errors').strip(), 'browser errors found'
    print('PASS: Chrome profile save/avatar/password, unrelated admin session isolation, artist profile/avatar/delete, public artist page, 1440/768/390 layouts.')

if __name__=='__main__':
    try:run()
    except Exception:
        print(browser('get','url'),flush=True)
        print(browser('snapshot','-i'),flush=True)
        print(browser('errors'),flush=True)
        print(browser('network','requests'),flush=True)
        print(browser('eval','JSON.stringify({loggedIn:!!localStorage.getItem("music.session"),path:location.pathname})'),flush=True)
        screenshot('ui-failure')
        raise
    finally:
        try:browser('close')
        finally:w.cleanup()
