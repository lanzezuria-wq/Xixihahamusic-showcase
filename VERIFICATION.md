# 展示版验证

本页记录展示快照的检查结果。仓库截图使用课程项目的本地演示数据。

| 检查 | 结果 |
| --- | --- |
| `mvn -o -B -ntp verify` | 后端构建通过，164 个测试通过 |
| `npm test --prefix frontend` | 6 个测试通过 |
| `npm run build --prefix frontend` | 前端生产构建通过 |
| `npm test --prefix desktop` | 10 个协议测试通过 |
| `npm run prepare:web --prefix desktop` | 桌面网页资源构建通过 |
| `docker-compose config --quiet` | 使用示例变量校验 Compose 配置通过 |

本次未运行完整业务联调，未生成或安装 macOS 应用包，也未重测第三方音源可用性。
