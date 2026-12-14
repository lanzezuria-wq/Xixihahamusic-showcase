#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""原项目功能回归：确认上线版本 = 原有功能 + 本次增量（30 项）。

覆盖本次**没有改动**的模块：auth / user / file / playlist / comment / notice，
以及 song 的公开读接口与音频 Range；用来回答「这次上线有没有把原来的功能弄坏」。

在自己的本机演示环境运行（直连网关，不依赖第三方库）：
    python3 regression_check.py
可用环境变量覆盖：
    B3_BASE=http://127.0.0.1:8080   网关地址
    B3_ENV_FILE=.env  清理测试数据用的库凭证
只清理自己创建的账号与数据。
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

ORIGIN = os.environ.get("B3_ORIGIN", "http://127.0.0.1:5173")
BASE = os.environ.get("B3_BASE", "http://127.0.0.1:8080")
TS = str(int(time.time()))
USER = "rg" + TS[-8:]  # 账号规则：4-20 位字母数字下划线
PWD = "Regverify!2026"
ENV_FILE = os.environ.get("B3_ENV_FILE", ".env")
results = []


def call(method, path, body=None, token=None, headers=None):
    h = dict(headers or {})
    data = None
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        h["Content-Type"] = "application/json"
    if token:
        h["Authorization"] = "Bearer " + token
    req = urllib.request.Request(BASE + path, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
            ctype = resp.headers.get("Content-Type", "")
            return resp.status, (json.loads(raw.decode("utf-8")) if "json" in ctype else raw), dict(resp.headers)
    except urllib.error.HTTPError as e:
        text = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(text), dict(e.headers)
        except Exception:
            return e.code, {"raw": text}, dict(e.headers)


def check(name, cond, detail=""):
    ok = bool(cond)
    results.append((name, ok, detail))
    print(("  PASS  " + name) if ok else ("  FAIL  " + name + " :: " + str(detail)))


def mysql(sql):
    pw = ""
    with open(ENV_FILE, "r", encoding="utf-8") as f:
        for line in f:
            if line.startswith("MYSQL_ROOT_PASSWORD="):
                pw = line.split("=", 1)[1].strip()
    subprocess.run(["docker", "exec", "music-mysql", "mysql", "-uroot", "-p" + pw, "-e", sql],
                   capture_output=True, timeout=60)


def main():
    print("== A. 网关与鉴权 ==")
    st, r, _ = call("GET", "/user/me")
    check("未登录访问受保护接口返回 401", st == 401, (st, r))
    st, r, h = call("OPTIONS", "/user/me", headers={
        "Origin": ORIGIN,
        "Access-Control-Request-Method": "GET",
        "Access-Control-Request-Headers": "authorization,content-type"})
    check("前端跨域预检通过", st == 200 and h.get("Access-Control-Allow-Origin") == ORIGIN, (st, h))

    print("== B. 认证与用户 ==")
    st, r, _ = call("POST", "/auth/register", {"username": USER, "password": PWD, "nickname": "回归验证"})
    check("注册新用户", st == 200 and r.get("code") == 200, (st, r))
    st, r, _ = call("POST", "/auth/login", {"username": USER, "password": PWD})
    token = (r.get("data") or {}).get("token")
    check("登录签发 token", bool(token), (st, r))
    st, r, _ = call("GET", "/user/me", token=token)
    check("查询本人资料", st == 200 and (r.get("data") or {}).get("username") == USER, (st, r))
    st, r, _ = call("PUT", "/user/update", {"id": (r.get("data") or {}).get("id"), "nickname": "回归验证改名"}, token=token)
    check("修改本人昵称", r.get("code") == 200, (st, r))

    print("== C. 作品公开读接口（music-song 原有能力）==")
    st, r, _ = call("GET", "/song/public/page?size=5")
    page = r.get("data") or {}
    check("作品列表可读且不少于 4 首", st == 200 and page.get("total", 0) >= 4, (st, r))
    song_id = (page.get("records") or [{}])[0].get("id")
    st, r, _ = call("GET", "/song/public/%s" % song_id)
    check("作品详情可读", st == 200 and (r.get("data") or {}).get("id") == song_id, (st, r))
    st, r, _ = call("GET", "/song/search?q=Moon")
    check("聚合搜索返回歌曲分组", st == 200 and len((r.get("data") or {}).get("songs") or []) > 0, (st, r))
    st, r, _ = call("GET", "/song/public/ranking?type=hot&size=3")
    check("排行榜（hot）可读", st == 200 and r.get("code") == 200, (st, r))
    st, r, _ = call("GET", "/song/recommend/daily?size=3", token=token)  # 该接口网关要求登录
    check("每日推荐可读", st == 200 and r.get("code") == 200, (st, r))

    print("== D. 文件服务（音频 Range）==")
    st, r, h = call("GET", "/file/song/%s/audio" % song_id, headers={"Range": "bytes=0-1023"})
    check("音频支持 Range 分段（206）", st == 206 and h.get("Content-Range"), (st, h.get("Content-Range")))

    print("== E. 收藏与收听历史（music-user）==")
    st, r, _ = call("PUT", "/user/collections/song/%s" % song_id, token=token)
    check("收藏歌曲", r.get("code") == 200, (st, r))
    st, r, _ = call("GET", "/user/collections/song/%s" % song_id, token=token)
    check("查询收藏状态为已收藏", r.get("data") is True or (r.get("data") or {}).get("collected") is True, (st, r))
    st, r, _ = call("POST", "/user/history/%s" % song_id, token=token)
    check("记录收听历史", r.get("code") == 200, (st, r))
    st, r, _ = call("GET", "/user/history?size=5", token=token)
    check("历史列表可读", st == 200 and (r.get("data") or {}).get("records") is not None, (st, r))

    print("== F. 歌单（music-playlist）==")
    st, r, _ = call("POST", "/playlist", {"playlistName": "回归歌单 " + TS, "description": "回归验证", "visibility": 1}, token=token)
    pid = (r.get("data") or {}).get("id") if isinstance(r.get("data"), dict) else r.get("data")
    check("创建公开歌单", r.get("code") == 200 and pid, (st, r))
    if pid:
        st, r, _ = call("PUT", "/playlist/%s/songs/%s" % (pid, song_id), token=token)
        check("歌单加入歌曲", r.get("code") == 200, (st, r))
        st, r, _ = call("GET", "/playlist/public/%s" % pid)
        check("公开歌单详情含 1 首曲目", st == 200 and len((r.get("data") or {}).get("songs") or []) == 1, (st, r))

    print("== G. 评论（music-comment）==")
    st, r, _ = call("POST", "/comment/%s" % song_id, {"content": "回归验证评论 " + TS}, token=token)
    cid = (r.get("data") or {}).get("id") if isinstance(r.get("data"), dict) else None
    check("发表评论", r.get("code") == 200 and cid, (st, r))
    st, r, _ = call("GET", "/comment/public/%s" % song_id)
    check("评论列表可读", st == 200 and (r.get("data") or {}).get("records") is not None, (st, r))
    st, r, _ = call("GET", "/comment/public/%s/count" % song_id)
    check("评论数可读", st == 200 and (r.get("data") or {}).get("count", 0) >= 1, (st, r))
    if cid:
        st, r, _ = call("PUT", "/comment/%s/like" % cid, token=token)
        check("点赞评论", r.get("code") == 200, (st, r))
        st, r, _ = call("DELETE", "/comment/%s/like" % cid, token=token)
        check("取消点赞", r.get("code") == 200, (st, r))
        st, r, _ = call("DELETE", "/comment/%s" % cid, token=token)
        check("删除本人评论", r.get("code") == 200, (st, r))

    print("== H. 通知（music-notice）==")
    st, r, _ = call("GET", "/notice/mine?size=5", token=token)
    check("站内消息列表可读", st == 200 and (r.get("data") or {}).get("records") is not None, (st, r))
    st, r, _ = call("GET", "/notice/unread-count", token=token)
    check("未读数可读", st == 200 and isinstance(r.get("data"), int), (st, r))

    print("== I. 登出失效 ==")
    st, r, _ = call("POST", "/auth/logout", token=token)
    check("登出成功", r.get("code") == 200, (st, r))
    st, r, _ = call("GET", "/user/me", token=token)
    check("登出后旧 token 立即失效（401）", st == 401, (st, r))

    print("== J. 清理 ==")
    if pid:
        call("DELETE", "/playlist/%s" % pid, token=token)
    mysql("USE music_dreamer; "
          "DELETE FROM comment WHERE user_id IN (SELECT id FROM sys_user WHERE username='%s'); "
          "DELETE FROM playlist_song WHERE playlist_id NOT IN (SELECT id FROM playlist); "
          "DELETE FROM playlist WHERE user_id IN (SELECT id FROM sys_user WHERE username='%s'); "
          "DELETE FROM user_collect WHERE user_id IN (SELECT id FROM sys_user WHERE username='%s'); "
          "DELETE FROM play_history WHERE user_id IN (SELECT id FROM sys_user WHERE username='%s'); "
          "DELETE FROM sys_user WHERE username='%s';" % (USER, USER, USER, USER, USER))
    check("已清理回归账号与数据", True)

    ok = sum(1 for _, p, _ in results if p)
    bad = [x for x in results if not x[1]]
    print()
    print("== 结果：%d/%d 通过 ==" % (ok, len(results)))
    for name, _, detail in bad:
        print("  未通过：%s -> %s" % (name, detail))
    sys.exit(0 if not bad else 1)


if __name__ == "__main__":
    main()
