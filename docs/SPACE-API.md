# 学习空间三期扩展接口

更新：2026-11-23。运行入口 `http://localhost:8080`；所有路径以 `/api` 开头。

## 与正式接口文档的关系

工作区根目录 `接口文档.md` 是《实验设备借用管理系统》v1，定义了设备及设备借用的 12 个接口，并没有定义学习空间、图书或论坛接口。本次保留该文件原文，使用独立 `contract` 包及 `contract_*` 表实现兼容模块，核心实现从工作区 `gear-desk` 的对应 Spring Boot 实现适配而来。

- `/auth/login` 请求为 `{username,password}` 时使用正式契约账号；`admin / Admin@12345`、`stu_a / StuA@12345`、`stu_b / StuB@12345` 仅在演示模式初始化。设备令牌为 2 小时，返回 `accessToken/tokenType/expiresIn`。
- 设备接口：`GET/POST /equipments`、`PATCH /equipments/{id}`。
- 设备借用接口：`POST/GET /borrow-requests`、`GET /borrow-requests/me`、`GET /borrow-requests/{id}`，以及 `POST /borrow-requests/{id}/cancel|review|pickup|return`。
- 原学习空间仍用 `/login` 的 `{account,password}` 和原 JWT 撤销机制，账号和密码保持原状。正式设备账号与学习空间账号相互隔离，不会覆盖原管理员。
- 正式 v1 的字段、状态、角色、HTTP 状态、24 小时创建幂等、半开时间区间，以根目录原文为准。设备模块没有擅自把工作人员权限或馆藏单册状态塞入该协议，也没有冒充未发布的设备 v2。

以下为学习空间扩展契约，旧接口继续保留。新接口使用 `/space` 命名空间。

## 通用约定

响应为 `{code,message,data,traceId}`；成功 `code=OK`，错误 `data=null`。认证使用学习空间的 `Authorization: Bearer <token>`。

新建日历、改约、馆藏导入、工单、图书候补及预约候补必须带 `Idempotency-Key`（UTF-8 最多 255 字节）。同一用户、同一键和相同操作/内容在 24 小时内重复请求，首次返回 201（改约为 200），重放返回 200 和首次数据快照；不同操作/内容返回 409 `IDEMPOTENCY_KEY_CONFLICT`。失败回滚且不占用该键。

其他 `/space` 写操作可选幂等键。无键的重复状态操作一般返回 409 `INVALID_STATE_TRANSITION`，不会再次办理；标为已读是自然幂等，重复返回成功。工单同一状态允许补充不同内容，相同操作者连续提交完全相同内容会被拒绝。

时间输入必须带时区的 ISO-8601，例如 `2026-11-24T09:00:00+08:00`，输出采用 UTC `Z`。预约按北京时间解释。区间为 `[startTime,endTime)`。旧接口原有毫秒时间字段保留，不能将其误当作本扩展的时间格式。

有分页的接口输出 `{list,total,page,size}`。`page<1` 归为 1；`size<1` 归为 10，最大 50；非整数字符串返回 400。没有分页的接口在下文明确注明上限。

常见错误：400 `VALIDATION_FAILED/INVALID_TIME_RANGE/IDEMPOTENCY_KEY_REQUIRED`，401 `UNAUTHORIZED`，403 `FORBIDDEN/NOT_OWNER`，404 `RESOURCE_NOT_FOUND`，409 `INVALID_STATE_TRANSITION/INSUFFICIENT_AVAILABILITY/ACTIVE_REQUESTS_EXIST/IDEMPOTENCY_KEY_CONFLICT`，500 `INTERNAL_ERROR`。错误信息是面向用户的说明，不返回 SQL、凭据或堆栈。

## 工作人员授权

学习空间用户仍是原 `member/admin` 角色；职责使用额外权限表，个人资料接口不能改角色或权限。系统管理员隐含全部权限。

| 权限 | 能力 |
|---|---|
| `space.manage` | 预约管理、位置关闭、开放日历、座位码、空间管理日志 |
| `library.manage` | 书目、借阅办理、单册、批量导入 |
| `forum.moderate` | 公告、论坛审核、删除与恢复 |
| `support.manage` | 所有工单、原预约反馈答复 |
| `reports.view` | 运营报告 |

`GET /space/staff` 仅系统管理员，返回可授权用户及 `permissions`。
`POST /space/staff/{id}/permissions`：`{permissions:[...]}`，仅系统管理员。替换授权集合，不能改变另一个系统管理员的权限。权限在每次服务端请求重新核验；前端刷新后更新导航。

## 第一期：日常使用

