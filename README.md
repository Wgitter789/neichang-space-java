# 内厂学习空间

内厂学习空间提供自习选座、研讨间预约、馆藏借阅、学习交流与运营管理。项目使用 Vue 3、Spring Boot 和 MySQL，应用默认入口为 http://localhost:8080/。

## 当前实现

- 自习选座、研讨间预约、分钟级时间输入与拖动时间轴、占用查询、取消、二维码签到与超时释放。
- 我的预约、状态/关键词筛选、排序、预约关联反馈。
- 论坛列表与详情、分类、发帖、回复、举报、作者删除、管理员删除/审核、内容回收站与恢复。
- 个人名称、头像选择/拖入、裁剪预览、保存和移除；角色不能通过个人资料修改。
- 馆藏查询、分类、可借库存、借阅申请、取书、续借、归还，以及管理员书目、库存和借还办理。
- 管理员释放占用、删除/恢复已结束预约、关闭/恢复位置、强制关闭前核对影响、管理日志、反馈答复、二维码生成/换码/打印。
- 密码登录、邮箱验证码注册、邮箱或手机验证码找回密码、验证码倒计时与校验、退出和令牌撤销。

当前包含 6 类、18 本演示馆藏，共 59 册，每本独立设置数量及书架位置；论坛有 5 个版块及 10 篇明确标记的示例帖。演示库存/位置不代表真实馆藏，原有帖子和记录保留。头像支持自定义方形选区：拖动框内移动、拉动四角改大小，也可在完整原图上拖出新选区，确认预览后保存。新增功能详见 [分类与头像更新说明](docs/CONTENT-AND-AVATAR.md)。本机默认使用演示验证码。真实邮件支持 SMTP 或 Webhook，真实短信使用 Webhook。

## 三期运营扩展

已增加通知与待办、开放日历、原子改约、提前结束、工作人员授权；单册条码、扫码枪借还、异常状态、待上架与CSV整批导入；图书/预约候补、工单申诉、论坛处理反馈和运营报告。归还后需确认上架才恢复可借。详见 [三期实施与验收](docs/THREE-PHASES.md) 与 [扩展接口契约](docs/SPACE-API.md)。工作区正式设备 v1 的12个接口由独立兼容模块提供，账号与学习空间隔离。

## 技术栈与目录

| 层次 | 实际使用 |
| --- | --- |
| Java | Microsoft OpenJDK 21.0.13.1 LTS |
| Web 后端 | Spring Boot 4.1.3 / Spring MVC / Spring Security |
| 数据 | 本机 MySQL 8.0.46 / MyBatis 4.0.0 starter / Flyway V1–V9 |
| 认证 | Bearer JWT（12 小时）、数据库撤销表、BCrypt；兼容旧 scrypt 密码并在登录后升级 |
| 二维码 | ZXing 3.5.3 |
| 前端 | Vue 3.5.46 / TypeScript 6.0.3 / Vite 8.3.8 / Router 4.6.5 / Pinia 3.0.4 |
| 验证 | JUnit / Spring Boot Test / MockMvc / 真实 MySQL / vue-tsc |

```text
neichang-space-java/
  frontend/
    src/components/       原页面模板、独立头像裁剪器及四个运营工作区
    src/compat/           已有业务交互及样式的兼容适配层
    src/api.ts            统一响应、JWT、失效会话恢复、受保护头像处理
    src/session.ts        Pinia 会话与 sessionStorage
    src/main.ts           Vue 与 Hash Router 入口
    public/favicon.svg    应用图标
  src/main/java/cn/neichang/space/
    *Controller.java      HTTP 路由
    *Service.java         认证、资料、预约、管理、论坛、馆藏业务
    Actors.java           当前用户与管理员权限
    Security.java         JWT 和安全过滤器
    Store.java            查询、行锁、管理审计
    SqlMapper.java        MyBatis 参数化 SQL Provider
    Catalog.java          楼层、资源和预约时间规则
    Bootstrap.java        资源初始化与空库演示账号
    Api.java              统一响应与异常处理
  src/main/resources/
    application.yml       环境变量配置
    db/migration/         已应用的 Flyway 迁移；后续只能追加版本
    resources.json        楼层、座位和研讨间资源目录
    static/               Vite 构建输出，随 JAR 一起运行
  src/test/               真实 MySQL 业务集成测试
  scripts/                初始化、导入、校验、构建、启动
  examples/catalog.json   18 本示例馆藏与 10 篇示例帖，含数量、位置与稳定导入键
  docs/                   交付说明与页面截图
  .local/                 本机加密凭据、JWT 密钥和运行配置（已忽略）
  .tools/                 本地运行日志（已忽略）
```

