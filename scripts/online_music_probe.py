#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""在线音乐接口探针（flac.music.hi.cn）。

用途：在接入前/上线前确认对方的搜索、取地址、音频直链是否还能用，
不依赖第三方库，服务器上 python3 直接跑。

    python3 online_music_probe.py search 方大同
    python3 online_music_probe.py search 方大同 --platform wyy --page 2
    python3 online_music_probe.py url 4100778 --quality flac
    python3 online_music_probe.py check 方大同          # 搜索→取地址→Range 试听校验

注意：该站点是第三方聚合站，音频来自酷我 CDN，仅供课程演示与接口联调，
不要把音频下载转存或再分发。
"""
import argparse
import json
import sys
import urllib.error
import urllib.parse
import urllib.request

BASE = "https://flac.music.hi.cn/ajax.php?act="
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/147.0.0.0 Safari/537.36")
QUALITY = {"128": ("mp3", 128), "320": ("mp3", 320), "flac": ("flac", 2000)}


def post(act, form, timeout=20):
    data = urllib.parse.urlencode(form).encode()
    req = urllib.request.Request(BASE + act, data=data, headers={
        "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
        "User-Agent": UA,
        "Accept": "*/*",
    })
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def search(keyword, platform="kuwo", page=1, size=20):
    res = post("search", {"platform": platform, "keyword": keyword, "page": page, "size": size})
    if res.get("code") != 0:
        raise SystemExit("搜索失败：%s" % res.get("msg"))
    data = res.get("data") or {}
    return data.get("list") or [], data.get("total")


def detail(song_id, platform="kuwo"):
    res = post("song", {"platform": platform, "id": song_id})
    if res.get("code") != 0:
        raise SystemExit("取详情失败：%s" % res.get("msg"))
    rows = (res.get("data") or {}).get("list") or []
    if not rows:
        raise SystemExit("该 songid 没有返回数据")
    return rows[0]


def play_url(item, quality="320", platform="kuwo"):
    fmt, bitrate = QUALITY[quality]
    res = post("getUrl", {
        "platform": platform, "songid": item["id"], "format": fmt, "bitrate": bitrate,
        "time": item["time"], "sign": item["sign"],
    })
    if res.get("code") != 0:
        raise SystemExit("取播放地址失败：%s" % res.get("msg"))
    return res["data"]


def range_check(url, nbytes=65536):
    """拉一小段，确认直链可播且支持 Range。"""
    req = urllib.request.Request(url, headers={"Range": "bytes=0-%d" % (nbytes - 1), "User-Agent": UA})
    with urllib.request.urlopen(req, timeout=20) as resp:
        head = resp.read(16)
        return resp.status, resp.headers.get("Content-Type"), resp.headers.get("Content-Range"), len(head), head


def fmt_duration(sec):
    try:
        sec = int(sec)
    except (TypeError, ValueError):
        return "?"
    return "%d:%02d" % (sec // 60, sec % 60)


def cmd_search(args):
    rows, total = search(args.keyword, args.platform, args.page)
    print("platform=%s keyword=%s page=%d 命中 %s 条，本页 %d 条"
          % (args.platform, args.keyword, args.page, total, len(rows)))
    for i, r in enumerate(rows, 1):
        quality = "/".join(m.get("format", "") for m in (r.get("minfo") or []))
        print("%2d. [%s] %s - %s  (%s)  id=%s  可用音质=%s"
              % (i, r.get("artist"), r.get("name"), r.get("album_name"),
                 fmt_duration(r.get("duration")), r.get("id"), quality))


def cmd_url(args):
    item = detail(args.songid, args.platform)
    data = play_url(item, args.quality, args.platform)
    print("song   :", item.get("name"), "-", item.get("artist"))
    print("quality:", args.quality, "-> 实际返回", data.get("format"), data.get("bitrate"))
    print("url    :", data.get("url"))
    if args.check:
        status, ctype, crange, n, head = range_check(data["url"])
        print("range  :", status, ctype, crange, "读到", n, "字节", head[:4])


def cmd_check(args):
    rows, total = search(args.keyword, args.platform, args.page)
    print("搜索：命中 %s 条，取第 1 首验证播放链路" % total)
    if not rows:
        print("本页没有结果（该关键词可能被上游过滤），换个关键词再试")
        return 1
    item = rows[0]
    print("曲目：%s - %s  id=%s" % (item.get("name"), item.get("artist"), item.get("id")))
    data = play_url(item, args.quality, args.platform)
    print("地址：%s…" % data["url"][:80])
    status, ctype, crange, n, head = range_check(data["url"])
    ok = status in (200, 206) and n > 0
    print("校验：HTTP %s  %s  %s  首字节=%r  =>  %s"
          % (status, ctype, crange, head[:4], "可播放" if ok else "异常"))
    return 0 if ok else 1


def main():
    parser = argparse.ArgumentParser(description="在线音乐接口探针")
    parser.add_argument("action", choices=["search", "url", "check"])
    parser.add_argument("keyword_or_id", nargs="?", help="search/check 用关键词；url 用 songid")
    parser.add_argument("--platform", default="kuwo", choices=["kuwo", "wyy"])
    parser.add_argument("--page", type=int, default=1)
    parser.add_argument("--quality", default="320", choices=list(QUALITY))
    parser.add_argument("--check", action="store_true", help="url 模式下顺带做 Range 校验")
    args = parser.parse_args()
    if not args.keyword_or_id:
        parser.error("缺少关键词或 songid")
    if args.action == "search":
        args.keyword = args.keyword_or_id
        cmd_search(args)
    elif args.action == "url":
        args.songid = args.keyword_or_id
        cmd_url(args)
    else:
        args.keyword = args.keyword_or_id
        return cmd_check(args)
    return 0


if __name__ == "__main__":
    sys.exit(main())
