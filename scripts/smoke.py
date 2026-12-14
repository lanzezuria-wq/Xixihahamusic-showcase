#!/usr/bin/env python3
"""只验证环境和已有接口；仅清理本次测试创建的数据。"""
import argparse
import json
import secrets
import urllib.error
import urllib.parse
import urllib.request

import dev


def request(base, path, method='GET', data=None, token=None, headers=None):
    h = dict(headers or {})
    if isinstance(data, dict):
        data = json.dumps(data).encode()
        h['Content-Type'] = 'application/json'
    if token:
        h['Authorization'] = 'Bearer ' + token
    req = urllib.request.Request(base + path, data=data, method=method, headers=h)
    try:
        response = urllib.request.urlopen(req, timeout=20)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        return response.status, response.headers, response.read()


def ok_json(response):
    status, _, body = response
    value = json.loads(body)
    assert status == 200 and value.get('code') == 200, f'接口未成功：HTTP {status}，业务码 {value.get("code")}'
    return value.get('data')


def main(all_services=False):
    env = dev.load_env()
    base = 'http://127.0.0.1:' + env['GATEWAY_PORT']
    modules = dev.MODULES if all_services else dev.CORE
    for module in modules:
        assert dev.health(env[module.upper() + '_PORT']), module + '健康检查失败'
        if (dev.LOCAL / 'mode').exists() and (dev.LOCAL / 'mode').read_text()=='lite': continue
        query = urllib.parse.urlencode({'serviceName': 'music-' + module, 'groupName': env['NACOS_GROUP']})
        with urllib.request.urlopen('http://' + env['NACOS_SERVER_ADDR'] + '/nacos/v1/ns/instance/list?' + query, timeout=10) as response:
            hosts = json.load(response)['hosts']
        assert any(h.get('healthy') and h['port'] == int(env[module.upper() + '_PORT']) for h in hosts), module + '未正确注册'
    print(f'PASS {len(modules)}个服务健康检查；Nacos模式时检查服务注册')
    assert request(base, '/user/me')[0] == 401
    print('PASS 未登录访问受保护接口返回401')
    code, headers, _ = request(base, '/user/me', 'OPTIONS', headers={
        'Origin': 'http://localhost:5173', 'Access-Control-Request-Method': 'GET',
        'Access-Control-Request-Headers': 'authorization,content-type'})
    assert code == 200 and headers.get('Access-Control-Allow-Origin') == 'http://localhost:5173'
    print('PASS 前端跨域预检')
    admin = ok_json(request(base, '/auth/login', 'POST', {'username': 'admin', 'password': 'MusicDev123!'}))
    assert admin['role'] == 1
    ok_json(request(base, '/auth/logout', 'POST', token=admin['token']))
    print('PASS 初始管理员可登录及退出')
    username = 'config_smoke_' + secrets.token_hex(3)
    password = secrets.token_urlsafe(12)
    uid = fid = None
    token = None
    payload = b'Music Dreamer configuration smoke test\n'
    filename = username + '.txt'
    try:
        ok_json(request(base, '/auth/register', 'POST', {'username': username, 'password': password, 'nickname': '环境验证账号'}))
        user = ok_json(request(base, '/auth/login', 'POST', {'username': username, 'password': password}))
        uid, token = int(user['userId']), user['token']
        me = ok_json(request(base, '/user/me', token=token))
        assert int(me['id']) == uid and me['username'] == username
        print('PASS 注册、登录、JWT一致性及网关转发到用户服务')
        boundary = '----musicconfig' + secrets.token_hex(8)
        data = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\n'
                'Content-Type: text/plain\r\n\r\n').encode() + payload + f'\r\n--{boundary}--\r\n'.encode()
        uploaded = ok_json(request(base, '/file/upload?bizType=file', 'POST', data, token,
                                  {'Content-Type': 'multipart/form-data; boundary=' + boundary}))
        fid = int(uploaded['id'])
        code, headers, downloaded = request(base, f'/file/download/{fid}', token=token)
        assert code == 200 and downloaded == payload
        assert 'attachment' in headers.get('Content-Disposition', '')
        ok_json(request(base, f'/file/delete/{fid}', 'DELETE', token=token))
        print('PASS 文件真实上传、下载内容比对及删除')
        # 评论：取一首已上架作品，发表 -> 列表可见 -> 点赞幂等 -> 取消 -> 删除
        live = ok_json(request(base, '/song/public/page?size=1'))
        if live['records']:
            song_id = int(live['records'][0]['id'])
            cid = int(ok_json(request(base, f'/comment/{song_id}', 'POST',
                                      {'content': '冒烟测试评论，随后删除'}, token))['id'])
            listed = ok_json(request(base, f'/comment/public/{song_id}?current=1&size=50'))
            assert any(int(c['id']) == cid for c in listed['records']), '刚发表的评论未出现在列表'
            first = ok_json(request(base, f'/comment/{cid}/like', 'PUT', token=token))
            assert first['liked'] is True and int(first['likeCount']) >= 1
            again = ok_json(request(base, f'/comment/{cid}/like', 'PUT', token=token))
            assert int(again['likeCount']) == int(first['likeCount']), '重复点赞不应重复计数'
            off = ok_json(request(base, f'/comment/{cid}/like', 'DELETE', token=token))
            assert off['liked'] is False, '取消点赞后状态未更新'
            ok_json(request(base, f'/comment/{cid}', 'DELETE', token=token))
            print('PASS 评论发表、列表可见、点赞幂等、取消与删除')
        else:
            print('SKIP 曲库暂无已上架作品，跳过评论用例')
        # 搜索与推荐
        search = ok_json(request(base, '/song/search?q=a&limit=3'))
        assert all(k in search for k in ('songs', 'singers', 'playlists')), '聚合搜索缺少分组字段'
        daily = ok_json(request(base, '/song/recommend/daily?size=5', token=token))
        assert len(daily['records']) <= 5 and daily['strategy'] in ('hot', 'personalized')
        print('PASS 聚合搜索三组返回、每日推荐带策略字段')
        ok_json(request(base, '/auth/logout', 'POST', token=token))
        assert request(base, '/user/me', token=token)[0] == 401
        print('PASS 退出后旧Token失效（Redis黑名单）')
    finally:
        if fid and token:
            # 正常路径已删除文件；异常时尝试通过本次测试令牌清理自己的文件。
            try:
                request(base, f'/file/delete/{fid}', 'DELETE', token=token)
            except OSError:
                pass
        if uid:
            db = env['MYSQL_DATABASE']
            if fid:
                dev.sql(f"DELETE FROM `{db}`.file_metadata WHERE id={fid} AND uploader_id={uid} AND original_name='{filename}';", env)
            try:
                dev.sql(f"DELETE FROM `{db}`.comment_like WHERE user_id={uid};", env)
                dev.sql(f"DELETE FROM `{db}`.comment WHERE user_id={uid};", env)
            except RuntimeError:
                pass
            dev.sql(f"DELETE FROM `{db}`.sys_user WHERE id={uid} AND username='{username}';", env)
    print('PASS 冒烟测试完成，仅清理本次测试数据')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--all', action='store_true')
    main(parser.parse_args().all)
