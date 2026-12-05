# Java 执行器

这是独立可信工作进程的初始框架，默认监听 `127.0.0.1:8081`。目前可以启动、检查健康、校验内部服务凭证和拒绝未启用的任务。**尚不编译或运行学生代码，也不生成轨迹、判题结果或假任务。**

## 启动

在仓库根目录使用 JDK 21：

```powershell
.\mvnw.cmd -pl runner-java spring-boot:run
```

macOS / Linux 使用 `./mvnw -pl runner-java spring-boot:run`。构建后的独立程序为 `runner-java/target/runner-java-0.1.0-SNAPSHOT.jar`。服务健康检查：`GET http://localhost:8081/actuator/health`。

| 配置 | 默认值 | 用途 |
|---|---|---|
| `RUNNER_PORT` | `8081` | 工作进程 HTTP 端口 |
| `RUNNER_BIND_ADDRESS` | `127.0.0.1` | 容器内需设 `0.0.0.0`，仅放在内部服务网络 |
| `RUNNER_SERVICE_TOKEN` | 空 | 业务后端调用使用的独立 Bearer 凭证 |

启动不依赖 Docker 或模型密钥。未配置 `RUNNER_SERVICE_TOKEN` 时，健康检查正常，内部接口返回 `503 RUNNER_UNAVAILABLE`。配置后，无效凭证返回 `401 RUNNER_UNAUTHORIZED`；有效凭证仍返回 `422 CAPABILITY_UNAVAILABLE`，因为隔离执行尚未实现。此错误使用配套接口文档第 8 章的内部错误码；后端可映射为外部 `FEATURE_DISABLED`。

只有精确的应用健康路径 `/actuator/health` 公开，其余路径统一先检查服务凭证，包括编码路径、矩阵参数路径和未知路由。配置 `server.servlet.context-path` 时，健康路径位于该应用前缀之下；路径别名不能绕过鉴权。

## 已搭建的边界

| 路径 | 目前行为 | 后续接入 |
|---|---|---|
| `POST /internal/runner/jobs` | 鉴权后明确返回能力未启用 | 快照校验、幂等登记与任务排队 |
| `GET /internal/runner/jobs/{jobId}` | 鉴权后明确返回能力未启用 | 查询已登记任务与不可变结果 |
| `POST /internal/runner/jobs/{jobId}/cancel` | 鉴权后明确返回能力未启用 | 终态竞争、终止与清理 |
| `GET /internal/runner/jobs/{jobId}/trace-events` | 鉴权后明确返回能力未启用 | 已封存真实事件的分页读取 |

以上路由没有完整请求 DTO、业务字段验证和任务存储。已提供统一错误外壳、请求编号和已声明长度超过 4 MiB 时的提前拒绝；现阶段不会读取执行正文。真正受理任务前，还须实现有界流式正文读取（覆盖 chunked 请求）、未知字段拒绝及完整第 8 章快照校验，不能只靠 `Content-Length`。

代码按 `api`（服务边界）、`config`（运行配置）、`execution`（隔离运行）、`comparison`（可信比较）、`trace`（真实事件）分包；后三项仅提供职责说明，后续再添加实现。反例生成由业务层组织受控候选，复用本模块固定任务协议，不在这里建立第二套业务题库。

## 实现隔离执行时的约定

可信工作进程和学生容器是两个不同边界。工作进程持有完整测试快照并比较结果；学生容器每次只接收必要输入，不接收期望答案、参考解、服务凭证或 Docker socket。

后续 `execution` 适配器须使用受控容器镜像、非 root 用户、禁外网、只读根文件系统与受限临时目录，并设置 CPU、内存、进程线程、输出和墙钟上限。`javac -g -proc:none` 与 Java 执行均在该边界内进行；不得添加在后端或本机直接执行学生源码的调试捷径。资源初值、取消清理及 JDI 事件语义以配套接口文档第 8 章为准。

启用真实执行前，必须完成任务固定快照验证、有限队列、超时与取消、退出清理、输出限额、精确比较和真实轨迹测试，再同步后端能力开关。健康检查 `UP` 仅表示服务可响应，不表示可以运行代码。

## 检查

```powershell
.\mvnw.cmd -pl runner-java test
```

当前边界测试覆盖健康可用、凭证缺失/错误、未配置凭证时关闭服务能力、正确凭证仍不受理任务、请求编号、未实现查询不伪造状态，以及已知长度的超大正文提前拒绝。真实 HTTP 测试还覆盖非根应用前缀、编码/矩阵参数别名和健康路径别名，确认请求经过实际容器路由后仍受鉴权保护。
