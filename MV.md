# 本地 MV

展示版采用空的本地 MV 清单。页面会按未导入本地视频的状态展示，桌面端构建无需准备视频。

如有权使用本地素材，先运行 `python3 scripts/prepare_mv.py --help` 查看导入参数。脚本需要 ffmpeg 和 ffprobe，会为导入的视频生成封面并写入校验值。生成的媒体位于 Git 忽略的 `frontend/public/media/mv/`。
