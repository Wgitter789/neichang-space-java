# Libflow

<img src="frontend/public/brand/libflow.svg#full" alt="Libflow Logo" width="200">

Libflow 是面向读者、馆员和运营人员的图书馆与学习空间管理平台。读者可以在线查找座位和馆藏，到馆后扫码签到或领取预留的图书。馆员负责实物交接、空间开放和读者服务，运营人员可以通过报表与 AI 分析了解资源使用情况。

[在线站点](https://amoksezwork.site) · [功能](#功能) · [技术栈](#技术栈) · [构建与运行](#构建与运行) · [邮箱与 Agent 配置](#邮箱与-agent-配置) · [测试与排查](#测试与排查)

## 功能

### 读者服务

| 模块 | 办理流程与规则 |
| --- | --- |
| 注册与登录 | 邮箱验证码注册，注册后自动登录。支持密码登录、退出和密码重置。登录会话有效期为 12 小时，退出撤销当前会话，重置密码撤销该账号的全部会话。 |
| 自习座位与研讨间 | 按日期、楼层和时间段查找位置。上海时间 21:00 前最晚可约明天，21:00 起开放后天。单次预约 30 分钟至 4 小时，研讨间至少 2 人且不得超过容量。 |
| 预约履约 | 座位从开始前 5 分钟开放扫码签到，开始满 20 分钟仍未签到则记为爽约。距离开始至少 5 分钟可取消，严格超过 5 分钟可改约。使用中可以提前结束，释放剩余时间。 |
| 图书检索与借阅 | 按分类、书名、作者或 ISBN 检索。申请成功后预留具体单册 48 小时，实际取书后开始计算 30 天借期。未逾期且尚未申请归还时，可在原应还时间上续借 14 天，最多一次。 |
| 归还与库存 | 每人最多同时占用 3 个名额，待取、在借和申请归还待验收均计入。馆员验收归还后恢复读者名额，图书确认上架后才恢复可借库存。 |
| 学习社区与服务 | 按版块发帖、评论、引用同一主题下的回复或举报内容。可评价本人预约，提交故障、咨询和申诉工单。申诉必须关联本人的预约或借阅记录。通知和个人待办分别展示办理结果与后续行动。 |
| 馆藏推荐 | 结合借阅、收藏、阅读偏好和本次输入的主题生成推荐。支持限制当前可借、排除借过的图书和提交反馈。主题匹配不足时按实际数量返回，并给出推荐依据。 |
| Lib 庄园 | 根据符合条件的扫码学习时长和借阅行为结算成长奖励。座位学习当日满 2 小时获得 15 点，此后每满 1 小时增加 5 点，最高 35 点。借阅奖励每天最多 5 点。 |

### 候补与资源分配

- **空间候补**按具体位置和重叠时段排队。读者同意自动预约后，系统在分配前重新检查开放安排、个人时间冲突和排队顺序。距开始 5 分钟时停止候补，分配成功后仍需按时签到。
- **图书候补**按书目排队。任一单册恢复可借后，系统复核队首读者是否已有同书借阅、达到名额上限或存在逾期。成功分配后保留 48 小时，取消或超时未领取的单册可继续分配。
- **并发控制**通过 MySQL 事务和行锁协调资源分配。预约先锁用户和位置，再检查时间区间。借阅先锁用户与书目，再锁定可用单册并执行条件更新。相同 `requestKey`、相同参数的预约重试返回原记录。普通借阅通过同书有效记录拒绝重复申请，网络中断后可先查询个人借阅记录。

### 工作人员与系统管理员

系统管理员拥有全部预定义权限，并负责工作人员授权和其他用户的庄园管理。成员账号可以同时获得多项岗位权限。前端根据授权展示入口，后端在办理时再次核验实际权限。

| 权限 | 岗位可办理的事务 |
| --- | --- |
| `space.manage` | 查看预约及占用、释放座位、归档与恢复历史记录、生成签到标签、预览开放日历调整的影响、处理临时关闭并查询近期审计记录 |
| `library.manage` | 维护书目与主题标签、预览及批量导入馆藏、扫码办理取还、处理破损与遗失、维修后重新上架 |
| `forum.moderate` | 发布公告、审核举报、隐藏或恢复内容。同一内容的待处理举报可以一起办理 |
| `support.manage` | 答复预约反馈，受理报障、咨询和申诉，要求补充材料并跟踪工单进展。办结工单不会自动改写原预约或借阅 |
| `reports.view` | 查看和导出运营报表，按 1 至 90 天的区间分析借还趋势、库存、空间需求和读者活跃度，支持与前一等长周期比较及 AI 分析 |

## 技术栈

版本对应当前仓库的构建清单、依赖锁文件和容器镜像。前端包与 Java 应用版本均为 `1.0.0`。镜像仅指定主版本或次版本时，表中保留相同精度。

| 层级 | 技术与版本 | 主要职责 |
| --- | --- | --- |
| Web 客户端 | Node.js 24、Vue 3.5.46、TypeScript 6.0.3、Vite 8.3.8 | 页面开发、类型检查与静态资源构建 |
| 交互与展示 | Vue Router 4.6.5、Pinia 3.0.4、@lucide/vue 1.84.0、Three.js 0.183.2 | 路由、会话状态、图标及庄园三维场景 |
| Java 服务 | JDK 21、Maven 3.9、Spring Boot 4.1.3、Spring Web MVC、Validation、Mail | HTTP 接口、业务校验、事务、定时任务与邮件 |
| 身份认证 | Spring Security 7.1.3、OAuth2 Resource Server、JWT、BCrypt、HMAC-SHA256 | 身份认证、可撤销会话、密码哈希与验证码摘要 |
| 数据访问 | MySQL 8.0、MyBatis Spring Boot Starter 4.0.0、Flyway 12.4.0 | 保存业务记录、并发分配与数据库版本迁移 |
| 临时数据与缓存 | Redis 7（Compose）、Jedis 7.4.1、Lua | 验证码、限流、登录会话、推荐结果与热门图书排名 |
| 辅助组件 | ZXing Java SE 3.5.3、Bouncy Castle 1.83 | 座位二维码生成及历史密码编码兼容 |
| Agent 服务 | Python 3.13、FastAPI 0.139.0、Uvicorn 0.38.0、Pydantic 2.12.4、HTTPX 0.28.1 | 提供独立的 Python 接口、校验模型输出并回调 Java |
| AI 工作流 | LangGraph 1.2.9、langchain-openai 1.4.0、DeepSeek | 读者推荐与管理端分析工作流，默认模型名为 `deepseek-flash`，可通过环境变量覆盖 |

依赖依据见 [Maven 配置](pom.xml)、[前端依赖锁](frontend/package-lock.json)、[Python 依赖锁](ai-service/requirements-lock.txt)、[主应用镜像](Dockerfile)、[Agent 镜像](ai-service/Dockerfile) 和 [Compose 服务定义](compose.yaml)。Spring Security、Flyway 和 Jedis 的版本由 Spring Boot 父工程管理。

### 代码与服务边界

| 路径 | 内容 |
| --- | --- |
| [frontend/src/](frontend/src/) | Vue 页面、组件、接口客户端、兼容页面逻辑和庄园场景。修改界面从这里开始 |
| [src/main/java/cn/neichang/space/](src/main/java/cn/neichang/space/) | Controller 接收请求，业务服务组织事务，Actors 核验身份与权限，Store 封装 MyBatis 访问，LibRedis 集中处理 Redis 操作 |
| [src/main/resources/](src/main/resources/) | 应用配置、楼层和座位目录、图书推荐规则，以及 Vite 生成的 static 目录 |
| [db/migration/](src/main/resources/db/migration/) | Flyway 迁移脚本，当前从 V1 基础表到 V12 馆藏标题整理 |
| [ai-service/](ai-service/) | Python 工作流、模型调用、Java 内部工具回调与模拟测试 |
| [examples/](examples/) | 标记为演示用途的样例内容。解读运营报表时需区分演示数据 |
| [scripts/](scripts/) · [src/test/](src/test/) | Windows 本地开发、构建、隔离测试脚本与 Java 测试 |

## 构建与运行

以下命令从仓库根目录执行。仅体验核心业务时，可先启动 MySQL 和 Java，前端随 JAR 提供。要一起运行 Redis 和 Agent，可使用 Compose。

### 方式一：本地构建 JAR

准备 JDK 21、Maven 3.9、Node.js 24 和 MySQL 8.0。使用有建库权限的账号创建独立数据库，并为应用账号授予该库内的迁移和日常读写权限。新库使用以下排序规则，确保关联表的字符列兼容。

```sql
CREATE DATABASE IF NOT EXISTS neichang_space_java
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs;
```

如果数据库已存在，上述语句不会修改原有表或排序规则。已有数据请先备份，启动时由 Flyway 按版本应用待执行迁移。

在启动 Java 的环境中配置下列变量。密码与密钥通过本机环境或密钥管理工具提供，避免提交到仓库。

| 变量 | 默认值或要求 |
| --- | --- |
| `DB_URL` | `jdbc:mysql://127.0.0.1:3306/neichang_space_java?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true` |
| `DB_USER`、`DB_PASSWORD` | 默认用户名 `neichang_java`，密码应与创建的应用账号一致 |
| `APP_JWT_KEY` | 必填，按 UTF-8 计算至少 32 字节。多实例应使用同一份稳定密钥 |
| `APP_PORT`、`PUBLIC_ORIGIN` | 默认端口 8080，默认公开地址 `http://localhost:8080`。修改端口时同步调整二维码使用的公开地址 |
| `DEMO_MODE` | 当前默认 `true`。仅用于受控开发环境，正式发信前设为 `false` |

```sh
npm --prefix frontend ci
npm --prefix frontend run build
mvn -B -ntp -DskipTests package
java -jar target/space-1.0.0.jar
```

构建前端时先执行类型检查，随后 Vite 清空并重建 `src/main/resources/static/`。请将手写资源保存在前端源码目录。Java 启动后访问 [本机首页](http://127.0.0.1:8080)，也可以检查 [基础配置接口](http://127.0.0.1:8080/api/config)。

**前端热更新**　保持 Java 在 8080 运行，在另一个终端执行 `npm --prefix frontend run dev`。默认访问 [Vite 开发页](http://127.0.0.1:5173)，`/api` 由 [Vite 配置](frontend/vite.config.ts) 转发至 Java。自定义后端端口时需要同步调整代理目标。

**Windows 脚本**　[Initialize-Database.ps1](scripts/Initialize-Database.ps1) 用于本机数据库初始化，[Start-Dev.ps1](scripts/Start-Dev.ps1) 可读取本地凭据并支持 `-Port` 与 `-Packaged`。项目的 [mvnw.cmd](mvnw.cmd) 和部分脚本包含本机 JDK、Maven 路径，其他机器建议使用上面的通用命令。

### 方式二：Docker Compose 启动四个服务

[compose.yaml](compose.yaml) 启动 Java、MySQL、Redis 和 Python Agent。先在启动环境中配置 `DB_PASSWORD`、`MYSQL_ROOT_PASSWORD`、`APP_JWT_KEY`、`AI_SERVICE_KEY` 和 `DEEPSEEK_API_KEY`。当前 Compose 要求这五项都有值，即使暂时不调用模型。两项服务密钥请分别生成。

```sh
docker compose config --quiet
docker compose up -d --build
docker compose ps
docker compose logs --tail=100 java ai
```

浏览器访问 [http://127.0.0.1:8080](http://127.0.0.1:8080)。MySQL 使用 `mysql-data` 命名卷，Redis 和 Agent 仅在容器网络内访问。用 `docker compose down` 停止服务并保留数据库卷。

> 当前 Compose 明确设置了 `DEMO_MODE: "true"`，Redis 关闭持久化，仅适合开发演示。切换真实发信时需修改或覆盖 Java 容器的环境配置并传入邮件参数。仅在宿主机更改同名变量不会覆盖已写死的值。

### Redis 配置与故障行为

本地运行时设置 `APP_REDIS_URL=redis://127.0.0.1:6379/0` 即可连接独立 Redis。默认键前缀为 `libflow:v1:`，通过 `APP_REDIS_PREFIX` 隔离环境。Compose 已连接内部 Redis。

| 用途 | 数据与失效条件 |
| --- | --- |
| 验证码 | Hash 保留 10 分钟，错误 5 次或验证成功即失效。Lua 原子执行限流及验证，邮箱重发间隔 60 秒，滚动一小时每邮箱 5 次、每来源地址 25 次 |
| 登录 | 同一账号与来源组合 5 分钟内允许尝试 8 次，通过后清零。ZSet 保存各次登录的独立到期时间 |
| 推荐 | 语义工作流的排序结果保留 2 分钟。缓存键包含读者、问题、偏好和馆藏快照，返回前重新校验库存和馆藏条件 |
| 热门图书 | 按统计时段缓存实际借出次数前 30 名，保留 60 秒。命中后重新查书名与库存。首页“借阅活跃”使用当前借出与预留量 |

未配置 Redis 时，验证码和会话由 MySQL 管理。启用 Redis 后，原 MySQL 会话仍可用至到期或注销，切换前申请的验证码需要重新获取。恢复 MySQL 模式后，通过 Redis 登录的用户需要重新登录。再次启用 Redis 时使用新的前缀，避免旧验证码或旧会话重新生效。

Redis 连接异常时，依赖它的认证操作会返回服务不可用，推荐与榜单缓存则回到原计算。生产环境应限制 Redis 的访问范围并要求认证。多实例部署时，各 Java 实例应使用同一 Redis 和键前缀。

## 邮箱与 Agent 配置

### 演示账号、邮件与签到地址

- **演示账号**　仅在启用演示模式且用户表为空时，[Bootstrap](src/main/java/cn/neichang/space/Bootstrap.java) 才会按已提供的非空密码初始化账号。`DEMO_ADMIN_PASSWORD` 对应 `admin`，`DEMO_READER_PASSWORD` 对应 `reader` 和 `reader2`。已有用户后再设置这些变量不会补建账号。Compose 需要显式将这些变量传入 Java 容器。
- **验证码**　演示模式下，符合投递条件的申请可在页面查看演示码。真实发信前设置 `DEMO_MODE=false`。注册只向未注册邮箱发送，重置只向已注册账号发送，页面统一提示受理结果。
- **SMTP**　配置 `SPRING_MAIL_HOST`、`SPRING_MAIL_USERNAME`、`SPRING_MAIL_PASSWORD`。默认使用 465 端口和 SSL，用户名也作为发件地址。邮件服务商要求授权码时请使用对应授权码。
- **Webhook**　也可配置 HTTPS 地址 `EMAIL_CODE_WEBHOOK`，按服务需要提供 `EMAIL_CODE_TOKEN`。有效的 Webhook 优先于 SMTP。投递失败后，服务会按本次申请编号清理预留，避免误删更新的验证码。
- **扫码入口**　`PUBLIC_ORIGIN` 应指向手机可以访问的站点根地址。默认应用只监听本机回环地址，手机上的 localhost 指向手机自身。Windows 可用 [Quick Tunnel 启动脚本](scripts/Start-QuickTunnel.ps1) 获取临时 HTTPS 地址，脚本会以关闭演示模式的配置启动 Java。

### 独立启动 Python Agent

Java 验证用户身份并组织馆藏快照。读者 Agent 用本地 BGE 向量检索和 BM25 召回相关书目，再由 DeepSeek 排序并生成推荐理由。Java 复核书目、可借量和引用后保存推荐记录。管理员 Agent 通过短期凭证查询 Java 的运营指标，比较样本量和历史周期，按需调查区域、时段和候补情况，并检索管理指引。回调会复核原登录会话和报表权限。

| 变量 | 配置位置 | 说明 |
| --- | --- | --- |
| `AI_SERVICE_URL` | Java | Python 服务地址，默认 `http://127.0.0.1:8091` |
| `JAVA_AI_URL` | Python | Java 回调地址，默认 `http://127.0.0.1:8080`。修改 Java 端口后同步修改 |
| `AI_SERVICE_KEY` | 两端 | 使用相同的随机密钥，建议至少 32 个 ASCII 字符，独立于 JWT 签名密钥 |
| `DEEPSEEK_API_KEY` | Python | 模型调用凭据，仅配置到服务端 |
| `DEEPSEEK_MODEL` | Python | 默认 `deepseek-flash`，按实际模型账号的可用配置调整 |

在另一个终端中从仓库根目录进入服务目录，使用 Python 3.13 创建虚拟环境。以下为 Windows PowerShell 命令。

```powershell
Set-Location ai-service
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements-lock.txt
.\.venv\Scripts\python.exe install_model.py
.\.venv\Scripts\python.exe -m uvicorn app:app --host 127.0.0.1 --port 8091 --no-access-log
```

macOS 或 Linux 使用 `.venv/bin/python` 替换上述虚拟环境解释器路径。访问 [Agent 健康检查](http://127.0.0.1:8091/health) 可查看工作流列表及模型密钥配置标记。健康检查成功不能证明模型额度、调用和 Java 回调均正常，需另行验证一次推荐或分析。

未启动 Python 时仍可办理预约和借阅。模型服务不可用时，主题推荐可回退到规则检索，运营分析可展示标明降级的固定条件统计。超出支持范围的问题会提示调整输入。

## 测试与排查

在仓库根目录执行前端测试和类型检查。前端依赖需先通过 `npm --prefix frontend ci` 安装。

```sh
npm --prefix frontend test
npm --prefix frontend run typecheck
```

**Java 集成测试会写入数据库。** 请在单独终端将 `DB_URL`、`DB_USER`、`DB_PASSWORD` 指向专用测试库，确认与日常业务库隔离后再运行 `mvn -B -ntp test`。已有独立 QA 实例和配置的 Windows 环境可使用 [Test-QA.ps1](scripts/Test-QA.ps1) 的 `-Java` 选项。

- 验证 Redis 路径时，将 `APP_REDIS_URL` 与 `LIBFLOW_TEST_REDIS_URL` 指向独立测试 Redis，并单独设置 `APP_REDIS_PREFIX`。前者控制应用，后者启用 Redis 专项测试。未设置后者时这些专项测试会跳过。
- 验证 MySQL 兼容路径时，移除测试终端内的 Redis 连接变量后再执行测试。
- Python 工作流测试在 `ai-service/` 目录中使用装好依赖的虚拟环境运行 `python -m unittest test_workflows`，通过模拟模型响应验证工作流。

| 现象 | 优先检查 |
| --- | --- |
| Java 启动失败 | 确认 JDK、JWT 密钥长度、数据库访问和迁移权限。外键字符列不兼容时核对库与表的排序规则 |
| 页面未更新或开发页接口失败 | JAR 方式应先构建前端再重新打包。开发模式核对 Vite 代理目标与 Java 实际端口 |
| 验证码未收到 | 核对演示模式、账号是否符合当前用途、60 秒间隔及发信渠道。收到多封邮件时使用最新一份 |
| 登录成功但管理入口不可用 | 核对工作人员授权。401 通常表示需要重新认证，403 表示当前账号缺少对应权限 |
| AI 结果标记为降级 | 检查 Python 健康接口、双向访问地址、共享密钥和模型配置。Compose 内部用服务名访问其他容器 |
