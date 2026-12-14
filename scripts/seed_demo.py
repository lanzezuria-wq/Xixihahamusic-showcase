#!/usr/bin/env python3
"""Opt-in original synthetic audio; creates demo data through real review APIs."""
import argparse
import workflow_check as w

def main():
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('--confirm-demo',action='store_true',required=True);p.parse_args()
 # Stable account is a local teaching fixture; never execute in production.
 try:demo=w.login('music_demo','MusicDemo123!')
 except AssertionError:
  w.call('/auth/register','POST',{'username':'music_demo','password':'MusicDemo123!','nickname':'悦享演示音乐人'})
  demo=w.login('music_demo','MusicDemo123!')
 try:w.login('listener_demo','MusicDemo123!')
 except AssertionError:w.call('/auth/register','POST',{'username':'listener_demo','password':'MusicDemo123!','nickname':'悦享听众'})
 t=demo['token'];admin=w.login('admin','MusicDev123!')['token'];s=w.call('/singer/me',token=t)
 if s is None:s=w.call('/singer/save','POST',{'singerName':'悦享演示音乐人','introduction':'课程演示账号。作品为程序合成的原创和弦音频，非商业音乐。'},t)
 if s['status']==0:w.call('/singer/audit/'+str(s['id'])+'?status=1&revision='+str(s['revision']),'PUT',token=admin)
 existing=w.call('/song/mine',token=t)
 for name,freq,note in [('晨间漫步',262,'明亮的C大调和弦'),('雨后慢拍',220,'舒缓的A和弦'),('蓝调时刻',196,'低回的G和弦'),('晚风来信',294,'轻盈的D和弦')]:
  if any(x['songName']==name for x in existing):continue
  f=w.upload(w.wav_bytes(24,freq),name+'.wav','song',t)
  song=w.call('/song/submit','POST',{'songName':name,'audioFileId':f['id'],'duration':24,'lyric':'演示作品 · 自生成音频\n'+note+'。\n本音频由程序合成，仅用于验证上传、审核与播放流程。'},t)
  w.call('/song/'+str(song['id'])+'/audit?status=1&revision=1','PUT',token=admin)
 print('演示作品已就绪：4首自生成WAV，不包含商用音乐。')
if __name__=='__main__':main()
