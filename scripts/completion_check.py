#!/usr/bin/env python3
"""验证统计、缓存、资料与改密；只修改并清理本次生成的两个账号。"""
import uuid
import json
import urllib.request
import urllib.error
from concurrent.futures import ThreadPoolExecutor
import dev
import workflow_check as w
w.PREFIX='cmp_'+uuid.uuid4().hex[:10]
call=w.call

def run():
    old,new='Completion123!','ChangedPassword123!'
    admin=w.login('admin','MusicDev123!')['token']
    for suffix in ['a','b']:
        call('/auth/register','POST',{'username':w.PREFIX+suffix,'password':old,'nickname':'补全回归'})
    me=w.login(w.PREFIX+'a',old);t=me['token'];second=w.login(w.PREFIX+'a',old)['token'];other=w.login(w.PREFIX+'b',old)['token']
    call('/user/update','PUT',{'id':me['userId'],'nickname':'已修改昵称','email':'demo@example.com','phone':'13812345678','role':1,'avatar':'/file/preview/999'},t)
    profile=call('/user/me',token=t)
    assert profile['nickname']=='已修改昵称' and profile['role']==0 and 'password' not in profile
    call('/user/update','PUT',{'id':me['userId'],'nickname':'x','email':'bad'},t,status=400)
    image=w.upload(w.png_bytes(),'profile.png','image',t)
    call('/user/avatar','POST',{'fileId':image['id']},other,status=400)
    avatar=call('/user/avatar','POST',{'fileId':image['id']},t)
    assert call(avatar)[0]==w.png_bytes()
    call('/file/delete/'+str(image['id']),'DELETE',token=t,status=409)
    # 同一文件的绑定和删除只能成功一个；仅使用本次账号上传的临时图片。
    def request_status(path,method,body=None):
        payload=json.dumps(body).encode() if body is not None else None
        req=urllib.request.Request(w.BASE+path,data=payload,method=method,headers={'Authorization':'Bearer '+t,'Content-Type':'application/json'})
        try:response=urllib.request.urlopen(req,timeout=15)
        except urllib.error.HTTPError as error:response=error
        with response:response.read();return response.status
    for _ in range(6):
        candidate=w.upload(w.png_bytes(),'concurrent.png','image',t)['id']
        with ThreadPoolExecutor(max_workers=2) as pool:
            bind=pool.submit(request_status,'/user/avatar','POST',{'fileId':candidate})
            delete=pool.submit(request_status,'/file/delete/'+str(candidate),'DELETE')
            outcomes=(bind.result(),delete.result())
        assert outcomes in [(200,409),(400,200)],outcomes
        if outcomes[0]==200:assert call('/file/avatar/'+str(me['userId']))[0]==w.png_bytes()
    artist=call('/singer/save' ,'POST',{'singerName':w.PREFIX,'introduction':'补全测试音乐人'},t);sid=artist['id']
    call(f'/singer/audit/{sid}?status=1&revision=1','PUT',token=admin)
    audio=w.upload(w.wav_bytes(),'completion.wav','song',t)
    form={'songName':w.PREFIX,'audioFileId':audio['id'],'coverFileId':image['id'],'duration':2,'lyric':'补全回归临时数据'}
    song=call('/song/submit','POST',form,t)['id'];url=f'/song/public/{song}'
    call(f'/song/{song}/audit?status=1&revision=1','PUT',token=admin)
    call(url);call(url)  # 预热 Redis 缓存。
    for _ in range(3):call(url+'/play','POST')
    assert call(url)['playCount']==3
    for _ in range(2):call('/user/history/'+str(song),'POST',token=t)
    assert call('/user/history',token=t)['total']==1
    def ranked(kind):
        return next(x for x in call('/song/public/ranking?type='+kind+'&size=50')['records'] if x['id']==song)
    assert ranked('week')['weekPlays']==3
    call('/user/history','DELETE',token=t)
    assert ranked('week')['weekPlays']==3
    db=w.ENV['MYSQL_DATABASE']
    dev.sql(f"USE `{db}`; INSERT INTO song_play_daily(song_id,play_date,plays) VALUES({song},DATE_SUB(CURRENT_DATE(),INTERVAL 8 DAY),2);",w.ENV)
    assert ranked('rising')['weekPlays']==3 and ranked('rising')['prevPlays']==2
    call('/singer/profile','PUT',{'singerName':w.PREFIX+'改名','introduction':'重新审核'},t)
    call(url,status=404);call(f'/file/song/{song}/audio',status=404);call(f'/singer/public/{sid}',status=404)
    call(f'/singer/audit/{sid}?status=1&revision=2','PUT',token=admin)
    assert call(url)['singerName']==w.PREFIX+'改名'
    call('/song/'+str(song),'PUT',{**form,'songName':w.PREFIX+'新版'},t)
    call(url,status=404)
    call(f'/song/{song}/audit?status=1&revision=2','PUT',token=admin)
    assert call(url)['songName']==w.PREFIX+'新版'
    call(f'/song/{song}/offline?revision=2&reason=regression','POST',token=admin)
    call(url,status=404);call(f'/file/song/{song}/audio',status=404)
    call('/song/'+str(song),'DELETE',token=other,status=403)
    call('/song/'+str(song),'DELETE',token=t)
    assert call('/song/mine/stats',token=t)['total']==0
    call('/auth/password','POST',{'oldPassword':'wrong','newPassword':new},t,status=400)
    call('/auth/password','POST',{'oldPassword':old,'newPassword':'short'},t,status=400)
    call('/auth/password','POST',{'oldPassword':old,'newPassword':new},t)
    call('/user/me',token=t,status=401);call('/user/me',token=second,status=401)
    call('/auth/login','POST',{'username':w.PREFIX+'a','password':old},status=400)
    fresh=w.login(w.PREFIX+'a',new)['token'];assert call('/user/me',token=fresh)['id']==me['userId']
    assert call('/user/me',token=other)['username']==w.PREFIX+'b'
    call('/auth/logout','POST',token=fresh);call('/auth/logout','POST',token=other);call('/auth/logout','POST',token=admin)
    print(f'PASS: {w.checks} HTTP checks; daily counts, history isolation, cache visibility, profile, avatar ownership, password and multi-session revocation.')

if __name__=='__main__':
    try:run()
    finally:w.cleanup()
