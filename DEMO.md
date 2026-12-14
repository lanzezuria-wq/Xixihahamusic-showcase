# 本地演示

需要 JDK 17、Maven 3.9+、Python 3.10+、当前项目支持的 Node.js、MySQL 8 和 Redis。脚本按默认目录 `/usr/local/mysql` 查找 MySQL，其他安装位置请先将 `MYSQL_HOME` 指向相应的 MySQL 安装目录。

在仓库根目录执行：

```bash
npm ci --prefix frontend
python3 scripts/dev.py init --lite
python3 scripts/dev.py start --lite
python3 scripts/web.py start
```

前端为 `http://127.0.0.1:5174/`，管理端入口为 `http://127.0.0.1:5174/admin/login`。初始化生成被 Git 忽略的 `.env.local`，为本机数据库和 JWT 配置生成随机值。前端启动脚本会读取该文件中的网关端口。

可选执行 `python3 scripts/seed_demo.py --confirm-demo`，在独立本机演示库内生成合成音频和演示账号。演示账号仅用于本地数据，正式环境应单独配置账号和凭证。

```bash
python3 scripts/web.py stop
python3 scripts/dev.py stop
```

也可用 Docker Compose。在填写 `.env.example` 提供的数据库密码、JWT 密钥等变量后，执行 `docker compose config --quiet` 或 `docker-compose config --quiet` 检查配置。容器启动仍需按当前环境准备镜像和构建工具。