| 方法与路径 | 请求 / 返回 | 权限 |
|---|---|---|
| GET `/space/notifications?page=1&size=10` | 分页：`id,title,body,href,createdAt,readAt` | 本人 |
| POST `/space/notifications/{id}/read` | `{}`；`{id,read:true}` | 本人 |
| GET `/space/todos` | `unread,bookings[],loans[]`，本人有效预约和待取/在借记录 | 本人 |
| GET `/space/resources` | 现有资源目录数组 | 登录 |
| GET `/space/calendar?startTime=&endTime=` | 生效日历数组，最多查询366天 | 登录 |
| POST `/space/calendar/preview` | 与发布相同的范围/类型/时间；`{affected:[{id,name,resourceId,startTime,endTime}],count}`，只读预览 | 空间管理 |
| POST `/space/calendar` | 见下文；`{event,affected:数量}` | 空间管理 |
| POST `/space/calendar/{id}/disable` | `{}`；撤销例外，不恢复已取消预约 | 空间管理 |
| POST `/space/bookings/{id}/reschedule` | `{resourceId,startTime,endTime,people?}`；原预约视图 | 本人 |
| POST `/space/bookings/{id}/end` | `{}`；更新后预约视图 | 本人 |

日历发布请求：`{scopeType:'all'|'floor'|'resource',scopeId,kind:'CLOSE'|'OPEN_WINDOW',startTime,endTime,reason,force:false}`。全馆 `scopeId` 可省略；其他使用现有楼层/资源 ID。开放窗口覆盖当日常规营业时间，必须在同一北京时间日期；优先级为位置、楼层、全馆，同级采用最新规则。任意匹配的暂停开放优先阻止预约。永久关闭位置仍通过原管理接口维护。

预览后提交会重新加锁核验，不依赖过期预览。默认有受影响预约时 409；只有显式 `force:true` 才取消未签到预约、结束已签到预约并向每位受影响读者发送原因。数据库写入、审计和通知在同一事务。撤销安排不擅自重建预约。

改约只允许开始前5分钟以前的未签到预约；按稳定顺序锁原位置和目标位置，再更新同一个预约 ID。目标关闭、超容量、时间无效、与本人/他人预约冲突或已有候补队列时整个事务回滚，旧预约完整保留。提前结束只允许当前正在使用的已签到预约；保留原计划结束时间、记录实际结束时间并释放剩余时段。

站内提醒：预约开始前30分钟、取书截止前24小时、应还日前3天及逾期。每分钟检查，事件键去重。它不代表已发送短信或邮件。

## 第二期：馆藏运营

每个现有库存生成独立 `library_copies` 单册。条码全局唯一，不因位置移动改变。现存有效借阅关联单册；已结束的旧借阅无法从旧数据推断具体册号，保持未关联，不能伪造历史。

单册状态：`AVAILABLE` 已上架、`RESERVED` 待取、`BORROWED` 在借、`AWAITING_SHELF` 待上架、`DAMAGED` 损坏、`LOST` 遗失、`MAINTENANCE` 维修、`RETIRED` 退藏。可借数只统计 `AVAILABLE`。书目数量变更同步单册，减册只退藏空闲已上架单册，历史不物理删除。

| 方法与路径 | 请求 / 返回 |
|---|---|
| GET `/space/library/copies?q=&page=1&size=10` | 条码/书名搜索，分页单册 `id,bookId,barcode,title,location,status,loanId,updatedAt` |
| GET `/space/library/copies/{id}` | `{copy,events[]}`，每次状态、原因、经办人、关联借阅、时间 |
| POST `/space/library/copies/{id}/state` | `{status,reason,location?}`，返回单册 |
| POST `/space/library/scan` | 见下文，返回 `{loanId,barcode,action}` |
| POST `/space/library/imports/preview` | `{rows:[...]}`；返回校验后的行、书目数、册数 |
| POST `/space/library/imports` | 同上，必须幂等键；返回 `bookIds,titleCount,copyCount` |

以上均需馆藏管理权限。条码输入支持扫码枪或手动输入，未实现浏览器摄像头解码。

取书：`{action:'pickup',barcode,readerId,reason}`。必须匹配已申请读者和预留单册，取书时开始30天借期。归还：`{action:'return',barcode,condition:'AWAITING_SHELF'|'DAMAGED'|'LOST'|'MAINTENANCE',reason}`，默认待上架；仅在借/待确认归还可操作。登记遗失时借阅状态为 `lost`，不填写虚假的归还时间，也不计入归还次数。重复扫码409，单册不会二次出借。

状态流转：在借/预留不能直接通过状态接口改成空闲；完好归还进入待上架；异常单册恢复后必须先进入待上架，再由工作人员确认位置并上架；退藏不恢复。旧借阅管理的“确认归还”也改为待上架，旧接口路径及字段保留。

空闲或异常单册可保持当前状态、填写不同位置及原因来记录移位；状态和位置均未改变时返回409。书目位置是新增单册的默认位置，已有单册的位置在馆藏运营中独立维护。

