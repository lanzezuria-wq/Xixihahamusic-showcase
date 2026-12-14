#!/usr/bin/env python3
"""悦享音乐桌面工程入口；只管理本脚本启动的Electron进程。"""
import argparse,json,os,shutil,signal,subprocess,sys,time
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
DESKTOP=ROOT/'desktop'
STATE=ROOT/'.local/pids/music-desktop.json'

def node_runtime():
    candidates=[os.environ.get('MUSIC_DESKTOP_NODE'),shutil.which('node'),str(Path.home()/'.local/share/codex-skill-tools/node/bin/node')]
    for item in candidates:
        if not item or not Path(item).is_file():continue
        result=subprocess.run([item,'--version'],capture_output=True,text=True)
        try:version=tuple(map(int,result.stdout.strip().lstrip('v').split('.')[:2]))
        except ValueError:continue
        if version>=(22,13):return str(Path(item).resolve())
    raise RuntimeError('桌面打包需Node 22.13以上，请安装受支持的Node，或设置MUSIC_DESKTOP_NODE指向独立解释器。')

def environment():
    node=node_runtime();env={**os.environ,'PATH':str(Path(node).parent)+os.pathsep+os.environ.get('PATH','')}
    env.pop('ELECTRON_RUN_AS_NODE',None)
    return node,env

def npm(*args):
    _node,env=environment()
    cli=DESKTOP/'node_modules/npm/bin/npm-cli.js'
    command=[_node,str(cli)] if cli.exists() else ['npm']
    subprocess.run([*command,'--prefix',str(DESKTOP),*args],cwd=ROOT,env=env,check=True)

def install():
    npm('ci')
    node,env=environment()
    subprocess.run([node,str(DESKTOP/'node_modules/electron/install.js')],env=env,check=True)

def owned():
    if not STATE.exists():return None
    try:
        state=json.loads(STATE.read_text());pid=int(state['pid'])
        command=subprocess.run(['ps','-p',str(pid),'-o','command='],capture_output=True,text=True).stdout
        return pid if str(DESKTOP) in command and 'Electron' in command else None
    except (ValueError,KeyError,OSError):return None

def start():
    if owned():print('桌面客户端已运行（本脚本启动）。');return
    binary=DESKTOP/'node_modules/electron/dist/Electron.app/Contents/MacOS/Electron'
    if not binary.exists():raise RuntimeError('桌面依赖未就绪，请先执行 python3 scripts/desktop.py install。')
    npm('run','prepare:web');_node,env=environment()
    STATE.parent.mkdir(parents=True,exist_ok=True)
    (ROOT/'.local/logs').mkdir(parents=True,exist_ok=True)
    with (ROOT/'.local/logs/music-desktop.log').open('a') as log:
        child=subprocess.Popen([str(binary),str(DESKTOP)],cwd=ROOT,env=env,stdout=log,stderr=log,start_new_session=True)
    STATE.write_text(json.dumps({'pid':child.pid}));print('已启动悦享音乐桌面客户端，PID',child.pid)

def stop():
    pid=owned()
    if not pid:print('没有本脚本管理的桌面客户端进程。');return
    os.kill(pid,signal.SIGTERM);end=time.monotonic()+15
    while owned() and time.monotonic()<end:time.sleep(.2)
    if owned():raise RuntimeError('客户端尚未退出，请从客户端菜单退出；未按端口强制终止。')
    STATE.unlink(missing_ok=True);print('本项目桌面客户端已停止。')

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command',choices=['install','start','stop','status','make','package','test'])
    args=parser.parse_args()
    try:
        if args.command=='install':install()
        elif args.command=='start':start()
        elif args.command=='stop':stop()
        elif args.command=='status':print('运行中（本脚本启动）' if owned() else '本脚本未启动客户端；独立.app请在Dock查看。')
        else:npm('run',args.command)
    except (RuntimeError,subprocess.CalledProcessError) as error:print('失败：'+str(error),file=sys.stderr);raise SystemExit(1)
