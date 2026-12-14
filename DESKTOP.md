# 悦享音乐 macOS 客户端

Electron 客户端复用 Vue 页面。开始前，按[本地演示指南](DEMO.md)启动后端并安装前端依赖。桌面端的 Node.js 需为 22.13 或更高版本。

```bash
python3 scripts/desktop.py install
python3 scripts/desktop.py test
DESKTOP_API_TARGET=http://127.0.0.1:38080 python3 scripts/desktop.py start
python3 scripts/desktop.py stop
```

使用 `python3 scripts/desktop.py make` 可尝试打包 Apple Silicon 版本。客户端连接的网关由 `DESKTOP_API_TARGET` 指定，仅接受 HTTP 回环地址和端口。上例使用轻量模式新项目的默认端口。已有项目的网关端口以 `.env.local` 中的 `GATEWAY_PORT` 为准。

展示版的本地 MV 目录为空，可以按[媒体导入说明](MV.md)补充有权使用的素材。测试范围见[验证记录](VERIFICATION.md)。