批量导入每行：`{title,author,category,location,quantity,isbn?,summary?}`，1–500行，每行1–1000册，整批最多5000册。每行新建一个书目，不静默合并同名/同ISBN书目；整批先验证，任何行错误全部不写入。界面支持2MB以内UTF-8 CSV，包含引号、逗号和多行字段，必须预览后提交。

## 第三期：持续运营

### 图书候补

- `GET /space/waitlist`：本人最近100条，含书名、状态、排队位置、关联借阅及取书截止。
- `POST /space/waitlist`：`{bookId}`，必须幂等键，返回 `{id,status}`。
- `POST /space/waitlist/{id}/cancel`：取消本人尚未完成的候补；已预留且未取书时同时取消该借阅并释放单册。

书目行锁串行分配，队列按ID先到先得；有等待队列时直接申请不能插队。每15秒检查一次，只有上架的空闲单册可以分配；分配即创建48小时取书申请并通知，取书仍需工作人员核验。满3本、已有同书借阅或逾期的用户结束本次候补并告知原因。取书过期释放单册后再分配下一位。

状态：`WAITING/OFFERED/FULFILLED/CANCELLED/EXPIRED/INELIGIBLE`。

### 预约候补

- `GET /space/space-waitlist`：本人最近100条，返回 `resourceId,startTime,endTime,status,booking_id,reason` 等。
- `POST /space/space-waitlist`：`{resourceId,startTime,endTime,people?,autoReserve:true}`，必须幂等键。
- `POST /space/space-waitlist/{id}/cancel`：仅取消尚在等待的本人候补。

只能对已占用且符合原预约时间规则的时段候补。用户必须明确同意成功后自动预约；每15秒在资源锁内按重叠窗口的排队顺序分配，直接预约和改约不能插队。成功生成真实预约并通知；开始前5分钟停止候补；关闭位置/临时停开或用户已有冲突预约时结束并告知原因。已成功的候补应到“我的预约”取消，不允许再次取消候补来绕过预约截止。

### 工单与申诉

| 方法与路径 | 请求 / 返回 |
|---|---|
| GET `/space/tickets?staff=false&page=1&size=10` | 本人工单分页；`staff=true` 需工单权限 |
| GET `/space/tickets/{id}` | `{ticket,events[]}`，仅本人或工单工作人员 |
| POST `/space/tickets` | `{type:'FAULT'|'QUESTION'|'APPEAL',title,body,bookingId?,loanId?}`，必须幂等键 |
| POST `/space/tickets/{id}/events` | `{status,body}`，新增公开进度记录 |

申诉必须关联本人的预约或借阅。所有工单进度均可由本人查看；不提供伪造私密内部备注。申诉答复记录人工决定，不自动修改历史签到、撤销逾期或扣除费用。

工作人员可将待受理工单推进为处理中、待补充、已答复；用户可补充说明、对已答复工单确认结案或重新打开。`CLOSED` 为终态。每次工作人员处理写审计并通知用户。

### 论坛反馈

`POST /api/forum/posts/{id}/reply` 接收 `body` 和可选的 `parentReplyId`。省略 `parentReplyId` 时评论帖子，填写同一帖子中可见的评论 ID 时回复该评论，成功返回新评论的 `id`。

`GET /api/forum/posts/{id}` 返回当前评论页 `page`。传入 `replyId` 时返回该评论所在的页。普通评论沿用原字段，针对某条评论的回复额外返回 `inReplyTo`。原评论可见时，`inReplyTo` 提供 ID、作者和正文摘录。原评论已删除或被隐藏时，只返回 `available=false`。

`GET /space/forum-feedback` 返回本人最近100条 `reports` 和最近100条 `actions`。举报处理结果包含 `resolution,response,resolvedAt`；内容作者可见删除、恢复或审核原因。原 `/admin/forum-reports/{id}` 支持额外 `reason`（1–400字）；为兼容旧客户端，未传时使用明确的标准结果说明。处理向同一目标的全部待处理举报人及内容作者发送通知，重复处理409。

### 运营报告

`GET /space/reports?startTime=&endTime=`，需 `reports.view`，最多90天。返回：

- `demand`：按预约开始时间统计前50个位置的请求数、计划小时数、未签到、提前结束。
- `circulation`：区间取书、归还、逾期归还次数。
- `overdue/copies/waitlist/tickets`：当前逾期、单册状态、候补积压、未结工单及最久等待时长快照。
- `unresolvedFeedback/unresolvedForumReports`：原预约反馈和论坛审核积压。
- `definition/generatedAt`：口径和生成时间。界面可导出同一份JSON。

预约需求和计划小时不是实际在馆人数或真实空间利用率。没有门禁/传感器数据时不伪造到馆率；当前报告没有人工设定的SLA达标率或财务赔偿统计。

