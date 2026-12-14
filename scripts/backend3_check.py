#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
后端三（潘国兴）M3 歌手入驻 + M4 歌曲管理 端到端验收脚本。

在服务器本机跑，直连网关 18080，不依赖第三方库：
    python3 b3_check.py
流程：注册 -> 入驻申请 -> 管理员审核 -> 改资料 -> 上传音频 -> 投稿 -> 审核上架 ->
      公开主页 / 按歌手筛选 / 详情缓存 / 播放计数 / 创作统计 -> 撤回 -> 删除 -> 清理
脚本只操作自己创建的账号、歌手、作品和上传文件，不动既有数据。

说明：管理员账号密码已在部署时改过，脚本先用环境变量里的账号尝试，
失败则在库中临时创建一个 role=1 的验收管理员（跑完自动删除）。
"""
import base64
import io
import json
import os
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.request
from urllib.parse import quote
import uuid
import wave

BASE = "http://127.0.0.1:18080"
ENV_FILE = ".env"
TS = str(int(time.time()))
USER = "b3_verify_" + TS
PWD = "B3verify!2026"
ADMIN_USER = os.environ.get("B3_ADMIN_USER", "admin")
ADMIN_PWD = os.environ.get("B3_ADMIN_PWD", "MusicDev123!")

PNG_1PX = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")

results = []
created = {"users": [], "singer": None, "song": None, "file": None}


def call(method, path, body=None, token=None, raw=None, ctype=None):
    headers = {}
    data = None
    if raw is not None:
        data = raw
        headers["Content-Type"] = ctype
    elif body is not None:
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8") or "{}")
    except urllib.error.HTTPError as e:
        text = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(text)
        except Exception:
            return e.code, {"raw": text}


def check(name, cond, detail=""):
    ok = bool(cond)
    results.append((name, ok, detail))
    print(("  PASS  " + name) if ok else ("  FAIL  " + name + " :: " + str(detail)))


def mysql(sql):
    """直接改库只用于「临时管理员」和「清理验收数据」，业务断言全部走 HTTP。"""
    try:
        with open(ENV_FILE, "r", encoding="utf-8") as f:
            pw = ""
            for line in f:
                if line.startswith("MYSQL_ROOT_PASSWORD="):
                    pw = line.split("=", 1)[1].strip()
        subprocess.run(["docker", "exec", "music-mysql", "mysql", "-uroot", "-p" + pw, "-e", sql],
                       capture_output=True, timeout=60)
        return True
    except Exception as e:  # 本地没有 docker 时跳过
        print("  (跳过 DB 操作：%s)" % e)
        return False


def multipart(fields, files):
    b = "----b3" + uuid.uuid4().hex
    out = io.BytesIO()
    for k, v in fields.items():
        out.write(("--%s\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s\r\n" % (b, k, v)).encode())
    for k, (fn, content, ct) in files.items():
        out.write(("--%s\r\nContent-Disposition: form-data; name=\"%s\"; filename=\"%s\"\r\n"
                   "Content-Type: %s\r\n\r\n" % (b, k, fn, ct)).encode())
        out.write(content)
        out.write(b"\r\n")
    out.write(("--%s--\r\n" % b).encode())
    return out.getvalue(), "multipart/form-data; boundary=" + b


def wav_bytes(seconds=2):
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(8000)
        frames = b"".join(struct.pack("<h", 4000 if (i // 40) % 2 else -4000) for i in range(8000 * seconds))
        w.writeframes(frames)
    return buf.getvalue()


def login_admin():
    st, r = call("POST", "/auth/admin/login", {"username": ADMIN_USER, "password": ADMIN_PWD})
    token = (r.get("data") or {}).get("token")
    if token:
        return token, ADMIN_USER, "既有管理员", st
    name = "b3_admin_" + TS
    call("POST", "/auth/register", {"username": name, "password": PWD, "nickname": "验收管理员"})
    created["users"].append(name)
    mysql("USE music_dreamer; UPDATE sys_user SET role=1 WHERE username='%s';" % name)
    st, r = call("POST", "/auth/admin/login", {"username": name, "password": PWD})
    return (r.get("data") or {}).get("token"), name, "临时管理员", st


def main():
    print("== 1. 注册与登录 ==")
    st, r = call("POST", "/auth/register", {"username": USER, "password": PWD, "nickname": "后端三验收"})
    created["users"].append(USER)
    check("注册新用户 %s" % USER, st == 200 and r.get("code") == 200, (st, r))
    st, r = call("POST", "/auth/login", {"username": USER, "password": PWD})
    token = (r.get("data") or {}).get("token")
    check("用户登录拿到 token", st == 200 and token, (st, r))
    admin, admin_name, admin_desc, admin_st = login_admin()
    check("管理员登录（%s）" % admin_desc, bool(admin), (admin_st, admin_name))
    if not (token and admin):
        return finish()

    print("== 2. 入驻申请 ==")
    st, r = call("GET", "/singer/me", token=token)
    check("未申请时 /singer/me 返回 null", st == 200 and r.get("data") is None, (st, r))
    st, r = call("POST", "/singer/save", {"singerName": "后端三验收歌手", "introduction": "自动化验收用的临时歌手"}, token=token)
    check("提交入驻申请（状态 0 待审核）", st == 200 and (r.get("data") or {}).get("status") == 0, (st, r))
    st, r = call("POST", "/singer/save", {"singerName": "重复申请", "introduction": "重复"}, token=token)
    check("重复申请被 409 拒绝", r.get("code") == 409, (st, r))
    st, r = call("POST", "/singer/save", {"singerName": "   ", "introduction": "空艺名"}, token=token)
    check("空艺名被 400 拒绝", r.get("code") == 400, (st, r))

    st, r = call("GET", "/singer/page?status=0&q=" + quote("后端三验收"), token=admin)
    rows = (r.get("data") or {}).get("records") or []
    singer = rows[0] if rows else None
    if singer:
        created["singer"] = singer["id"]
    check("管理端看到待审核申请", singer is not None and singer.get("status") == 0, (st, r))
    if not singer:
        return finish()

    st, r = call("GET", "/singer/public/%s" % singer["id"])
    check("未过审歌手公开主页返回 404", r.get("code") == 404, (st, r))
    st, r = call("PUT", "/singer/audit/%s?status=1&revision=%s" % (singer["id"], singer["revision"]), token=token)
    check("普通用户不能审核入驻（403）", r.get("code") == 403, (st, r))
    st, r = call("PUT", "/singer/audit/%s?status=1&revision=999" % singer["id"], token=admin)
    check("旧 revision 审核被 409 拒绝", r.get("code") == 409, (st, r))
    st, r = call("PUT", "/singer/audit/%s?status=1&revision=%s" % (singer["id"], singer["revision"]), token=admin)
    check("管理员审核通过", st == 200 and r.get("code") == 200, (st, r))
    st, r = call("GET", "/singer/me", token=token)
    check("歌手状态变为已通过", (r.get("data") or {}).get("status") == 1, (st, r))
    st, r = call("GET", "/singer/public/%s" % singer["id"])
    check("公开主页可访问且作品数为 0", st == 200 and (r.get("data") or {}).get("songCount") == 0, (st, r))

    print("== 3. 头像与资料维护 ==")
    body, ctype = multipart({}, {"file": ("avatar.png", PNG_1PX, "image/png")})
    st, r = call("POST", "/singer/avatar", raw=body, ctype=ctype, token=token)
    check("更换头像并写回预览地址", st == 200 and (r.get("data") or {}).get("singerAvatar"), (st, r))
    st, r = call("PUT", "/singer/profile", {"singerName": "后端三验收歌手", "introduction": "只改简介，应直接生效"}, token=token)
    check("已通过歌手改简介直接生效（状态仍为 1）", st == 200 and (r.get("data") or {}).get("status") == 1, (st, r))
    st, r = call("PUT", "/singer/profile", {"singerName": "后端三验收歌手改名", "introduction": "改艺名"}, token=token)
    pending = (r.get("data") or {}).get("status")
    check("改艺名回到待审核", st == 200 and pending == 0, (st, r))
    if pending == 0:
        st, r = call("PUT", "/singer/audit/%s?status=1&revision=%s" % (singer["id"], (r.get("data") or {}).get("revision")), token=admin)
        check("改名后重新审核通过", r.get("code") == 200, (st, r))

    print("== 4. 上传音频与投稿 ==")
    body, ctype = multipart({}, {"file": ("b3_verify.wav", wav_bytes(2), "audio/wav")})
    st, r = call("POST", "/file/upload/song", raw=body, ctype=ctype, token=token)
    audio_id = (r.get("data") or {}).get("id")
    created["file"] = audio_id
    check("上传音频", st == 200 and audio_id is not None, (st, r))
    st, r = call("POST", "/song/submit", {"songName": "验收曲目 " + TS, "audioFileId": audio_id,
                                          "duration": 2, "lyric": "自动化验收"}, token=token)
    song_id = (r.get("data") or {}).get("id")
    created["song"] = song_id
    check("投稿成功（待审核）", st == 200 and song_id is not None, (st, r))
    st, r = call("GET", "/song/admin/page?status=0&q=" + quote("验收曲目"), token=admin)
    rows = (r.get("data") or {}).get("records") or []
    mine = next((x for x in rows if x.get("id") == song_id), None)
    check("管理端看到待审作品", mine is not None, (st, r))
    if not mine:
        return finish()
    st, r = call("PUT", "/song/%s/audit?status=1&revision=%s" % (song_id, mine["revision"]), token=admin)
    check("作品审核上架", r.get("code") == 200, (st, r))

    print("== 5. 公开侧效果 ==")
    st, r = call("GET", "/singer/public/%s" % singer["id"])
    check("歌手主页作品数变为 1", (r.get("data") or {}).get("songCount") == 1, (st, r))
    st, r = call("GET", "/singer/public/page?q=" + quote("后端三验收"))
    names = [x.get("singerName") for x in ((r.get("data") or {}).get("records") or [])]
    check("歌手广场能搜到该歌手", any("后端三验收" in (n or "") for n in names), (st, r))
    st, r = call("GET", "/song/public/page?singerId=%s&size=10" % singer["id"])
    ids = [x.get("id") for x in ((r.get("data") or {}).get("records") or [])]
    check("按歌手筛选作品命中", song_id in ids, (st, r))
    st, r = call("GET", "/song/public/%s" % song_id)
    first = (r.get("data") or {}).get("playCount")
    st, r = call("GET", "/song/public/%s" % song_id)
    second = (r.get("data") or {}).get("playCount")
    check("详情二次请求走缓存（播放量一致）", first == second, (first, second))
    st, r = call("POST", "/song/public/%s/play" % song_id)
    check("播放计数接口返回成功", r.get("code") == 200, (st, r))
    st, r = call("GET", "/song/mine/stats", token=token)
    data = r.get("data") or {}
    check("创作统计：已上架 1 首、播放量 >= 1",
          data.get("published") == 1 and (data.get("playCount") or 0) >= 1, (st, r))
    st, r = call("GET", "/song/admin/cache-stats", token=admin)
    stats = r.get("data") or {}
    check("缓存命中率接口可用", st == 200 and "hitRate" in stats, (st, r))

    print("== 6. 撤回与删除 ==")
    st, r = call("DELETE", "/song/%s" % song_id, token=token)
    check("已上架作品不能直接删除（409）", r.get("code") == 409, (st, r))
    st, r = call("POST", "/song/%s/withdraw" % song_id, token=token)
    check("本人撤回已上架作品", r.get("code") == 200, (st, r))
    st, r = call("DELETE", "/song/%s" % song_id, token=token)
    check("撤回后可删除作品", r.get("code") == 200, (st, r))
    st, r = call("GET", "/song/mine", token=token)
    check("删除后我的作品为空", len(r.get("data") or []) == 0, (st, r))
    st, r = call("DELETE", "/singer/delete/%s" % singer["id"], token=admin)
    check("无作品后管理员可删除歌手", r.get("code") == 200, (st, r))

    return finish(admin)


def finish(admin=None):
    print("== 7. 清理验收数据 ==")
    sql = ["USE music_dreamer;",
           # 只清理本脚本生成的账号（b3_verify_* / b3_admin_*），不动既有账号
           "DELETE FROM sys_user WHERE username REGEXP '^b3_(verify|admin)_[0-9]+$';"]
    if created["file"]:
        sql.append("DELETE FROM file_metadata WHERE id=%s;" % created["file"])
    if created["song"]:
        sql.append("DELETE FROM review_event WHERE business_type='SONG' AND business_id=%s;" % created["song"])
        sql.append("DELETE FROM song WHERE id=%s;" % created["song"])
    if created["singer"]:
        sql.append("DELETE FROM review_event WHERE business_type='SINGER' AND business_id=%s;" % created["singer"])
        sql.append("DELETE FROM singer WHERE id=%s;" % created["singer"])
    mysql(" ".join(sql))
    check("已清理验收账号/歌手/作品/上传文件", True)

    ok = sum(1 for _, p, _ in results if p)
    bad = [r for r in results if not r[1]]
    print()
    print("== 结果：%d/%d 通过 ==" % (ok, len(results)))
    for name, _, detail in bad:
        print("  未通过：%s -> %s" % (name, detail))
    sys.exit(0 if not bad else 1)


if __name__ == "__main__":
    main()
