#!/usr/bin/env python3
"""Real HTTP regression against this checkout's isolated development environment.
Creates its own wf_<timestamp> accounts/files. Cleanup only those exact IDs.
"""
import io,json,math,struct,time,urllib.request,urllib.error,uuid,wave,zlib
from pathlib import Path
import dev
ENV=dev.load_env();BASE='http://127.0.0.1:'+ENV['GATEWAY_PORT'];PREFIX='wf_'+str(int(time.time()));checks=0

def call(path,method='GET',body=None,token=None,status=200,headers=None):
 global checks
 h=dict(headers or {})
 if token:h['Authorization']='Bearer '+token
 if body is not None and not isinstance(body,bytes):body=json.dumps(body).encode();h['Content-Type']='application/json'
 req=urllib.request.Request(BASE+path,data=body,headers=h,method=method)
 try:r=urllib.request.urlopen(req,timeout=90)
 except urllib.error.HTTPError as e:r=e
 raw=r.read();assert r.status==status,(method,path,r.status,raw[:350])
 checks+=1
 if 'application/json' in r.headers.get('Content-Type',''):
  data=json.loads(raw)
  if status==200:assert data['code']==200,(path,data)
  return data.get('data')
 return raw,r.headers

def wav_bytes(seconds=2,freq=262):
 out=io.BytesIO()
 with wave.open(out,'wb') as w:
  w.setnchannels(1);w.setsampwidth(2);w.setframerate(22050)
  frames=bytearray()
  for i in range(22050*seconds):
   t=i/22050;fade=min(1,t*8,(seconds-t)*8);v=sum(math.sin(2*math.pi*f*t) for f in [freq,freq*1.25,freq*1.5])/3
   frames.extend(struct.pack('<h',int(8000*v*fade)))
  w.writeframes(frames)
 return out.getvalue()

def png_bytes():
 def chunk(kind,data):return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data)&0xffffffff)
 return b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',2,2,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(b'\x00'+b'\xc6\xf2\x4e'*2+b'\x00'+b'\xc6\xf2\x4e'*2))+chunk(b'IEND',b'')

