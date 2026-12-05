# Java 业务后端

当前实现了可持久保存的匿名学习会话、会话退出、实际能力查询和健康检查。个人练习、提交、执行任务、辅导及回放包已经分好边界，尚未提供这些业务接口。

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

业务接口返回 `code/message/data/requestId`；错误还包含 `error.retryable` 和 `error.details`。请求编号同步返回在 `X-Request-Id`。非法 JSON、未知字段、额外查询参数和不合法类型会被拒绝，正文上限为 256 KiB。只有健康检查使用 Actuator 自身的 `{ "status": "UP" }` 格式。

Java 语言开关已声明，执行、辅导、个人练习等服务端能力均为 `false`。这些开关表示已经能够使用的能力，不代表项目计划；本机前端编辑和草稿不等于后端已实现保存与运行。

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
| `RUNNER_BASE_URL` | `http://127.0.0.1:8081`，预留连接配置，尚不发执行请求 |
| `RUNNER_SERVICE_TOKEN` | 预留内部服务凭证，不能传给浏览器 |

PostgreSQL 的迁移脚本与 H2 共用。目前只有会话、创建请求两张表；后续按模块增加 Flyway `V2__...sql`，不要修改已在团队数据库运行的迁移。正式练习、测试与运行结果的数据设计见 `../docs/api.md` 和 `../docs/project-plan.md`。

## 包与交接

| 包 | 内容或接入位置 |
|---|---|
| `common` | 响应封装、异常映射、请求编号、正文限制、身份过滤和单实例限流 |
| `config` | 服务连接与资源上限配置 |
| `session` | 当前匿名会话及创建幂等事务 |
| `capability` | 对外实际能力，接入功能后再开放对应开关 |
| `problem` / `exercise` | 精选内容、个人草稿及不可变题意/测试版本 |
| `submission` / `task` | 固定代码、哈希、任务查询与取消 |
| `evidence` / `trace` | 真实证据、归属及回放分页 |
| `runner` | 独立执行器客户端；不能在业务 JVM 执行学生代码 |
| `tutor` | 模型调用边界，当前 `DisabledModelGateway` 返回能力未开放 |

模型与执行器包不注册公开业务 API；没有模型密钥也能启动。后续通过 Spring AI 实现模型适配器时，应保留题目/提交/测试/证据关联，并由业务服务限定工具次数，不能让模型直接调用宿主机命令。

JUnit 覆盖会话生命周期、创建幂等、并发重试、过期和续期、未知字段/类型、请求上限及身份隔离。数据迁移在测试中真实运行，但 H2 的兼容模式不能代替后续 PostgreSQL 集成验证。
