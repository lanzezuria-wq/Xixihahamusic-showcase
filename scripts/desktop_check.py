#!/usr/bin/env python3
"""真实Electron回归；隔离客户端会话，只清理本次创建的两个账号与文件。"""
import argparse,hashlib,json,os,secrets,socket,subprocess,time,uuid,urllib.request
from pathlib import Path
import desktop
import workflow_check as w
ROOT=desktop.ROOT
BROWSER='agent-browser'
SESSION='music-desktop-'+uuid.uuid4().hex[:8]
PREFIX='dt_'+uuid.uuid4().hex[:9]
w.PREFIX=PREFIX
ART=ROOT/'.local/desktop-check'/PREFIX
ART.mkdir(parents=True)
NODE,ENV=desktop.environment()
CHECKS=[]
INSPECTOR=0
PROCESS=None

def free_port():
    with socket.socket() as s:s.bind(('127.0.0.1',0));return s.getsockname()[1]

def browser(*args):
    result=subprocess.run([BROWSER,'--session',SESSION,*args],capture_output=True,text=True,timeout=65)
    if result.returncode:raise RuntimeError(result.stderr or result.stdout)
    return result.stdout.strip()

def inspect(expression):
    result=subprocess.run([NODE,str(ROOT/'desktop/scripts/inspect.cjs'),str(INSPECTOR),expression],capture_output=True,text=True,timeout=25)
    if result.returncode:raise RuntimeError(result.stderr)
    return json.loads(result.stdout)

def evaluate(expression):return json.loads(browser('eval',expression))
def wait(expression):browser('wait','--fn',expression)
def check(expression):
    assert evaluate('Boolean('+expression+')'),expression

def click(label):
    wait('Array.from(document.querySelectorAll("button")).some(e=>(e.getAttribute("aria-label")||e.textContent).trim()==='+json.dumps(label)+')')
    evaluate('Array.from(document.querySelectorAll("button")).find(e=>(e.getAttribute("aria-label")||e.textContent).trim()==='+json.dumps(label)+')?.scrollIntoView({block:"center",behavior:"instant"});true')
    browser('find','role','button','click','--name',label,'--exact')
def fill(label,value):
    wait('Array.from(document.querySelectorAll("label,[aria-label]")).some(e=>(e.getAttribute("aria-label")||e.textContent).trim()==='+json.dumps(label)+' && (e.matches("input,textarea")||e.querySelector("input,textarea")))')
    browser('find','label',label,'fill',value,'--exact')
