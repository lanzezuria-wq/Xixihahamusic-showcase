#!/usr/bin/env python3
"""Real HTTP checks for portals, revision review, notices and private music libraries."""
import os,signal,subprocess,sys,time,urllib.parse
import workflow_check as w
import dev
w.PREFIX='lib_'+str(int(time.time()))

def call(*args,**kwargs):return w.call(*args,**kwargs)
def wait_notice(token,minimum):
 deadline=time.monotonic()+20
 while time.monotonic()<deadline:
  rows=call('/notice/mine',token=token)['records']
  if len(rows)>=minimum:return rows
  time.sleep(.4)
 raise AssertionError('Notification delivery did not complete')

def run():
 admin=call('/auth/admin/login','POST',{'username':'admin','password':'MusicDev123!'})['token']
 for suffix in ['a','b']:call('/auth/register','POST',{'username':w.PREFIX+suffix,'password':'Workflow123!','nickname':'音乐库回归'})
 a=w.login(w.PREFIX+'a','Workflow123!');b=w.login(w.PREFIX+'b','Workflow123!');t=a['token'];other=b['token']
 call('/auth/admin/login','POST',{'username':w.PREFIX+'a','password':'Workflow123!','role':1},status=403)
 call('/user/page',token=t,status=403);call('/notice/admin/audits',token=t,status=403)
 users=call('/user/page?q='+w.PREFIX,token=admin);assert users['total']==2 and all('password' not in u for u in users['records'])
 call('/user/delete/'+str(a['userId']),'DELETE',token=admin,status=405)
 singer=call('/singer/save','POST',{'singerName':w.PREFIX,'introduction':'revision test'},t);sid=singer['id']
 call('/singer/audit/'+str(sid)+'?status=1&revision=99','PUT',token=admin,status=409)
 call('/singer/audit/'+str(sid)+'?status=1&revision=1','PUT',token=admin)
 audio=w.upload(w.wav_bytes(),'library.wav','song',t);cover=w.upload(w.png_bytes(),'library.png','image',t)
 form={'songName':w.PREFIX+'song','audioFileId':audio['id'],'coverFileId':cover['id'],'duration':2,'lyric':'not public until review'}
 id=call('/song/submit','POST',form,t)['id']
 call('/song/'+str(id),'PUT',form,t)
 call('/song/'+str(id)+'/audit?status=1&revision=1','PUT',token=admin,status=409)
 call('/song/'+str(id)+'/audit?status=3&revision=2&reason=revise','PUT',token=admin)
 call('/song/'+str(id),'PUT',form,t)
 call('/song/'+str(id)+'/audit?status=1&revision=3','PUT',token=admin)
 call('/song/'+str(id)+'/audit?status=1&revision=3','PUT',token=admin,status=409)
 rows=wait_notice(t,3);assert len({r['id'] for r in rows})==3
 msg=rows[0]['id'];call('/notice/'+str(msg)+'/read','PUT',token=other,status=404)
 call('/notice/'+str(msg)+'/read','PUT',token=t);call('/notice/'+str(msg)+'/read','PUT',token=t)
 assert call('/notice/unread-count',token=t)==2
 call('/notice/read-all','PUT',token=t);assert call('/notice/unread-count',token=t)==0
 audits=call('/notice/audits/mine',token=t);assert audits['total']==3 and {r['revision'] for r in audits['records'] if r['businessType']=='SONG'}=={2,3}
 assert call('/notice/audits/mine',token=other)['total']==0
 for _ in range(2):call('/user/collections/song/'+str(id),'PUT',token=other)
 assert call('/user/collections?type=song',token=other)['total']==1
 call('/user/collections/song/'+str(id),'DELETE',token=other);call('/user/collections/song/'+str(id),'PUT',token=other)
 assert call('/user/collections/song/'+str(id),token=other)['collected']
 playlist=call('/playlist','POST',{'playlistName':w.PREFIX,'description':'private by default','coverFileId':cover['id']},t)['id'];p='/playlist/'+str(playlist)
 assert call(p,token=t)['visibility']==0
 call(p,token=other,status=404);call('/playlist/public/'+str(playlist),status=404)
 call('/file/playlist/'+str(playlist)+'/cover',status=404)
 call('/file/playlist-private/'+str(playlist)+'/cover',token=other,status=404)
 assert call('/file/playlist-private/'+str(playlist)+'/cover',token=t)[0]==w.png_bytes()
 call('/file/preview/'+str(cover['id']),token=admin,status=403)
 call(p+'/songs/'+str(id),'PUT',token=other,status=404)
 call(p,'PUT',{'playlistName':'overwrite','visibility':1},other,status=404)
 for _ in range(2):call(p+'/songs/'+str(id),'PUT',token=t)
 assert len(call(p,token=t)['songs'])==1
 call(p+'/songs/'+str(id),'DELETE',token=t);call(p+'/songs/'+str(id),'PUT',token=t)
 assert len(call(p,token=t)['songs'])==1
 public={'playlistName':w.PREFIX,'description':'public','coverFileId':cover['id'],'visibility':1};call(p,'PUT',public,t)
 assert call('/file/playlist/'+str(playlist)+'/cover')[0]==w.png_bytes()
 assert len(call('/playlist/public/'+str(playlist))['songs'])==1
 for _ in range(2):call('/user/collections/playlist/'+str(playlist),'PUT',token=other)
 assert call('/user/collections?type=playlist',token=other)['total']==1
 private={**public,'visibility':0};call(p,'PUT',private,t)
 unavailable=call('/user/collections?type=playlist',token=other)['records'][0];assert not unavailable['available'] and 'playlistName' not in unavailable and 'coverUrl' not in unavailable
 call('/file/playlist/'+str(playlist)+'/cover',status=404)
 call(p,'PUT',public,t)
 for _ in range(2):call('/user/history/'+str(id),'POST',token=other)
 assert call('/user/history',token=other)['total']==1
 call('/user/history/'+str(id),'DELETE',token=other);assert call('/user/history',token=other)['total']==0
 call('/user/history/'+str(id),'POST',token=other)
 # Stop only this checkout's notification worker; review must still commit while it is offline.
 pid=dev.owned_pid('music-notice');assert pid
 os.kill(pid,signal.SIGTERM)
 deadline=time.monotonic()+30
 while dev.owned_pid('music-notice') and time.monotonic()<deadline:time.sleep(.2)
 assert not dev.owned_pid('music-notice')
 call('/song/'+str(id)+'/offline?revision=3&reason=offline-test','POST',token=admin)
 call('/song/public/'+str(id),status=404);call('/file/song/'+str(id)+'/audio',status=404)
 assert not call('/user/collections?type=song',token=other)['records'][0]['available']
 assert not call('/user/history',token=other)['records'][0]['available']
 assert call('/playlist/public/'+str(playlist))['songs']==[]
 assert not call(p,token=t)['songs'][0]['available']
 call('/user/history/'+str(id),'POST',token=other,status=404)
 # dev.py owns immutable runtime JARs, so rebuilding does not disturb running services.
 with (dev.LOCAL/'logs/library-check-restart.log').open('w') as log:
   subprocess.run([sys.executable,str(dev.ROOT/'scripts/dev.py'),'start'],cwd=dev.ROOT,stdout=log,stderr=subprocess.STDOUT,check=True)
 rows=wait_notice(t,4);assert len(rows)==4
 time.sleep(3.2);assert call('/notice/mine',token=t)['total']==4
 assert call('/notice/admin/audits?q='+w.PREFIX,token=admin)['total']==4
 call('/user/history','DELETE',token=other);assert call('/user/history',token=other)['total']==0
 call(p,'DELETE',token=other,status=404);call(p,'DELETE',token=t)
 assert not call('/user/collections?type=playlist',token=other)['records'][0]['available']
 print(f'PASS: {w.checks} HTTP checks. Portals, stale/duplicate review, private covers/playlists, idempotent collections/playlist songs, history, offline notification recovery without duplicates.')

if __name__=='__main__':
 try:run()
 finally:
  try:w.cleanup()
  finally:
   if not dev.owned_pid('music-notice'):
    with (dev.LOCAL/'logs/library-check-recovery.log').open('a') as log:subprocess.run([sys.executable,str(dev.ROOT/'scripts/dev.py'),'start'],cwd=dev.ROOT,stdout=log,stderr=subprocess.STDOUT)
