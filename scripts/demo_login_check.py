#!/usr/bin/env python3
"""Verify local demo autofill without logging in; requires Chrome and agent-browser."""
import shutil
import subprocess
import uuid
from pathlib import Path


def main():
    binary = shutil.which('agent-browser') or str(Path.home()/'.local/bin/agent-browser')
    session = 'demo-login-check-' + uuid.uuid4().hex[:10]
    def run(*args):
        r = subprocess.run([binary,'--session',session,*args],capture_output=True,text=True,timeout=60)
        if r.returncode:raise RuntimeError(r.stdout+r.stderr)
        return r.stdout
    def click(label):run('find','role','button','click','--name',label,'--exact')
    def fields(username,password):
        run('wait','--fn','document.querySelector("input[autocomplete=username]")?.value==='+repr(username))
        run('eval','(()=>{if(document.querySelector("input[type=password]").value!=='+repr(password)+'||document.querySelector("input[type=password]").type!=="password")throw Error("填充密码或掩码错误");return true;})()')
    try:
        run('--executable-path','/Applications/Google Chrome.app/Contents/MacOS/Google Chrome','open','http://127.0.0.1:5174/login')
        run('network','requests','--clear')
        click('填充用户演示账号');fields('listener_demo','MusicDemo123!')
        click('填充管理员演示账号')
        run('wait','--url','**/admin/login?demo=admin');fields('admin','MusicDev123!')
        run('set','viewport','390','844')
        run('eval','(()=>{const form=document.querySelector("form").getBoundingClientRect();if(form.left<0||form.right>innerWidth||[...document.querySelectorAll(".demo-options button")].some(b=>b.getBoundingClientRect().right>innerWidth))throw Error("手机后台表单裁切");return true;})()')
        click('填充用户演示账号')
        run('wait','--url','**/login?demo=user');fields('listener_demo','MusicDemo123!')
        assert 'No requests captured' in run('network','requests','--filter','/auth/')
        click('立即注册')
        run('eval','(()=>{if(document.querySelector(".demo-accounts"))throw Error("注册页出现演示填充");return true;})()')
        bundles=list((Path(__file__).resolve().parents[1]/'frontend/dist/assets').glob('*.js'))
        assert bundles, '先运行 npm run build --prefix frontend'
        for p in bundles:
            assert 'MusicDev123!' not in p.read_text() and 'MusicDemo123!' not in p.read_text()
        print('PASS：用户/管理员填充、跨页挂载回归、密码掩码、不自动提交、注册页隐藏、生产包无演示密码')
    finally:
        subprocess.run([binary,'--session',session,'close'],capture_output=True,timeout=15)


if __name__=='__main__':main()
