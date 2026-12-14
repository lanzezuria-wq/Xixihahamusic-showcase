# 开放授权完整音源

这4首作品来自 Scott Buckley 官方 Creative Commons 音乐库，为完整纯音乐，不是方大同作品，也不是本项目原创。逐曲授权页均明确标注 CC BY 4.0；核查日期为2026-10-27。

在网站详情页保留作品名、Scott Buckley 署名、原始来源及 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) 许可证链接。音频原样保存，未剪辑或重新编码；封面由项目根据音频生成波形图，并非官方专辑封面。不得以作者本人账号或作者背书的方式宣传。

|作品|完整时长|官方来源|
|---|---|---|
|Moonlight|4:14|[作品与下载页面](https://www.scottbuckley.com.au/library/moonlight/)|
|Hiraeth|5:46|[作品与下载页面](https://www.scottbuckley.com.au/library/hiraeth/)|
|Resolutions|5:28|[作品与下载页面](https://www.scottbuckley.com.au/library/resolutions/)|
|A Kind Of Hope|5:43|[作品与下载页面](https://www.scottbuckley.com.au/library/a-kind-of-hope/)|

## 本地导入

已审核的下载地址、文件长度、SHA-256、时长和逐曲署名保存在 `frontend/src/catalog/open-music.json`。MP3 和波形 PNG 位于被 Git 忽略的 `.local/open-music/`；运行时由文件服务保存到本项目媒体目录。原用户、歌曲、收藏及账号密码不覆盖。

重新导入时先按目录中的作者官方下载地址准备 `<slug>.mp3` 和 `<slug>.png`，再执行：

```sh
python3 scripts/seed_open_music.py --confirm-local-import
```

脚本先校验全部音源，再通过真实接口完成专用导入账号、入驻审核、文件上传、歌曲审核与公开 Range 播放验证。凭证只保存在 `.local/open-music-importer.json`，权限600，不输出密码。重复执行保留已有歌曲，不清库。此脚本使用本地演示管理员，仅适合当前课程环境。

方大同卡片仍只提供 Apple Music 官方试听及外部链接，不以这些纯音乐替换其音频。
