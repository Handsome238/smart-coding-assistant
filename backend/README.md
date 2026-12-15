# Java 业务后端

当前实现了可持久保存的匿名学习会话、会话退出、能力查询、健康检查，以及个人练习草稿的创建、查询、修改和题意确认。确认会保存不可变题意及测试版本，支持重新确认、独立测试维护、历史组合读取、历史分页和恢复为新版本。代码草稿、提交、输入、任务、证据、学习记录和辅导接口见[工作台联调](../docs/workspace-api.md)。

## 启动与检查

从仓库根目录执行，使用 JDK 21：

```powershell
.\mvnw.cmd -pl backend test
.\mvnw.cmd -pl backend spring-boot:run
```

macOS / Linux 将 `.\mvnw.cmd` 换成 `./mvnw`。默认监听 `127.0.0.1:8080`，健康检查是 `GET /actuator/health`。前端通过 Vite 代理访问业务接口，无需额外 CORS 配置。

默认 `dev` profile 使用 H2 文件数据库，首次启动由 Flyway 创建表。不需要 Docker、PostgreSQL 或模型密钥。数据库路径相对当前工作目录，使用 Maven 启动时通常位于 `backend/.local/backend/`；直接从仓库根运行 jar 时位于根目录 `.local/backend/`。需要固定位置时设置绝对路径 `APP_DATA_DIR`，再启动服务。

## 当前接口

| 方法与路径 | 功能 | 前置条件 |
|---|---|---|
| GET `/actuator/health` | 进程与数据库健康状态 | 无 |
| POST `/api/sessions` | 建立匿名会话 | JSON `displayName`，`X-Client-Id`、`Idempotency-Key` |
| GET `/api/sessions/current` | 读取当前档案并续期 | `Authorization: Bearer <accessToken>` |
| DELETE `/api/sessions/current` | 撤销当前凭证 | 同上 |
| GET `/api/capabilities` | 查询实际开关及配置上限 | 同上 |
| POST `/api/exercises` | 创建本人个人练习草稿 | Bearer 令牌、`Idempotency-Key`、创建正文 |
| GET `/api/exercises` | 分页、按状态或标题查询本人练习 | Bearer 令牌；可选 `cursor/limit/status/q` |
| GET `/api/exercises/{exerciseId}` | 查询当前或历史确认版本 | Bearer 令牌；可选成对传 `exerciseVersion/testVersion` |
| GET `/api/exercises/{exerciseId}/draft` | 读取原始题面与结构化候选草稿 | Bearer 令牌 |
| PUT `/api/exercises/{exerciseId}/draft` | 按基线修订号修改草稿 | Bearer 令牌、`baseDraftRevision` 及完整修改正文 |
| POST `/api/exercises/{exerciseId}/confirm` | 确认已保存题意并创建题意/测试快照 | Bearer 令牌、`Idempotency-Key`、三项基线、`confirmed=true` 和 `initialTests` |
| PUT `/api/exercises/{exerciseId}/tests` | 整套替换测试，只增加测试版本 | Bearer 令牌、当前题意和测试基线、完整 `cases` |
| GET `/api/exercises/{exerciseId}/tests` | 读取当前或历史测试集合 | Bearer 令牌；可选成对传 `exerciseVersion/testVersion` |
| GET `/api/exercises/{exerciseId}/history` | 分页读取版本事件 | Bearer 令牌；可选 `cursor/limit` |
| POST `/api/exercises/{exerciseId}/restore` | 将历史组合复制为新的题意与测试版本 | Bearer 令牌、`Idempotency-Key`、来源版本和当前基线、`confirmed=true` |

业务接口返回 `code/message/data/requestId`；错误还包含 `error.retryable` 和 `error.details`。请求编号同步返回在 `X-Request-Id`。非法 JSON、未知字段、额外查询参数和不合法类型会被拒绝，正文上限为 256 KiB。只有健康检查使用 Actuator 自身的 `{ "status": "UP" }` 格式。