def upload(data,name,kind,token,status=200):
 boundary='music'+uuid.uuid4().hex
 body=(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\nContent-Type: application/octet-stream\r\n\r\n').encode()+data+f'\r\n--{boundary}--\r\n'.encode()
 return call('/file/upload/'+kind,'POST',body,token,status,{'Content-Type':'multipart/form-data; boundary='+boundary})

def login(name,password):return call('/auth/login','POST',{'username':name,'password':password})

def run():
 admin=login('admin','MusicDev123!')['token'];password='Workflow123!'
 for suffix in ['a','b']:call('/auth/register','POST',{'username':PREFIX+suffix,'password':password,'nickname':'流程回归测试'})
 a=login(PREFIX+'a',password);b=login(PREFIX+'b',password);t=a['token'];other=b['token']
 assert 'password' not in call('/user/me',token=t)
 call('/song/mine',status=401)
 call('/song/admin/page',token=t,status=403)
 call('/singer/page',token=t,status=403,headers={'X-User-Role':'1','X-User-Id':'1'})
 call('/user/update','PUT',{'id':b['userId'],'nickname':'hacked'},t,status=403)
 call('/user/update','PUT',{'id':a['userId'],'nickname':'安全昵称','role':1},t)
 assert call('/user/me',token=t)['role']==0
 upload(wav_bytes(),'before.wav','song',t,status=403)
 call('/singer/save','POST',{'userId':b['userId'],'singerName':'冒名申请','introduction':'test'},t,status=403)
 apply={'singerName':'流程验证音乐人','introduction':'验证驳回、修改与审核通过。'}
 singer=call('/singer/save','POST',apply,t);sid=singer['id']
 call('/singer/audit/'+str(sid)+'?status=1&revision=1','PUT',token=t,status=403)
 call('/singer/audit/'+str(sid)+'?status=2&revision=1','PUT',token=admin,status=400)
 call('/singer/audit/'+str(sid)+'?status=2&revision=1&reason=please-revise','PUT',token=admin)
 assert call('/singer/me',token=t)['reviewReason']=='please-revise'
 call('/singer/save','POST',apply,t)
 call('/singer/audit/'+str(sid)+'?status=1&revision=2','PUT',token=admin)
 call('/singer/audit/'+str(sid)+'?status=1&revision=2','PUT',token=admin,status=409)
 upload(b'not audio','fake.mp3','song',t,status=400)
 upload(b'not image','fake.png','image',t,status=400)
 audio=wav_bytes();f=upload(audio,'valid.wav','song',t);fid=f['id']
 cover=upload(png_bytes(),'cover.png','image',t)
 call('/file/preview/'+str(fid),token=other,status=403)
 call('/file/preview/'+str(fid),status=401)
 assert 'relativePath' not in call('/file/info/'+str(fid),token=t)
 own=call('/file/page',token=other);assert all(x['uploaderId']==b['userId'] for x in own['records'])
 form={'songName':PREFIX+'回归作品','audioFileId':fid,'coverFileId':cover['id'],'duration':2,'lyric':'回归测试专用'}
 call('/song/submit','POST',form,other,status=403)
 song=call('/song/submit','POST',form,t);id=song['id'];url='/file/song/'+str(id)+'/audio'
 call('/song/public/'+str(id),status=404);call(url,status=404)
 call('/song/'+str(id)+'/audit?status=1&revision=1','PUT',token=t,status=403)
 call('/song/'+str(id)+'/audit?status=3&revision=1&reason=revise-song','PUT',token=admin)
 assert any(s['id']==id and s['reviewReason']=='revise-song' for s in call('/song/mine',token=t))
 call('/song/'+str(id),'PUT',form,other,status=403)
 call('/song/'+str(id),'PUT',form,t)
 call('/song/'+str(id)+'/audit?status=1&revision=2','PUT',token=admin)
 call('/song/'+str(id)+'/audit?status=1&revision=2','PUT',token=admin,status=409)
 assert call('/song/public/'+str(id))['songName']==form['songName']
 assert call('/file/song/'+str(id)+'/cover')[0]==png_bytes()
 data,headers=call(url,status=206,headers={'Range':'bytes=0-63'});assert data==audio[:64] and headers['Content-Range'].startswith('bytes 0-63/')
 assert any(s['id']==id for s in call('/song/public/page?q='+PREFIX)['records'])
 call('/song/public/'+str(id)+'/play','POST');assert call('/song/public/'+str(id))['playCount']==1
 call('/file/delete/'+str(fid),'DELETE',token=t,status=409)
 call('/song/'+str(id)+'/withdraw','POST',token=t)
 call(url,status=404);call('/song/public/'+str(id),status=404)
 assert not any(s['id']==id for s in call('/song/public/page?q='+PREFIX)['records'])
 call('/auth/logout','POST',token=t);call('/song/mine',token=t,status=401)
 print(f'PASS: {checks} HTTP checks; full publishing flow, rejection/resubmission, access control, real byte-range playback, withdrawal, logout.')


def cleanup():
 # Exact generated prefix only; never clean unrelated application data.
 rows=dev.sql("USE `"+ENV['MYSQL_DATABASE']+"`; SELECT id FROM sys_user WHERE username IN ('"+PREFIX+"a','"+PREFIX+"b');",ENV).stdout.split()
 if not rows:return
 ids=','.join(str(int(x)) for x in rows);db=ENV['MYSQL_DATABASE']
 rel=dev.sql(f'USE `{db}`; SELECT relative_path FROM file_metadata WHERE uploader_id IN ({ids});',ENV).stdout.splitlines()
 dev.sql(f'USE `{db}`; START TRANSACTION; DELETE FROM review_event WHERE recipient_id IN ({ids}); DELETE FROM notice WHERE user_id IN ({ids}); DELETE FROM user_collect WHERE user_id IN ({ids}); DELETE FROM play_history WHERE user_id IN ({ids}); DELETE FROM user_avatar WHERE user_id IN ({ids}); DELETE d FROM song_play_daily d JOIN song s ON s.id=d.song_id JOIN singer a ON a.id=s.singer_id WHERE a.user_id IN ({ids}); DELETE ps FROM playlist_song ps JOIN playlist p ON p.id=ps.playlist_id WHERE p.user_id IN ({ids}); DELETE FROM playlist WHERE user_id IN ({ids}); DELETE s FROM song s JOIN singer a ON a.id=s.singer_id WHERE a.user_id IN ({ids}); DELETE FROM file_metadata WHERE uploader_id IN ({ids}); DELETE FROM singer WHERE user_id IN ({ids}); DELETE FROM sys_user WHERE id IN ({ids}); COMMIT;',ENV)
 root=Path(ENV['FILE_STORAGE_ROOT']).resolve()
 for name in rel:
  f=(root/name).resolve()
  if f.is_relative_to(root):f.unlink(missing_ok=True)

if __name__=='__main__':
 try:run()
 finally:cleanup()
