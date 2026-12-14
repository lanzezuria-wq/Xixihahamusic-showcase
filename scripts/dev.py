#!/usr/bin/env python3
"""本机开发入口：独立数据目录、按PID管理，只管理本脚本启动的进程。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess
import sys
import tarfile
import time
import urllib.request
import secrets

ROOT = Path(__file__).resolve().parents[1]
LOCAL = ROOT / '.local'
ENV_FILE = ROOT / '.env.local'
MODULES = ['user', 'auth', 'singer', 'song', 'playlist', 'notice', 'file', 'comment', 'gateway']
CORE = ['user', 'auth', 'singer', 'song', 'playlist', 'notice', 'file', 'comment', 'gateway']
MYSQL_HOME = Path(os.environ.get('MYSQL_HOME', '/usr/local/mysql'))
MYSQL = str(MYSQL_HOME / 'bin/mysql')
MYSQLD = str(MYSQL_HOME / 'bin/mysqld')
SOCKET = f"/tmp/music-dreamer-{hashlib.sha256(str(ROOT).encode()).hexdigest()[:10]}.sock"


def load_env():
    if not ENV_FILE.exists():
        raise RuntimeError('先执行 python3 scripts/dev.py init 生成本机配置。')
    values = {}
    for line in ENV_FILE.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith('#'):
            continue
        key, sep, value = line.partition('=')
        if not sep or not re.fullmatch(r'[A-Z][A-Z0-9_]*', key):
            raise RuntimeError('本机配置必须使用 KEY=VALUE 格式。')
        values[key] = value
    return ensure_port(ENV_FILE, {**values, **{k: v for k, v in os.environ.items() if k in values}})


def ensure_port(path, env):
    """老配置升级：新增模块后补齐缺失的服务端口，不覆盖已有值。

    必须在 load_env 里做，而不是只在 init 里做。否则给项目加一个新模块后，
    已经 init 过的机器执行 start / status / check 会直接 KeyError —— 因为那些命令
    根本不走 init。补齐的端口以 GATEWAY_PORT 为基准递增，保证和已有端口同一批，
    不会出现一半 4808x 一半 3808x 的混乱。
    """
    order = ['gateway', 'user', 'auth', 'singer', 'song', 'playlist', 'notice', 'file', 'comment']
    base = int(env.get('GATEWAY_PORT', 38080))
    missing = {f'{m.upper()}_PORT': str(base + order.index(m))
               for m in MODULES if f'{m.upper()}_PORT' not in env}
    if missing:
        text = path.read_text()
        for key, value in missing.items():
            text += f'\n{key}={value}'
        path.write_text(text.rstrip('\n') + '\n')
        path.chmod(0o600)
        env.update(missing)
        print('已为新增模块补齐端口：' + ', '.join(f'{k}={v}' for k, v in missing.items()), flush=True)
    return env


def port_open(port):
    try:
        with socket.create_connection(('127.0.0.1', int(port)), timeout=.5):
            return True
    except OSError:
        return False


def owned_pid(name):
    f = LOCAL / 'pids' / f'{name}.json'
    if not f.exists():
        return None
    data = json.loads(f.read_text())
    try:
        command = subprocess.check_output(['ps', '-p', str(data['pid']), '-o', 'command='], text=True)
        markers = data['marker'] if isinstance(data['marker'], list) else [data['marker']]
        if all(marker in command for marker in markers):
            return data['pid']
    except subprocess.CalledProcessError:
        pass
    except (FileNotFoundError, PermissionError) as error:
        # 某些受限环境（CI、沙箱、被裁剪的终端）禁用 ps。此时无法用命令行特征
        # 判断 PID 是否还是本项目的进程，宁可停下来，也不能凭 PID 猜着去杀。
        raise RuntimeError('当前终端禁止执行 ps，无法校验进程归属；请在普通终端里运行本脚本。') from error
    f.unlink(missing_ok=True)
    return None


def launch(name, args, env, marker):
    if owned_pid(name):
        print(f'{name} 已运行，跳过重复启动。', flush=True)
        return
    (LOCAL / 'logs').mkdir(parents=True, exist_ok=True)
    (LOCAL / 'pids').mkdir(parents=True, exist_ok=True)
    with (LOCAL / 'logs' / f'{name}.log').open('ab') as log:
        child = subprocess.Popen(args, cwd=ROOT, env={**os.environ, **env}, stdin=subprocess.DEVNULL,
                                 stdout=log, stderr=log, start_new_session=True)
    (LOCAL / 'pids' / f'{name}.json').write_text(json.dumps({'pid': child.pid, 'marker': marker}))
    print(f'启动 {name}，PID {child.pid}', flush=True)


def log_tail(name, limit=4):
    """失败时把日志最后几行带进错误信息。

    <p>原来只提示「请查看 .local/logs/xxx.log」，但真正的死因常常只有一行
    （比如 nacos 的 Unable to access jarfile），能直接看到就不用再去翻文件。</p>
    """
    try:
        lines = (LOCAL / 'logs' / f'{name}.log').read_text(errors='replace').strip().splitlines()
    except OSError:
        return ''
    lines = lines[-limit:]
    return '' if not lines else '\n日志最后几行：\n  ' + '\n  '.join(lines)


def wait_for(name, check, timeout=90):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if check():
            return
        if not owned_pid(name):
            break
        time.sleep(1)
    raise RuntimeError(f'{name} 未就绪，请查看 .local/logs/{name}.log' + log_tail(name))


def health(port):
    try:
        with urllib.request.urlopen(f'http://127.0.0.1:{port}/actuator/health', timeout=3) as response:
            return json.load(response).get('status') == 'UP'
    except (OSError, ValueError):
        return False


def sql(text, env, password=None, check=True):
    client_env = {**os.environ}
    client_env['MYSQL_PWD'] = env['MYSQL_ROOT_PASSWORD'] if password is None else password
    result = subprocess.run([MYSQL, '--no-defaults', '--protocol=socket', f'--socket={SOCKET}',
                             '-uroot', '--default-character-set=utf8mb4', '-N', '-B'],
                            input=text, text=True, capture_output=True, env=client_env)
    if check and result.returncode:
        raise RuntimeError('MySQL初始化或查询失败：' + result.stderr.strip())
    return result


def ensure_free(name, port):
    if port_open(port) and not owned_pid(name):
        raise RuntimeError(f'端口 {port} 被其他进程占用；请修改 .env.local，不会停止其他进程。')


NACOS_VERSION = '2.3.2'


def ensure_nacos(env):
    """确保 .local/runtime/nacos 的运行包与配置就位，返回 (目录, jar 路径)。

    <p>必须由 init 和 start 共用。原来解压逻辑只写在 init 里，一旦 .local/runtime/nacos
    缺失（清理缓存、换分支、从别的机器同步仓库），start 会直接 java -jar 一个不存在的
    jar，现象是「nacos 未就绪」，而日志里只有一行 Unable to access jarfile —— 看不出
    该怎么修。改成缺失即自愈：有压缩包就解压，没有就下载一次。</p>
    """
    nacos = LOCAL / 'runtime/nacos'
    jar = nacos / 'target/nacos-server.jar'
    if not jar.exists():
        archive = LOCAL / 'downloads' / f'nacos-server-{NACOS_VERSION}.tar.gz'
        archive.parent.mkdir(parents=True, exist_ok=True)
        if not archive.exists():
            partial = archive.with_name(archive.name + '.part')
            print(f'本地缺少 Nacos {NACOS_VERSION} 运行包，下载官方发行包（约 150MB，只下一次）。', flush=True)
            subprocess.run(['curl', '-fL', '-C', '-', '--connect-timeout', '15', '--max-time', '900', '-sS',
                            f'https://github.com/alibaba/nacos/releases/download/{NACOS_VERSION}'
                            f'/nacos-server-{NACOS_VERSION}.tar.gz', '-o', str(partial)], check=True)
            partial.replace(archive)
        print('解压 Nacos 到 .local/runtime（不会写到系统目录）。', flush=True)
        target = LOCAL / 'runtime'
        target.mkdir(exist_ok=True)
        with tarfile.open(archive) as tar:
            for member in tar.getmembers():
                dest = (target / member.name).resolve()
                if not dest.is_relative_to(target.resolve()) or member.issym() or member.islnk():
                    raise RuntimeError('Nacos压缩包包含不安全路径，已停止解压。')
            tar.extractall(target, filter='data') if sys.version_info >= (3, 12) else tar.extractall(target)
        if not jar.exists():
            raise RuntimeError('Nacos 解压后仍找不到 target/nacos-server.jar；删除 .local/downloads 后重试。')
    conf = nacos / 'conf/application.properties'
    conf.parent.mkdir(parents=True, exist_ok=True)
    conf.write_text(f'''server.port={env['NACOS_PORT']}
server.address=127.0.0.1
server.servlet.contextPath=/nacos
spring.sql.init.platform=derby
nacos.inetutils.ip-address=127.0.0.1
nacos.core.auth.enabled=false
management.endpoints.web.exposure.include=health
''')
    return nacos, jar


def init(lite=False):
    LOCAL.mkdir(exist_ok=True)
    if not ENV_FILE.exists():
        text = (ROOT / '.env.example').read_text()
        values = {
            'MYSQL_PORT': '23316', 'REDIS_PORT': '26379', 'NACOS_PORT': '28848',
            'NACOS_SERVER_ADDR': '127.0.0.1:28848', 'NACOS_GRPC_PORT': '29848',
            'MYSQL_PASSWORD': secrets.token_hex(16), 'MYSQL_ROOT_PASSWORD': secrets.token_hex(24),
            'JWT_SECRET': secrets.token_hex(32), 'FILE_STORAGE_ROOT': str(ROOT / 'data/music-file'),
            **{f'{m.upper()}_PORT': str(38080 + ['gateway', 'user', 'auth', 'singer', 'song', 'playlist', 'notice', 'file', 'comment'].index(m)) for m in MODULES}
        }
        for key, value in values.items():
            text = re.sub(rf'(?m)^{key}=.*$', lambda _: f'{key}={value}', text)
        ENV_FILE.write_text(text)
        ENV_FILE.chmod(0o600)
        print('已生成 .env.local：独立端口、数据库密码和共享JWT密钥。', flush=True)
    env = load_env()  # 缺失端口由 load_env 统一补齐，这里不再重复处理
    for command in [MYSQL, MYSQLD, 'redis-server', 'redis-cli', 'java', 'mvn', 'curl']:
        if not shutil.which(command):
            # MySQL 不在 PATH 上而是靠 MYSQL_HOME 定位，换机器时最常卡这里，
            # 所以直接给出要执行的命令，而不是只说「缺少 mysql」。
            hint = '；Homebrew 装的 MySQL 请先执行 export MYSQL_HOME=/opt/homebrew/opt/mysql（Intel Mac 为 /usr/local/opt/mysql）' \
                if command in (MYSQL, MYSQLD) else ''
            raise RuntimeError(f'缺少 {command}{hint}；安装后重试，已有本机配置不会覆盖。')
    version = subprocess.check_output(['java', '-version'], stderr=subprocess.STDOUT, text=True)
    if not re.search(r'version "17(?:[.\"]|$)', version):
        raise RuntimeError('请将 JAVA_HOME 和 PATH 指向 JDK 17。')
    port_values = [env[k] for k in ['MYSQL_PORT', 'REDIS_PORT', 'NACOS_PORT'] + [f'{m.upper()}_PORT' for m in MODULES]]
    assert len(set(port_values)) == len(port_values), '本机端口配置重复'
    if lite:
        (LOCAL / 'initialized').write_text('local development only\n')
        print('轻量本机配置就绪；不需要Nacos。', flush=True)
        return
    ensure_nacos(env)
    (LOCAL / 'initialized').write_text('local development only\n')
    print('本机配置就绪；执行 python3 scripts/dev.py start 启动基础服务。', flush=True)


def infrastructure(env, lite=False):
    if not (LOCAL / 'initialized').exists():
        raise RuntimeError('先执行 python3 scripts/dev.py init。')
    db = LOCAL / 'mysql'
    ensure_free('mysql', env['MYSQL_PORT'])
    if not (db / 'mysql').exists():
        print('初始化项目独立MySQL数据目录。', flush=True)
        (LOCAL / 'logs').mkdir(parents=True, exist_ok=True)
        subprocess.run([MYSQLD, '--no-defaults', '--initialize-insecure', f'--basedir={MYSQL_HOME}',
                        f'--datadir={db}', f'--log-error={LOCAL}/logs/mysql-init.log'], check=True)
    marker = f'--datadir={db}'
    launch('mysql', [MYSQLD, '--no-defaults', f'--basedir={MYSQL_HOME}', marker,
                    f"--port={env['MYSQL_PORT']}", '--bind-address=127.0.0.1', f'--socket={SOCKET}',
                    '--mysqlx=0', '--innodb-buffer-pool-size=128M', '--performance-schema=OFF',
                    f'--pid-file={LOCAL}/mysql-server.pid', f'--log-error={LOCAL}/logs/mysql-server.log'], env, marker)
    wait_for('mysql', lambda: port_open(env['MYSQL_PORT']))
    result = sql('SELECT 1;', env, check=False)
    if result.returncode:
        blank = sql('SELECT 1;', env, password='', check=False)
        if blank.returncode:
            raise RuntimeError('独立数据库的root凭证不匹配，请核对 .env.local；不会清空已有数据。')
        sql("ALTER USER 'root'@'localhost' IDENTIFIED BY '" + env['MYSQL_ROOT_PASSWORD'].replace("'", "''") + "';", env, password='')
    for key in ['MYSQL_DATABASE', 'MYSQL_USER']:
        if not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]*', env[key]):
            raise RuntimeError(f'{key} 仅支持字母、数字和下划线。')
    dbname, user = env['MYSQL_DATABASE'], env['MYSQL_USER']
    password = env['MYSQL_PASSWORD'].replace('\\', '\\\\').replace("'", "''")
    sql(f"CREATE DATABASE IF NOT EXISTS `{dbname}` CHARACTER SET utf8mb4;\n"
        f"CREATE USER IF NOT EXISTS '{user}'@'localhost' IDENTIFIED BY '{password}';\n"
        f"ALTER USER '{user}'@'localhost' IDENTIFIED BY '{password}';\n"
        f"GRANT ALL ON `{dbname}`.* TO '{user}'@'localhost';", env)
    for filename in ['music_dreamer.sql', 'file_metadata.sql', 'publishing.sql', 'library.sql', 'comment.sql', 'completion.sql', 'demo_accounts.sql']:
        content = (ROOT / 'music-file/sql' / filename).read_text().replace('music_dreamer', dbname)
        try:
            # 显式带上 USE：每个脚本都是新会话，不指定库就会报 1046。
            # 脚本自己写 USE 也行，这里再加一层，防止以后新增脚本漏写。
            sql(f'USE `{dbname}`;\n' + content, env)
        except RuntimeError as error:
            raise RuntimeError(f'{filename} 执行失败：{error}') from error
    ensure_free('redis', env['REDIS_PORT'])
    redisdir = LOCAL / 'redis'
    redisdir.mkdir(exist_ok=True)
    redis_args = ['redis-server', '--port', env['REDIS_PORT'], '--bind', '127.0.0.1', '--protected-mode', 'yes',
                  '--appendonly', 'yes', '--dir', str(redisdir), '--maxmemory', '64mb', '--maxmemory-policy', 'noeviction']
    if env['REDIS_PASSWORD']:
        redis_args.extend(['--requirepass', env['REDIS_PASSWORD']])
    launch('redis', redis_args, env, ['redis-server', env['REDIS_PORT']])
    wait_for('redis', lambda: port_open(env['REDIS_PORT']))
    if lite: return
    ensure_free('nacos', env['NACOS_PORT'])
    nacos, jar = ensure_nacos(env)
    launch('nacos', ['java', '-Xms64m', '-Xmx256m', '-XX:ActiveProcessorCount=2', '-Dnacos.standalone=true',
                     f'-Dnacos.home={nacos}', f'-Dserver.tomcat.basedir={nacos}',
                     f'-Dspring.config.additional-location=file:{nacos}/conf/', '-jar', str(jar)], env, str(jar))
    def nacos_ready():
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{env['NACOS_PORT']}/nacos/v1/console/health/readiness", timeout=3) as r:
                return r.status == 200
        except OSError:
            return False
    wait_for('nacos', nacos_ready, 120)


def runtime_jar(module):
    # A running Spring Boot process must never load classes from a JAR Maven replaces.
    source = ROOT / f'music-{module}/target/music-{module}-1.0-SNAPSHOT.jar'
    digest = hashlib.sha256()
    with source.open('rb') as stream:
        for block in iter(lambda: stream.read(1024*1024), b''):
            digest.update(block)
    target = LOCAL / 'runtime/apps' / f'music-{module}-{digest.hexdigest()[:16]}.jar'
    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.exists(): shutil.copy2(source, target)
    return target


def start(all_services=False, lite=None, nacos=False):
    if lite and nacos:
        raise RuntimeError('--lite 与 --nacos 只能二选一。')
    env = load_env()
    mode = LOCAL / 'mode'
    previous = mode.read_text().strip() if mode.exists() else ''
    if lite is None and not nacos:
        # 不带参数时沿用上次成功启动的模式。这个项目日常跑的是 lite，
        # 敲 start 却默认去要 Nacos，会直接死在「nacos 未就绪」上，
        # 看起来像启动脚本坏了，其实只是模式换了。要切换必须显式加参数。
        lite = previous == 'lite'
        if previous:
            print('沿用上次的启动模式：' + ('lite（不需要 Nacos）' if lite else 'nacos（注册中心）')
                  + '；要切换请显式加 --lite 或 --nacos。', flush=True)
    desired = 'lite' if lite else 'nacos'
    if previous and previous != desired and any(owned_pid('music-'+m) for m in MODULES):
        raise RuntimeError('切换启动模式前先运行 python3 scripts/dev.py stop；不会混用两种路由。')
    infrastructure(env, lite)
    if lite:
        route_modules=['auth','user','singer','song','playlist','notice','file','comment']
        env['SPRING_APPLICATION_JSON']=json.dumps({'spring':{'cloud':{
            'nacos':{'discovery':{'enabled':False},'config':{'enabled':False}},
            'discovery':{'enabled':False},
            'gateway':{'routes':[{'id':'music-'+m,'uri':'http://127.0.0.1:'+env[m.upper()+'_PORT'],'predicates':['Path=/'+m+'/**']} for m in route_modules]},
            'openfeign':{'client':{'config':{name:{'url':'http://127.0.0.1:'+env[m.upper()+'_PORT']} for name,m in [('music-file','file'),('music-user','user')]}}}
        }}})
    env['SERVER_TOMCAT_THREADS_MAX']='16'
    env['SERVER_TOMCAT_THREADS_MIN_SPARE']='2'
    env['SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE']='3'
    env['SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE']='1'
    (LOCAL / 'mode').write_text('lite' if lite else 'nacos')
    subprocess.run(['mvn', '-B', '-ntp', 'package', '-DskipTests'], cwd=ROOT, check=True)
    for module in MODULES if all_services else CORE:
        name = f'music-{module}'
        port = env[f'{module.upper()}_PORT']
        ensure_free(name, port)
        jar = runtime_jar(module)
        args = ['java', '-Xms32m', '-Xmx128m', '-XX:+UseSerialGC', '-XX:ActiveProcessorCount=1',
                '-Dfile.encoding=UTF-8', '-Duser.timezone=Asia/Shanghai', '-jar', str(jar)]
        launch(name, args, env, str(jar))
        wait_for(name, lambda: health(port), 90)
    status()


def status():
    env = load_env()
    for name, key in [('mysql', 'MYSQL_PORT'), ('redis', 'REDIS_PORT'), ('nacos', 'NACOS_PORT')]:
        print(f'{name:18} {env[key]:>5}  ' + ('运行中（本项目）' if owned_pid(name) and port_open(env[key]) else '未运行'))
    for module in MODULES:
        port = env[f'{module.upper()}_PORT']
        print(f'music-{module:12} {port:>5}  ' + ('健康' if owned_pid(f'music-{module}') and health(port) else '未运行或未就绪'))
    print('启动模式：'+((LOCAL / 'mode').read_text() if (LOCAL / 'mode').exists() else 'nacos'))
    print(f"网关：http://127.0.0.1:{env['GATEWAY_PORT']}")
    if (LOCAL / 'mode').exists() and (LOCAL / 'mode').read_text()=='lite': print('Nacos：轻量演示不使用注册中心')
    else: print(f"Nacos：http://127.0.0.1:{env['NACOS_PORT']}/nacos")


def stop():
    names = ['frontend'] + [f'music-{m}' for m in reversed(MODULES)] + ['nacos', 'redis', 'mysql']
    for name in names:
        pid = owned_pid(name)
        if pid:
            os.kill(pid, signal.SIGTERM)
            deadline = time.monotonic() + 30
            while time.monotonic() < deadline and owned_pid(name):
                time.sleep(.3)
            if owned_pid(name):
                raise RuntimeError(f'{name} 未能正常停止，请检查日志；不会强制杀进程或删除数据。')
            print('已停止 ' + name, flush=True)


def self_check():
    # 加了 music-comment 后是 9 个。数量变化时必须同步检查启动顺序、端口分配和文档，
    # 这条断言就是用来拦住「加了模块忘了同步」的漏改（带消息，否则 AssertionError 打印出来是空的）。
    assert len(MODULES) == 9 and len(set(MODULES)) == 9, \
        f'模块数量应为 9，实际 {len(MODULES)}（去重后 {len(set(MODULES))}）；加模块请同步启动顺序与端口'
    assert set(CORE) <= set(MODULES), 'CORE 必须是 MODULES 的子集'
    env = load_env()
    assert len(env['JWT_SECRET'].encode()) >= 32, 'JWT_SECRET 至少 32 字节'
    ports = [int(env[k]) for k in ['MYSQL_PORT', 'REDIS_PORT', 'NACOS_PORT'] + [f'{m.upper()}_PORT' for m in MODULES]]
    assert all(1024 < p < 65535 for p in ports) and len(set(ports)) == len(ports), '端口越界或重复'
    assert all('DROP TABLE' not in f.read_text().upper() for f in (ROOT / 'music-file/sql').glob('*.sql')), 'SQL 脚本不允许出现 DROP TABLE'
    assert len(SOCKET.encode()) < 100, 'socket 路径过长'
    print('本机配置自检通过：端口、JWT、模块、SQL安全和路径。')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['init', 'start', 'status', 'stop', 'check'])
    parser.add_argument('--lite', action='store_true', default=None, help='本机轻量演示：保留微服务，以静态本机路由替代Nacos')
    parser.add_argument('--nacos', action='store_true', help='强制使用 Nacos 注册中心模式（首次会自动下载运行包）')
    parser.add_argument('--all', action='store_true', help='兼容参数：默认已启动全部八个应用服务')
    args = parser.parse_args()
    try:
        if args.command == 'init':
            init(args.lite)
        elif args.command == 'start':
            start(args.all, args.lite, args.nacos)
        elif args.command == 'status':
            status()
        elif args.command == 'stop':
            stop()
        else:
            self_check()
    except (RuntimeError, subprocess.CalledProcessError, AssertionError) as error:
        print('失败：' + str(error), file=sys.stderr)
        sys.exit(1)
