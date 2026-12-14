#!/usr/bin/env python3
"""Start/stop this checkout's Vue development server, tracked by PID ownership."""
import argparse,os,signal,urllib.request
import dev

def ready():
 try:
  with urllib.request.urlopen('http://127.0.0.1:5174/',timeout=3) as r:return r.status==200
 except OSError:return False

if __name__=='__main__':
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('command',choices=['start','stop','status']);args=p.parse_args()
 if args.command=='start':
  env=dev.load_env();env['API_TARGET']='http://127.0.0.1:'+env['GATEWAY_PORT'];dev.ensure_free('frontend',5174)
  entry=dev.ROOT/'frontend/node_modules/vite/bin/vite.js'
  if not entry.exists():raise SystemExit('先运行 npm ci --prefix frontend')
  dev.launch('frontend',['node',str(entry),str(dev.ROOT/'frontend'),'--host','127.0.0.1'],env,str(entry))
  dev.wait_for('frontend',ready,60);print('前端：http://127.0.0.1:5174/')
 elif args.command=='stop':
  pid=dev.owned_pid('frontend')
  if pid:os.kill(pid,signal.SIGTERM);print('已停止本项目前端')
 else:print('http://127.0.0.1:5174/ '+('运行中（本项目）' if dev.owned_pid('frontend') and ready() else '未运行'))
