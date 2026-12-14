#!/usr/bin/env python3
"""Prepare a copied workspace without creating an empty replacement for the original database."""
from pathlib import Path
import re,secrets
ROOT=Path(__file__).resolve().parents[1]
LOCAL=ROOT/'.local'
if not (LOCAL/'mysql/mysql').is_dir():
 raise SystemExit('尚未复制原数据库：请先将原项目 .local/mysql 复制到本项目 .local/mysql，再运行本脚本。不会初始化空库。')
marker=LOCAL/'workspace-prepared'
if marker.exists() and marker.read_text()==str(ROOT):
 print('当前工作区配置已经准备好，不覆盖凭证。');raise SystemExit(0)
p=ROOT/'.env.local'
if not p.exists():raise SystemExit('缺少原 .env.local；需要原数据库凭证，不能自动重置。')
values={'MYSQL_PORT':'43316','REDIS_PORT':'46379','NACOS_PORT':'38848','NACOS_GRPC_PORT':'39848','NACOS_SERVER_ADDR':'127.0.0.1:38848','FILE_STORAGE_ROOT':str(ROOT/'data/music-file'),'JWT_SECRET':secrets.token_hex(32),'FRONTEND_ORIGINS':'http://localhost:5173,http://127.0.0.1:5173,http://localhost:5174,http://127.0.0.1:5174'}
for i,m in enumerate(['gateway','user','auth','singer','song','playlist','notice','file']):values[m.upper()+'_PORT']=str(48080+i)
s=p.read_text()
for k,v in values.items():s=re.sub(r'(?m)^'+k+'=.*$',lambda _:k+'='+v,s)
p.write_text(s);p.chmod(0o600);marker.write_text(str(ROOT))
print('新工作区独立端口已配置，保留数据库账号密码，存储目录指向当前项目。')