前端已接入 Vue、Router、Pinia 和 TypeScript，并拆出页面模板；原有命令式 DOM 交互保留在 `compat/` 中以保持功能。这不是全量 Composition API 改写。TypeScript 类型检查覆盖 TS/Vue，兼容 JS 使用 `checkJs:false`。后端采用 Controller → Service → Store/MyBatis，当前接口以 Map 承载字段，Mapper 使用 SQL Provider，没有声称实现尚未编写的 DTO/Mapper XML。

## 启动、构建与测试

在项目目录的 PowerShell 终端中执行。日常启动脚本兼容 Windows PowerShell 5.1 和 PowerShell 7，并自动选择当前宿主对应的可执行文件；初始化、维护与测试脚本仍建议使用 PowerShell 7。本机数据库已初始化，无需再次运行初始化脚本。

```powershell
# 源码开发运行，Java 接口及已有构建的页面在 8080
& .\scripts\Start-Dev.ps1

# 前后端完整构建：类型检查、Vite、Java 集成测试、可执行 JAR
# 如正在运行打包版，先在其启动窗口 Ctrl+C
& .\scripts\Build.ps1

# 运行打包版
& .\scripts\Start-Dev.ps1 -Packaged

# 只执行后端测试
& .\scripts\Invoke-Maven.ps1 -Arguments @('-B', '-ntp', 'test')

# 单独备份当前 MySQL
& .\scripts\Backup-Database.ps1

# 导入示例（自动备份、重复执行不重复插入，需要 Flyway V3）
& .\scripts\Manage-Examples.ps1 -Action Seed

# 归档本批示例，保留用户的借阅记录、回复和反馈
& .\scripts\Manage-Examples.ps1 -Action Retire

# 前端开发热更新：另开窗口，Java 服务保持在 8080
npm --prefix frontend run dev
```

前端开发端口为 5173，`/api` 代理到 8080。打包版无需 Node 参与运行。`Start-Dev.ps1 -Port 8082` 可改端口；使用前端开发服务器时需同步修改代理目标。

首次部署时先安装工具、`npm --prefix frontend ci`，然后运行 `scripts/Initialize-Database.ps1`，在自己的窗口输入已有 MySQL 管理员密码。脚本只创建 `neichang_space_java` 库及仅限此库的应用账号，管理员密码不保存。

若 IDE 默认终端是 Windows PowerShell 5.1，仍可直接执行 `./scripts/Start-WithAI.ps1`。启动器会使用该宿主目录中的 `powershell.exe`；PowerShell 7 则使用 `pwsh.exe`，无需为启动项目另行安装或切换终端。

本机应用凭据和 JWT 密钥用 Windows DPAPI 加密在 `.local/`，绑定当前 Windows 用户，不能直接复制到别的电脑。也可在自己的启动环境设置 `DB_URL`、`DB_USER`、`DB_PASSWORD`、`APP_JWT_KEY`。JWT 密钥至少 32 字节。不要提交这些文件或在命令行参数中填写密码。

启动默认只监听 `127.0.0.1`。`DEMO_MODE=true` 时页面显示演示验证码。真实发送使用 `DEMO_MODE=false`，同时配置发信渠道。`PUBLIC_ORIGIN` 控制二维码链接，应为用户可访问的应用地址。

在空数据库中使用演示模式时，可在启动前设置 DEMO_ADMIN_PASSWORD 和 DEMO_READER_PASSWORD，分别创建演示管理员和读者账号。已有账号由数据库管理。

## 用 QQ 邮箱发送注册验证码

在 QQ 邮箱网页的设置中开启 SMTP 服务并生成授权码。有发件邮箱即可配置，网站可以继续使用临时的 Cloudflare 地址。启动器用 `smtp.qq.com:465` 建立 SSL/TLS 连接。

```powershell
# 填写完整的 QQ 邮箱地址，按提示输入 SMTP 授权码。
& .\scripts\Set-EmailConfig.ps1 -Address '你的账号@qq.com'

# 使用旧 JAR 的隧道需要先停止，再构建并启动。
& .\scripts\Start-QuickTunnel.ps1 -Stop
& .\scripts\Build.ps1
& .\scripts\Start-QuickTunnel.ps1 -WithAI -AIPort 8092
```

配置写入 `.local/email-smtp.credential.xml`，由 Windows DPAPI 加密并绑定当前用户。`Start-Dev.ps1` 会读取该文件，Quick Tunnel 启动时自动关闭演示模式。单独在本机验证真实收信时，先设置 `$env:DEMO_MODE='false'` 再启动 Java。授权码由邮箱签发，其用途是授权应用发信。

