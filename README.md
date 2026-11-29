# 内厂学习空间

面向图书馆和学习空间的 Web 应用，涵盖馆藏借阅、空间预约、学习交流与运营管理。

## 功能

- 按楼层自习选座、预约研讨间、改约、取消和二维码签到。
- 检索馆藏，申请借阅或候补，办理取书、续借、归还与上架。
- 在论坛发帖、评论或回复具体评论，提交工单，查看通知与开放日历。
- 使用运营报告查看借还趋势、预约需求、库存与待处理事项。
- 根据借阅、收藏或明确输入的主题推荐馆藏。给定主题时按实际匹配数量返回。
- 支持邮箱验证码注册、账号密码登录和分角色访问控制。

## 技术栈

| 层级 | 技术 |
| --- | --- |
| 前端 | Vue 3、TypeScript、Vite、Vue Router、Pinia、Lucide |
| 服务端 | Java 21、Spring Boot、Spring Security、MyBatis |
| 数据 | MySQL 8.0、Flyway |
| Agent | Python、FastAPI、LangGraph、DeepSeek |

`frontend/` 存放前端代码，`src/` 存放 Java 服务与数据库迁移，`ai-service/` 提供 Agent 接口，`examples/` 存放明确标记的演示内容。

## 构建与运行

准备 JDK 21、Maven 3.9、Node.js 24 和 MySQL 8.0，创建数据库并为应用账号授予相应权限。Flyway 在启动时应用数据库迁移。

```sh
npm --prefix frontend ci
npm --prefix frontend run build
mvn -B -ntp -DskipTests package
java -jar target/space-1.0.0.jar
```

启动前配置 `DB_URL`、`DB_USER`、`DB_PASSWORD` 和 `APP_JWT_KEY`。JWT 密钥至少 32 字节。默认应用端口为 8080。

如需运行 Java、MySQL 和 Agent 的容器组合，可使用仓库中的 `compose.yaml`。启动前在环境中设置 `DB_PASSWORD`、`MYSQL_ROOT_PASSWORD`、`APP_JWT_KEY`、`AI_SERVICE_KEY` 和 `DEEPSEEK_API_KEY`，然后运行 `docker compose up --build`。

## 邮箱与 Agent 配置

- 真实验证码使用 `DEMO_MODE=false`。可配置 `SPRING_MAIL_HOST`、`SPRING_MAIL_USERNAME` 和 `SPRING_MAIL_PASSWORD` 进行 SMTP 发信，或通过 `EMAIL_CODE_WEBHOOK` 与 `EMAIL_CODE_TOKEN` 接入发信服务。
- Agent 由 `AI_SERVICE_URL` 指向 Python 服务，Java 与 Python 使用同一份 `AI_SERVICE_KEY`，模型 API 密钥通过 Python 环境中的 `DEEPSEEK_API_KEY` 提供。
- 首次初始化演示数据库时，可通过 `DEMO_ADMIN_PASSWORD` 与 `DEMO_READER_PASSWORD` 启用相应演示账号。
- 签到二维码使用 `PUBLIC_ORIGIN` 生成访问链接。临时共享可使用 `scripts/Start-QuickTunnel.ps1`。

## 技术文档

- [API 契约](docs/SPACE-API.md)
- [AI Agent 与推荐实现](docs/AI-AGENT-IMPLEMENTATION.md)
- [空间、馆藏和服务模块](docs/THREE-PHASES.md)