只公开精确健康路径的 GET/HEAD 和规范路径的会话创建；其他请求先认证，再检查正文。编码或矩阵参数等路径别名直接拒绝，不能跳过过滤器；查询参数仍可正常 URL 编码。临时数据库连接或事务资源故障统一返回可重试的 `503 SERVICE_UNAVAILABLE`，SQL 或完整性错误保持 500。并发会话续期只延长到期时间，返回数据库实际保存值。

Java 语言开关已声明；`features.customExerciseDrafts=true` 表示草稿接口可用，`features.exerciseConfirmation=true` 表示题意确认可用，`features.exerciseVersionManagement=true` 表示独立测试维护、历史列表与恢复可用。执行、追踪、提取和模型辅导由部署配置控制，默认关闭。前端已接入个人练习、代码和输入。提取任务可按草稿修订找回，见[工作台联调](../docs/workspace-api.md)。

个人练习的请求字段、完整 JSON 和调用顺序见 [草稿接口联调说明](../docs/exercise-drafts.md)、[题意确认联调说明](../docs/exercise-confirmation.md) 和 [测试与历史联调说明](../docs/exercise-versions.md)。只需启动后端，即可从仓库根目录运行 `scripts/exercise-draft-smoke.ps1`、`scripts/exercise-confirmation-smoke.ps1`、`scripts/exercise-versions-smoke.ps1`。

创建草稿与创建请求的幂等记录在同一事务保存；同一档案、相同键和相同正文重试返回原 201 响应，正文改变返回 `IDEMPOTENCY_CONFLICT`。其他档案的相同键互不影响。创建仍沿用当前单实例幂等协调模式。

修改使用数据库条件更新：只有 `baseDraftRevision` 等于当前修订号才写入并递增，否则返回 `VERSION_CONFLICT`，不会覆盖已保存内容。所有查询和修改先检查档案归属；其他人的编号与不存在编号统一返回 `RESOURCE_NOT_FOUND`。

手动整理的 `definition` 可以作为结构化候选保存，也可以明确设为 `null`。非空定义必须符合 Java 入口和受支持 Schema 子集；保存候选不会生成已确认题意版本或测试版本。手动整理时 `extractionId` 为 null，采用建议须提供同一草稿修订的提取编号。

确认使用已保存的候选定义，要求 `constraintsConfirmed=true`，并检查草稿修订号与当前题意/测试版本。首次确认的两个版本基线显式传 null；成功创建版本 1/1，即使 `initialTests=[]` 也会创建空测试版。重新确认生成新的题意和测试版本，测试必须重新明确提交，不隐式沿用旧集合。确认不递增 `draftRevision`，只有修改草稿会递增。确认与草稿修改使用同一资源锁，过期基线不能覆盖当前内容。

题意快照、测试集合、当前指针和确认幂等响应在一个事务保存。幂等键按当前档案、具体确认路径和键隔离，保留 24 小时；同键同正文返回原 201，同键异体返回 409。历史版本只读，修改草稿和再次确认不会改变旧快照。用户填写的期望标记为 `USER/USER_CONFIRMED`；没有期望的观察项不参与比较。保存测试没有执行代码，也不产生通过结论。

独立测试修改只增加 `testVersion`，不改变题意或草稿；新集合和 `TESTS_UPDATED` 历史事件一起保存。历史分页按创建时间、历史编号倒序，游标绑定档案、练习和页大小。恢复复制所选历史定义与测试，重新验证后生成更大的两个版本，并记录 `RESTORED` 和 `restoredFrom`；当前未确认草稿保持不变。恢复使用独立的 24 小时幂等记录，同键重试不会再生成版本。确认、测试修改与恢复都从 `NOT_STARTED` 开始，不继承通过状态。