def route(path):
    inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows()[0].loadURL('+json.dumps('music-dreamer://app'+path)+').then(()=>true)')
    wait('location.pathname==='+json.dumps(path.split('?')[0]))

def api(path,method='GET',body=None,admin=False,status=200):
    # 凭证只在隔离渲染器内读取，返回业务数据，不把会话写进验证报告。
    key='sessionStorage' if admin else 'localStorage'
    name='music.admin.session' if admin else 'music.session'
    script='''(async()=>{const s=JSON.parse(STORAGE.getItem(KEY)||'null');const r=await fetch('/api'+PATH,{method:METHOD,headers:{'Content-Type':'application/json',...(s?{Authorization:'Bearer '+s.token}:{})},BODY});const j=await r.json();if(r.status!==STATUS)throw Error('Unexpected HTTP '+r.status+' '+PATH);return {status:r.status,...j}})()'''
    script=script.replace('STORAGE',key).replace('KEY',json.dumps(name)).replace('PATH',json.dumps(path)).replace('METHOD',json.dumps(method)).replace('STATUS',str(status)).replace('BODY',('body:JSON.stringify('+json.dumps(body)+')') if body is not None else '')
    result=evaluate(script)
    if status==200:assert result['code']==200,result
    return result['data']

def passed(name,details=None):
    CHECKS.append({'check':name,'details':details});print('PASS:',name,flush=True)

def launch(binary,offline=False):
    global PROCESS,INSPECTOR,CDP
    cdp=free_port();CDP=cdp;INSPECTOR=free_port()
    env=dict(ENV)
    if offline:env['DESKTOP_API_TARGET']='http://127.0.0.1:'+str(free_port())
    args=[str(binary)]
    if binary.name=='Electron':args.append(str(ROOT/'desktop'))
    args += ['--music-profile='+str(ART/('offline-profile' if offline else 'profile')),'--remote-debugging-address=127.0.0.1','--remote-debugging-port='+str(cdp),'--inspect=127.0.0.1:'+str(INSPECTOR)]
    with (ART/'electron.log').open('a') as log:PROCESS=subprocess.Popen(args,env=env,stdout=log,stderr=log,start_new_session=True)
    for _ in range(100):
        try:urllib.request.urlopen('http://127.0.0.1:'+str(cdp)+'/json/list',timeout=1);break
        except OSError:time.sleep(.2)
    else:raise RuntimeError('Electron CDP未启动')
    browser('connect',str(cdp));wait('document.querySelector("#app")?.children.length>0')

def close_app():
    global PROCESS
    if PROCESS and PROCESS.poll() is None:
        PROCESS.terminate()
        try:PROCESS.wait(timeout=15)
        except subprocess.TimeoutExpired:raise RuntimeError('本次Electron未退出，请检查隔离进程')
    PROCESS=None

def run(binary):
    launch(binary,True)
    wait('document.body.innerText.includes("无法连接本机后端")')
    passed('后端不可用时显示启动服务提示')
    close_app();launch(binary)
    check('location.origin==="music-dreamer://app" && typeof require==="undefined" && typeof process==="undefined"')
    passed('发行窗口加载随包页面，渲染器无Node权限')
    password,songid=publishing()
    messages_playback(songid)
    library(songid,password)
    profile_media(songid)
    management_pages()
    external_sources()
    password_lifecycle(password)

def publishing():
    password=secrets.token_urlsafe(15)
    for suffix in ['a','b']:api('/auth/register','POST',{'username':PREFIX+suffix,'password':password,'nickname':'桌面回归'})
    route('/login');fill('账号',PREFIX+'a');fill('密码',password);click('登录')
    wait('JSON.parse(localStorage.getItem("music.session")||"null")?.username==='+json.dumps(PREFIX+'a'))
    route('/studio');fill('艺名',PREFIX);fill('创作介绍','真实Electron申请上传审核测试');click('提交入驻申请');wait('document.body.innerText.includes("入驻审核中")')
    singer=api('/singer/me');sid=singer['id']
    api('/song/admin/page',status=403)
    route('/admin/login');fill('管理员账号','admin');fill('管理员密码','MusicDev123!');click('登录管理后台')
    wait('!!sessionStorage.getItem("music.admin.session")')
    route('/admin/reviews/singers');fill('搜索艺名',PREFIX);click('查询');wait('document.querySelectorAll(".work-row").length===1');click('查看与审核');click('通过')
    wait('!document.querySelector(".review-detail")')
    check('JSON.parse(localStorage.getItem("music.session")).username==='+json.dumps(PREFIX+'a'))
    route('/studio');wait('document.body.innerText.includes("认证音乐人")');click('发布作品')
    audio=ART/'desktop.wav';audio.write_bytes(w.wav_bytes(12));cover=ART/'cover.png';cover.write_bytes(w.png_bytes())
    fill('作品名称',PREFIX+'作品');fill('歌词 / 作品说明','[00:00.00]桌面测试第一句\n[00:03.00]桌面测试第二句')
    browser('upload','input[accept=".mp3,.wav"]',str(audio));browser('upload','input[accept=".png,.jpg,.jpeg"]',str(cover));browser('eval','document.querySelector("input[type=checkbox]").scrollIntoView({block:"center",behavior:"instant"});true');browser('check','input[type=checkbox]');click('提交作品审核')
    wait('document.querySelector(".work-row .status")?.textContent==="待审核"')
    song=api('/song/mine')[0];songid=song['id']
    route('/admin/reviews/songs');fill('搜索歌曲或音乐人',PREFIX);click('查询');wait('document.querySelectorAll(".work-row").length===1');click('查看与审核');click('试听上传音频')
    wait('document.querySelector("audio")?.readyState>=2');check('document.querySelector("audio").src.startsWith("blob:music-dreamer://app/")')
    evaluate('document.querySelector("audio").play().then(()=>true)');wait('document.querySelector("audio").currentTime>0.3');evaluate('document.querySelector("audio").pause();true')
    click('驳回并说明原因');fill('驳回原因','请补充创作说明');click('确认驳回');wait('!document.querySelector(".review-detail")')
    route('/studio');wait('document.body.innerText.includes("请补充创作说明")');click('编辑');fill('歌词 / 作品说明','[00:00.00]原创测试音轨\n[00:03.00]修改后第二句');browser('eval','document.querySelector("input[type=checkbox]").scrollIntoView({block:"center",behavior:"instant"});true');browser('check','input[type=checkbox]');click('提交作品审核');wait('document.querySelector(".work-row .status")?.textContent==="待审核"')
    route('/admin/reviews/songs');fill('搜索歌曲或音乐人',PREFIX);click('查询');wait('document.querySelectorAll(".work-row").length===1');click('查看与审核');click('通过并上架');wait('!document.querySelector(".review-detail")')
    api(f'/song/{songid}/audit?status=1&revision=1','PUT',admin=True,status=409)
    passed('用户入驻、multipart歌曲封面上传、管理员Blob试听、驳回重提和版本审核')
    return password,songid

def messages_playback(songid):
    route('/messages');wait('document.body.innerText.includes("请补充创作说明")');click('全部已读');wait('!document.body.innerText.includes("条未读")')
    route('/audits');wait('document.body.innerText.includes("请补充创作说明")')
    passed('审核通知和本人记录')
    route('/song/'+str(songid));wait('document.body.innerText.includes('+json.dumps(PREFIX+'作品')+')');click('播放作品');wait('document.querySelector("audio")?.currentTime>0.3');click('收藏歌曲');wait('document.body.innerText.includes("取消收藏")')
    first=evaluate('document.querySelector("audio").currentTime');inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows()[0].minimize();true');time.sleep(2)
    second=evaluate('document.querySelector("audio").currentTime');assert second>first+1
    inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows()[0].restore();true')
    # 使用真实RouterLink跨页面，播放器DOM和音频进度必须保留。
    evaluate('document.querySelector("audio").dataset.desktopProbe="same-audio";true')
    browser('find','role','link','click','--name','我的音乐库','--exact');wait('location.pathname==="/library"')
    check('document.querySelector("audio")?.dataset.desktopProbe==="same-audio" && !document.querySelector("audio").paused')
    click('收听历史');wait('document.querySelector(".work-row")?.innerText.includes('+json.dumps(PREFIX+'作品')+')')
    evaluate('document.querySelector("audio").pause();true')
    passed('播放、最小化连续2秒、切换页面不断音、收藏和历史',{'before':first,'after':second})

def library(songid,password):
    cover=ART/'cover.png'
    click('我的歌单');click('创建歌单');fill('歌单名称',PREFIX+'私有');click('创建私有歌单');wait('location.pathname.startsWith("/playlist/")')
    playlistid=int(evaluate('location.pathname.split("/").pop()'))
    fill('搜索要添加的歌曲',PREFIX);click('搜索歌曲');wait('document.querySelector(".playlist-search .work-row")!==null');click('加入歌单');wait('document.querySelectorAll(".playlist-tracks .work-row").length===1')
    click('编辑歌单');browser('upload','.playlist-edit input[type=file]',str(cover));click('保存歌单');wait('document.querySelector(".playlist-private-cover")?.naturalWidth>0')
    other=api('/auth/login','POST',{'username':PREFIX+'b','password':password})['token'];w.call('/playlist/'+str(playlistid),token=other,status=404)
    click('编辑歌单');browser('select','select','1');click('保存歌单');wait('document.body.innerText.includes("公开歌单")')
    api('/playlist/public/'+str(playlistid));click('播放歌单');wait('!document.querySelector("audio").paused');evaluate('document.querySelector("audio").pause();true')
    passed('私有歌单和鉴权封面、加曲、公开、播放；他人私有读取被拒绝')

    second=api('/song/submit','POST',{'songName':PREFIX+'第二首','audioFileId':api('/song/mine')[0]['audioFileId'],'duration':12,'lyric':'[00:00.00]队列测试\n[00:03.00]第二句'})
    api('/song/'+str(second['id'])+'/audit?status=1&revision=1','PUT',admin=True)
    api('/playlist/'+str(playlistid)+'/songs/'+str(second['id']),'PUT')
    route('/playlist/'+str(playlistid)+'?own=1');click('播放歌单');wait('!document.querySelector("audio").paused')
    browser('click','.player-tools button[aria-label="播放队列"]');wait('document.querySelectorAll(".queue-row").length===2');click('关闭播放队列')
    first_title=evaluate('document.querySelector(".now-playing").innerText')
    evaluate('document.querySelector("audio").currentTime=11.5;true')
    wait('document.querySelector(".now-playing").innerText!=='+json.dumps(first_title)+' && !document.querySelector("audio").paused')
    click('列表循环');check('localStorage.getItem("music.playMode")==="shuffle"');click('随机播放');check('localStorage.getItem("music.playMode")==="repeat"');click('单曲循环')
    browser('click','.now-playing a');wait('document.querySelectorAll(".lyric-box .line").length===2')
    verify_seek_lyrics()
    fill('评论内容','桌面回归评论');click('发表评论');wait('document.querySelector(".comments").innerText.includes("桌面回归评论")')
    browser('click','button[aria-label="点赞"]');wait('document.querySelector("button[aria-label=取消点赞]")!==null')
    comments=api('/comment/public/'+str(second['id']))['records']
    api('/comment/'+str(comments[0]['id']),'DELETE')
    evaluate('document.querySelector("audio").pause();true')
    passed('双曲目队列、自然结束切歌、循环模式、进度音量、LRC定位与评论点赞')

def verify_seek_lyrics():
    evaluate('(()=>{const a=document.querySelector("audio");a.pause();a.currentTime=0;return true})()')
    wait('document.querySelector("audio").currentTime<0.1')
    evaluate('(()=>{const e=document.querySelector("input[aria-label=播放进度]");e.value=4;e.dispatchEvent(new Event("input",{bubbles:true}));return true})()')
    check('Math.abs(document.querySelector("audio").currentTime-4)<0.1')
    evaluate('(()=>{const e=document.querySelector("input[aria-label=音量]");e.value=0.3;e.dispatchEvent(new Event("input",{bubbles:true}));document.querySelector("audio").currentTime=0;return true})()')
    check('Math.abs(document.querySelector("audio").volume-0.3)<0.01')
    wait('document.querySelector("audio").currentTime<0.1 && document.querySelectorAll(".lyric-box .line")[0].classList.contains("on")')
    label=evaluate('document.querySelectorAll(".lyric-box .line")[1].textContent.trim()')
    click(label)
    wait('Math.abs(document.querySelector("audio").currentTime-3)<0.1 && document.querySelectorAll(".lyric-box .line")[1].classList.contains("on")')
    passed('进度从0准确调整至4秒；歌词从0准确定位3秒，检查暂停时的实际播放头')

def focused_playback(binary):
    launch(binary)
    password=secrets.token_urlsafe(15)
    api('/auth/register','POST',{'username':PREFIX+'a','password':password,'nickname':'播放定位回归'})
    route('/login');fill('账号',PREFIX+'a');fill('密码',password);click('登录');wait('!!localStorage.getItem("music.session")')
    token=w.login(PREFIX+'a',password)['token'];admin=w.login('admin','MusicDev123!')['token']
    artist=api('/singer/save','POST',{'singerName':PREFIX,'introduction':'定位回归'})
    w.call('/singer/audit/'+str(artist['id'])+'?status=1&revision=1','PUT',token=admin)
    audio=w.upload(w.wav_bytes(12),'seek.wav','song',token)
    song=api('/song/submit','POST',{'songName':PREFIX,'audioFileId':audio['id'],'duration':12,'lyric':'[00:00.00]第一句\n[00:03.00]第二句'})
    w.call('/song/'+str(song['id'])+'/audit?status=1&revision=1','PUT',token=admin)
    route('/song/'+str(song['id']));click('播放作品');wait('document.querySelector("audio").currentTime>0.1')
    verify_seek_lyrics()
    w.call('/auth/logout','POST',token=admin)

def source_playback(binary):
    launch(binary)
    route('/online?q=%E6%96%B9%E5%A4%A7%E5%90%8C');wait('document.querySelectorAll(".online-grid .album").length>0')
    count=evaluate('document.querySelectorAll(".online-grid .album").length')
    browser('find','first','.online-grid .album-play','click');wait('document.querySelector("audio").currentTime>0.2 && !document.querySelector("audio").paused')
    state=evaluate('({time:document.querySelector("audio").currentTime,ready:document.querySelector("audio").readyState,error:document.querySelector("audio").error?.message||null})')
    evaluate('document.querySelector("audio").pause();true')
    passed('第三方实时搜索和实际音源播放',{'results':count,**state})
    profile=next(x for x in PROCESS.args if x.startswith('--music-profile='))
    duplicate=subprocess.run([PROCESS.args[0],profile],env=ENV,capture_output=True,text=True,timeout=20)
    windows=inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows().length')
    assert duplicate.returncode==0 and windows==1
    passed('重复启动退出第二个进程，保留一个原生窗口')
    inspect('setTimeout(()=>process.mainModule.require("electron").app.quit(),100);true')
    PROCESS.wait(timeout=15)

def profile_media(songid):
    cover=ART/'cover.png';audio=ART/'desktop.wav'
    route('/profile');wait('document.querySelector("input[autocomplete=nickname]")?.value==="桌面回归"');fill('昵称','桌面新昵称');click('保存资料');wait('document.body.innerText.includes("个人资料已保存")');browser('upload','input[type=file]',str(cover));click('更新头像');wait('document.querySelector("img[alt=我的头像]")?.naturalWidth>0')
    passed('个人资料和头像multipart上传')
    # 从同一受限协议校验真实后端Range和原生下载的字节。
    downloaded=ART/'download.wav'
    inspect('process.mainModule.require("electron").session.defaultSession.once("will-download",(_e,item)=>{item.setSavePath('+json.dumps(str(downloaded))+');});process.mainModule.require("electron").BrowserWindow.getAllWindows()[0].webContents.downloadURL('+json.dumps('music-dreamer://app/api/file/song/'+str(songid)+'/audio')+');true')
    for _ in range(100):
        if downloaded.exists() and downloaded.stat().st_size==audio.stat().st_size:break
        time.sleep(.1)
    assert downloaded.read_bytes()==audio.read_bytes()
    range_result=evaluate('(async()=>{const r=await fetch('+json.dumps('/api/file/song/'+str(songid)+'/audio')+',{headers:{Range:"bytes=-32"}});return {status:r.status,bytes:Array.from(new Uint8Array(await r.arrayBuffer()))}})()')
    assert range_result['status']==206 and bytes(range_result['bytes'])==audio.read_bytes()[-32:]
    passed('原生下载字节一致和真实音频后缀Range',{'saveDialog':'自动化指定临时保存位置，未操作系统保存对话框','sha256':hashlib.sha256(downloaded.read_bytes()).hexdigest()})
    route('/mv/1773208154');wait('document.querySelector("video")?.readyState>=2');click('播放 MV');wait('document.querySelector("video").currentTime>0.3')
    check('document.querySelector("audio").paused');evaluate('document.querySelector("video").currentTime=230;true');wait('document.querySelector("video").currentTime>230');click('暂停 MV');click('仅收听音轨');wait('!document.querySelector("audio").paused');check('document.querySelector("video").paused');evaluate('document.querySelector("audio").pause();true')
    passed('随包MV真实解码、拖动至230秒、音视频互斥')

def management_pages():
    route('/admin/users');fill('搜索账号或昵称',PREFIX+'a');click('查询');wait('document.querySelectorAll(".work-row").length===1');click('查看资料')
    wait('document.querySelector(".user-detail")?.innerText.includes('+json.dumps(PREFIX+'a')+')')
    route('/admin/audits');wait('document.body.innerText.includes("请补充创作说明")')
    route('/singers');wait('document.querySelector(".artist-row")!==null')
    inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows()[0].setBounds({width:860,height:640});true')
    check('document.documentElement.scrollWidth<=innerWidth')
    browser('screenshot',str(ART/'minimum-window.png'))
    inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows()[0].setBounds({width:1320,height:900});true')
    passed('管理员只读用户详情、审核记录、音乐人列表和最小窗口布局')

def external_sources():
    route('/online?q=%E6%96%B9%E5%A4%A7%E5%90%8C')
    wait('!document.querySelector("[aria-busy=true]") && (document.querySelector(".online-grid .album")||document.querySelector(".error")||document.body.innerText.includes("没有找到"))')
    live=evaluate('({count:document.querySelectorAll(".online-grid .album").length,error:document.querySelector(".error")?.innerText||null})')
    CHECKS.append({'check':'第三方实时搜索','details':live})
    print('第三方实时搜索：',json.dumps(live,ensure_ascii=False),flush=True)
    pattern='**/api/song/online/search*'
    browser('network','route',pattern,'--body',json.dumps({'code':200,'msg':'success','data':{'records':[],'total':0}}))
    route('/online?q=desktop_empty');wait('document.body.innerText.includes("没有找到")')
    browser('network','unroute',pattern)
    browser('network','route',pattern,'--body',json.dumps({'code':502,'msg':'桌面回归模拟上游不可用','data':None}))
    route('/online?q=desktop_failure');wait('document.body.innerText.includes("桌面回归模拟上游不可用")')
    browser('network','unroute',pattern)
    passed('第三方空结果及上游错误显示（受控响应，不代表真实上游故障）')
    url='https://www.electronjs.org/docs/latest/?music-desktop-check='+PREFIX
    evaluate('(()=>{const a=document.createElement("a");a.href='+json.dumps(url)+';a.target="_blank";a.textContent="桌面外链检查";a.id="desktop-external";document.querySelector("main").prepend(a);a.scrollIntoView({block:"center",behavior:"instant"});return true})()')
    browser('click','#desktop-external')
    code='tell application "Google Chrome"\nrepeat with w in windows\nrepeat with t in tabs of w\nif URL of t is '+json.dumps(url)+' then\nclose t\nreturn "found"\nend if\nend repeat\nend repeat\nreturn "missing"\nend tell'
    for _ in range(30):
        result=subprocess.run(['osascript','-e',code],capture_output=True,text=True,timeout=10)
        if result.stdout.strip()=='found':break
        time.sleep(.2)
    assert result.stdout.strip()=='found','外链未在Google Chrome打开'
    assert inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows().length')==1
    evaluate('document.getElementById("desktop-external").remove();true')
    passed('HTTPS外链实际打开Google Chrome，关闭本次检查标签，应用保持单窗口')

def password_lifecycle(password):
    route('/profile');fill('原密码',password);fill('新密码',password+'x');fill('确认新密码',password+'x');old=w.login(PREFIX+'a',password)['token'];click('修改密码并重新登录');wait('location.pathname==="/login"');w.call('/user/me',token=old,status=401)
    check('!localStorage.getItem("music.session") && !!sessionStorage.getItem("music.admin.session")')
    fill('账号',PREFIX+'a');fill('密码',password+'x');click('登录');wait('!!localStorage.getItem("music.session")')
    passed('改密使旧会话失效，用户和管理员会话隔离')
    inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows()[0].close();true');time.sleep(.5)
    assert inspect('process.mainModule.require("electron").BrowserWindow.getAllWindows().length')==0
    inspect('process.mainModule.require("electron").app.emit("activate");true');browser('connect',str(evaluate_port()))
    wait('!!document.querySelector(".user-profile-link") || !!localStorage.getItem("music.session")')
    check('!!localStorage.getItem("music.session") && !sessionStorage.getItem("music.admin.session")')
    passed('关闭窗口销毁播放器，Dock重开恢复用户登录，管理员临时会话消失')
    browser('screenshot','--full',str(ART/'desktop.png'))
    assert not browser('errors').strip(),browser('errors')
    passed('Electron渲染器无未处理异常')
    inspect('setTimeout(()=>process.mainModule.require("electron").app.quit(),100);true')
    PROCESS.wait(timeout=15)
    passed('应用正常退出并结束本次Electron主进程')

CDP=0
def evaluate_port():return CDP

def cleanup():
    ids=w.dev.sql("USE `"+w.ENV['MYSQL_DATABASE']+"`; SELECT id FROM sys_user WHERE username IN ('"+PREFIX+"a','"+PREFIX+"b');",w.ENV).stdout.split()
    if ids:
        joined=','.join(str(int(x)) for x in ids)
        w.dev.sql(f"USE `{w.ENV['MYSQL_DATABASE']}`; DELETE l FROM comment_like l JOIN comment c ON c.id=l.comment_id WHERE c.user_id IN ({joined}); DELETE FROM comment_like WHERE user_id IN ({joined}); DELETE FROM comment WHERE user_id IN ({joined});",w.ENV)
    w.cleanup()

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--app',type=Path,required=True,help='.app目录');p.add_argument('--without-vite',action='store_true');group=p.add_mutually_exclusive_group();group.add_argument('--playback-only',action='store_true');group.add_argument('--sources-only',action='store_true');args=p.parse_args()
    web_running=False
    try:
        if args.without_vite:
            web_running='运行中' in subprocess.run(['python3','scripts/web.py','status'],cwd=ROOT,capture_output=True,text=True).stdout
            subprocess.run(['python3','scripts/web.py','stop'],cwd=ROOT,check=True)
        (focused_playback if args.playback_only else source_playback if args.sources_only else run)(args.app.resolve()/'Contents/MacOS/MusicDreamer')
        if args.without_vite:passed('Vite停止期间发行app'+('专项复验' if args.playback_only or args.sources_only else '业务回归')+'通过')
        (ART/'result.json').write_text(json.dumps({'prefix':PREFIX,'app':str(args.app),'checks':CHECKS},ensure_ascii=False,indent=2))
        print('RESULT:',ART/'result.json')
    except Exception:
        try:print(browser('snapshot','-i'));print(browser('eval','document.querySelector(".error")?.innerText||""'));browser('screenshot',str(ART/'failure.png'))
        except Exception:pass
        raise
    finally:
        close_app()
        try:browser('close')
        except Exception:pass
        cleanup()
        if web_running:subprocess.run(['python3','scripts/web.py','start'],cwd=ROOT,check=True)