自定义 SMTP 可通过 `SPRING_MAIL_HOST`、`SPRING_MAIL_USERNAME`、`SPRING_MAIL_PASSWORD` 等 Spring Boot 配置指定。已有的 `EMAIL_CODE_WEBHOOK` 仍优先于 SMTP，`SMS_CODE_WEBHOOK` 继续用于短信，两者可分别配置对应的 `*_CODE_TOKEN`。

启动后用未注册的邮箱请求验证码，收到邮件后在 10 分钟内填写验证码、昵称和密码完成注册。`/api/config` 的 `codeChannels` 包含 `email` 表示已配置邮件渠道，实际送达以收信结果为准。

## Cloudflare Quick Tunnel 外网访问

在项目目录运行下列命令。启动脚本使用 `target/space-1.0.0.jar`、本机 MySQL、Node.js 以及 `.tools/cloudflared.exe` 或 `PATH` 里的 `cloudflared.exe`。已有的 Java 或 AI 服务占用端口时，可通过 `-Port`、`-AIPort` 和 `-GatewayPort` 指定空闲端口。使用 `-WithAI` 时还需配置项目的本机 AI 密钥。

```powershell
# 启动 Java、AI 和隧道。省略 -WithAI 可只启动 Java 和隧道。
& .\scripts\Start-QuickTunnel.ps1 -WithAI

# 在另一个终端查看本次公网地址和访问口令
(Get-Content .\.local\quick-tunnel\state.json -Raw | ConvertFrom-Json).url
$access = Import-Clixml .\.local\quick-tunnel\access-password.xml
[PSCredential]::new('tunnel', $access).GetNetworkCredential().Password

# 停止隧道及本次启动的应用进程
& .\scripts\Start-QuickTunnel.ps1 -Stop
```

访问者先输入本次外网口令，再使用已有的站内账号登录。脚本关闭演示验证码，并将本次 HTTPS 地址写入 `PUBLIC_ORIGIN`，供生成签到二维码使用。Java、AI 接口和口令网关均监听本机回环地址。隧道日志位于 `.local/quick-tunnel/cloudflared.log`。

Quick Tunnel 无需自有域名或 Cloudflare 账号，适合临时演示。每次启动都会生成新的地址和口令，旧地址及使用旧地址生成的二维码随旧隧道失效。若需要长期使用固定网址，可将域名接入 Cloudflare 后配置正式隧道。见 [Cloudflare Quick Tunnels 文档](https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/)。

## 环境位置与占用

| 目录 | 用途 | 本次测量 |
| --- | --- | --- |
| D:\DevTools\java | JDK 21 | 327.6 MiB |
| D:\DevTools\maven | Maven 3.9.9 | 10.1 MiB |
| D:\DevTools\java-tools | Java 格式化工具 | 3.4 MiB |
| D:\DevCache\maven | Java 依赖缓存 | 101.5 MiB |
| D:\DevCache\npm | 前端缓存 | 166.8 MiB |

以上为本机开发工具参考路径。应用所需的数据库与依赖缓存可按部署环境配置。

## 验收与边界

实现细节见 [实施与验收说明](docs/IMPLEMENTATION.md) 和 [AI 实施文档](docs/AI-AGENT-IMPLEMENTATION.md)。读者推荐优先匹配本次明确输入的主题、书名或作者，结果不足时按实际匹配数量返回。验证码用于注册和找回密码，登录使用账号和密码。

后续完善建议：逐页替换 `compat/` 为响应式 Vue 组件；增加明确的 Java DTO 与分页查询；接入真实通知渠道；馆藏增加每册条码、到期提醒和盘点。上述为后续工作，不计入本次已完成项。


## AI 本机联调

`./scripts/Start-WithAI.ps1 -Packaged` 启动 Java 8080 和 Python 8091。已有密钥从 `.local/` 的 DPAPI 配置读取。`./scripts/Seed-AITags.ps1` 为未编辑的演示馆藏补主题标签，先备份且可重复执行；真实书目在馆藏管理中维护标签。

服务启动后可显式使用演示账号运行 `python ai-service/check_integration.py --demo-accounts --report .local/ai-e2e-report.json`。它核对管理员权限、统计与证据完全一致、全部自习区、临时兴趣隔离和反馈所有权，不保存长期兴趣或提交反馈。部署、完整验收及数据限制见 [AI 实施文档](docs/AI-AGENT-IMPLEMENTATION.md)。

Agent 分析与推荐支持跨页面任务小窗，可拖动、调整大小、收起和放大返回；刷新会提示中断，退出或切换账号会清除任务。座位页采用编号分区展示。独立测试环境启动与完整验收结果见 [Agent 小窗与多账号验收](docs/QA-AGENT-WINDOW-20261127.md)。