会话令牌随机生成，数据库的会话表只保存其 SHA-256 摘要，有效请求滚动延长 30 天。为保证创建会话的同键重试得到原返回，幂等表保留含令牌的创建响应 24 小时，下一次创建时清理过期项；本地数据库是私有运行数据，不应提交 Git 或共享。撤销后重放创建请求不会恢复凭证。

创建会话的锁覆盖事务提交，数据库还有 `(client_id, idempotency_key)` 唯一键。当前按单个业务进程运行，未实现多实例分布式锁；后续部署多个实例时应将并发受理改为数据库竞争与 `REQUEST_IN_PROGRESS` 协议。

## 配置

| 环境变量 | 默认值或作用 |
|---|---|
| `BACKEND_PORT` | `8080` |
| `SERVER_ADDRESS` | `127.0.0.1`；容器内设置 `0.0.0.0` |
| `APP_DATA_DIR` | `./.local/backend`；只用于默认 H2 |
| `SPRING_PROFILES_ACTIVE` | `dev`；连接 PostgreSQL 时设为 `postgres` |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | PostgreSQL 连接，默认库 `smart_coding`，密码必填 |
| `SPRING_DATASOURCE_URL` / `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` | Spring 标准配置，优先于 YAML，可供 Compose 注入 |
| `RUNNER_BASE_URL` | `http://127.0.0.1:8081`，启用 RUNNER_ENABLED 并提供凭据后使用 |
| `RUNNER_SERVICE_TOKEN` | 内部服务凭证，不能传给浏览器 |
| `CURSOR_SIGNING_KEY` | 可选，至少 32 个 UTF-8 字节的高随机字符串；不配置时使用进程内随机密钥，重启后旧分页游标失效 |

PostgreSQL 的迁移脚本与 H2 共用。V1 创建会话和会话创建请求表；V2 新增 `exercise`、`exercise_draft`、`exercise_creation_requests`，分别保存资源归属与摘要、可变题意草稿、创建幂等记录；V3 新增 `exercise_version`、`personal_test_version`、`test_case`、`exercise_confirmation_requests`，保存不可变题意、测试集合、用例和确认幂等记录；V4 新增 `exercise_history`、`exercise_restore_requests`，保存历史事件与恢复幂等响应，并为已有 V3 确认快照补记原创建时间的历史。后续按模块增加递增迁移，不修改已在团队数据库运行的迁移。完整数据设计见 `../docs/api.md` 和 `../docs/project-plan.md`。

## 包与交接

| 包 | 内容或接入位置 |
|---|---|
| `common` | 响应封装、异常映射、请求编号、正文限制、身份过滤和单实例限流 |
| `config` | 服务连接与资源上限配置 |
| `session` | 当前匿名会话及创建幂等事务 |
| `capability` | 对外实际能力，接入功能后再开放对应开关 |
| `problem` | 已发布题目的版本查询与公开字段过滤 |
| `exercise` | 草稿与确认接口、事务及持久化、筛选游标、定义/测试类型校验、不可变快照、独立测试维护、历史分页与恢复 |
| `submission` / `task` | 固定代码、哈希、任务查询与取消 |
| `evidence` / `trace` | 真实证据、归属及回放分页 |
| `runner` | 独立执行器客户端；不能在业务 JVM 执行学生代码 |
| `tutor` | 题意提取、模型调用、事实回复与分级提示 |

V5 新增工作台记录、幂等响应与已发布题表。前端只访问后端公开路由。Spring AI 通过配置启用，每轮辅导至多补测一次，模型不能选择任意提交或执行命令。

JUnit 覆盖会话基础、个人练习草稿、结构化定义、题意确认、测试用例校验及版本管理。确认相关场景包括首次及重复确认、空测试版本、幂等冲突、基线并发、权限隔离、历史不可变性和来源/类型限制；测试维护与恢复还检查版本独立递增、草稿保留、历史分页和恢复幂等；实际执行结果记录在 `docs/verification.md`。H2 的兼容模式不能代替后续 PostgreSQL 集成验证。
