# 当前实现范围

`api.md` 和两份 DOCX 描述完整项目目标；本文件记录当前代码实际支持的部分。页面与能力接口以实际实现为准。

## 当前可以运行

| 模块 | 当前行为 |
|---|---|
| 工程 | Maven 双模块构建、JDK 21 检查、前端精确版本与锁文件、CI 文件 |
| 后端 | 匿名会话持久化、滚动续期和撤销；个人练习草稿创建、筛选查询、读取与按修订号修改；题意确认、测试快照、重新确认、独立测试维护、历史分页与恢复；幂等、归属和基线冲突校验 |
| 数据库 | Flyway V1 会话，V2 个人练习草稿，V3 不可变题意、测试版本/用例及确认幂等记录，V4 历史事件与恢复幂等记录；默认 H2 文件库；PostgreSQL profile |
| 前端 | 三个入口、共用 Monaco 工作台、匿名档案连接、个人练习、测试版本、代码和输入已接后端，三个入口已用 Chromium 和固定样例完成联调 |
| 执行器 | 内部鉴权、提交、查询、取消与回放分页。支持 Main、Solution、个人测试、精选判题和 JDI。启用需 Docker 镜像 |
| 内容与评测 | V0 至 V3 各有提取和辅导提示词。30 道草稿、172 条用例和试导入 SQL。已记录双人审核和本地发布，48 份模型评分已完成，带运行证据的对照仍需重测 |
| 工作台 | V5 工作台、幂等和发布表。代码草稿、固定提交、输入、题库查询、会话和学习记录已可联调 |
| 任务与模型 | 任务轮询与取消、快照、证据、回放读取、Spring AI 提取及单次补测。离线辅导只返回事实 |

完整路由清单、示例、配置和导入约定见[工作台后端联调](workspace-api.md)。

## 会话与个人练习接口

| 方法与路径 | 身份与用途 | 当前结果 |
|---|---|---|
| `GET /actuator/health` | 无需匿名会话，仅检查进程 | 健康时 `{"status":"UP"}`；这是运维接口，不套业务外壳 |
| `POST /api/sessions` | `X-Client-Id`、`Idempotency-Key`，正文 `displayName` | 201 创建或幂等重放匿名会话 |
| `GET /api/sessions/current` | Bearer 令牌 | 200 当前档案与续期后的到期时间 |
| `DELETE /api/sessions/current` | Bearer 令牌 | 200 撤销；再次使用令牌返回 401 |
| `GET /api/capabilities` | Bearer 令牌 | 200 实际能力与配置限额 |
| `POST /api/exercises` | Bearer 令牌、`Idempotency-Key`、创建正文 | 201 创建 `DRAFT` 资源，修订号为 1，或重放原创建响应 |
| `GET /api/exercises` | Bearer 令牌；可选筛选与游标 | 200 本人练习列表，支持标题字面量包含、状态筛选和分页 |
| `GET /api/exercises/{exerciseId}` | Bearer 令牌；历史查询成对指定 `exerciseVersion/testVersion` | 200 当前资源或历史快照；未确认时题意与测试版本均为 null |
| `GET /api/exercises/{exerciseId}/draft` | Bearer 令牌 | 200 原始题面、候选定义和当前修订号 |
| `PUT /api/exercises/{exerciseId}/draft` | Bearer 令牌、完整修改正文 | 200 修订号加一；过期基线返回 409，越权返回 404 |
| `POST /api/exercises/{exerciseId}/confirm` | Bearer 令牌、幂等键、三项版本基线、确认标记与完整测试集合 | 201 新题意及测试版本，或原确认响应；旧基线返回 409，越权返回 404 |
| `PUT /api/exercises/{exerciseId}/tests` | Bearer 令牌、题意版本与当前测试基线、完整用例集合 | 201 新 TestSet；只增加测试版本，旧基线 409 |
| `GET /api/exercises/{exerciseId}/tests` | Bearer 令牌；可选成对版本参数 | 200 当前或指定历史 TestSet，错配组合 409 |
| `GET /api/exercises/{exerciseId}/history` | Bearer 令牌；可选 `cursor/limit` | 200 本人练习的版本事件分页，包含恢复来源 |
| `POST /api/exercises/{exerciseId}/restore` | Bearer 令牌、幂等键、来源版本和当前版本基线 | 201 复制生成的新版本及恢复来源，不覆盖草稿 |

`features.customExerciseDrafts=true` 表示服务端草稿可用，`features.exerciseConfirmation=true` 表示确认可用，`features.exerciseVersionManagement=true` 表示独立测试维护与历史管理可用；默认配置的 `customExercises` 为 false。草稿保存仍不会自动确认。明确确认后资源变为 `CONFIRMED`，首次生成题意版本 1 和测试版本 1；空测试集合也有版本。没有运行记录时，练习状态为 `NOT_STARTED`。

默认配置中 codeDrafts、submissions、submissionInputs 和 conversations 为 true，Java 执行与模型调用关闭。模型未配置时不能提取，辅导回复标明 FACT_FALLBACK。配置项反映管理员启用的能力，不能代替真实环境联调。

确认快照以已保存且约束已确认的 `definition` 为准。再次确认会生成新题意和测试版本，必须重新显式提交测试集合。修改草稿和再次确认都不改变旧快照；确认本身不增加草稿修订号。历史详情中的 `definition/testSet/title` 属于所选版本，`currentExerciseVersion/currentTestVersion` 始终表示当前指针。用户期望只标记为 `USER_CONFIRMED`，观察项不参与比较，任何确认动作均不代表算法通过测试。

独立修改测试只增加测试版；恢复从历史快照复制新的题意与测试版，当前草稿及旧版本保持原样。历史记录首次确认、再次确认、测试更新和恢复，恢复事件保存来源版本。V4 为旧确认快照补记历史，不虚构运行或通过事件。恢复和测试更新会重置当前练习状态为 `NOT_STARTED`，保留原来源和核验等级。

## 执行器内部接口

内部任务支持提交、查询、取消与回放分页。未配置服务凭据返回 503，凭据不匹配返回 401，未启用相应能力返回 422。请求上限 4 MiB。参见[启动和联调](../runner-java/README.md)。

## 已处理的 P0 和 P1

| 交接编号 | 已处理内容 | 验证入口 |
|---|---|---|
| E-08 | 提取和辅导各四个可选版本，运行目录只保留提示正文 | 后端 ModelPolicyTest 和 JAR 内 prompts 资源 |
| E-09 | 独立执行器使用后端的源码、哈希、上下文、鉴权、任务外壳、终态和清理协议。旧样例按可见性修正 | RunnerFlowTest 和 [双服务联调脚本](../scripts/check_execution.py) |
| E-12、E-13、E-14、E-17 | 修复题号路径、返回类型与 long 编码，校验输入范围和目录，生成 30 道题预览 | [转换与试导入](problem-bank-import.md) |
| E-10、E-15 | 替换重复题及占位约束，覆盖滑动窗口、哈希、图搜索、背包、回溯。P001 和 P004 预留受审核限制的反例配置 | [题库](../problem-bank/README.md)和 ArraySearchTest |

## 联调进度

1. [A 的后端验收](A-后端交接.md)已覆盖会话、个人练习、历史恢复、执行证据和辅导。浏览器已用固定样例核对改错前后两次辅导，刷新后可从任务历史找回对应测试结果。
2. [F 的题库记录](problem-bank-run-record.md)和[界面记录](flow-check.md)覆盖正式发布、30 题批跑和 13 项流程试用。另一台干净电脑上的部署复现仍待完成。
3. [提交 47b09d2 的失败记录](https://github.com/Handsome238/smart-coding-assistant/actions/runs/52987039123/job/164060004762)中，REG-CT-01 未通过重复确认断言。已补充预算中断测试，尚需在相同隔离执行环境验证修复。
4. DEV-01 至 DEV-04 已完成四版离线提取回归。仍需真实模型重测提取，并用可追溯到当前提交的执行证据补测辅导。独立教学评分与冻结回归分别统计。

5. [固定 Java 样本专项](../evaluation/README.md#固定-java-样本专项)在本机 JDK 21 上实测。JDI 回放的 11 个核对点全部符合预期。6 个已知错误程序的检出数分别为固定边界 6、随机 4、约束缩减 6。缩减组的 6 个反例共从 18 个数组元素缩至 6 个，保留失败类别并各重跑两次。这些结果只覆盖当前专项样本、输入种子与本机环境。
6. 模型采集脚本通过 48 条离线模拟自测。新批次单独保留发送和引用的证据编号，要求有运行证据的案例缺证时标记为阻塞。评分表从空白生成。

7. 在同一台 Windows 电脑上新建检出目录，使用 JDK 21 和临时 H2 库验证。Maven 共通过 165 项测试，前端通过 89 项测试并完成构建。30 道题用参考解跑完 172 条固定用例，结果全部一致。冻结回归通过 22 条、失败 0 条、阻塞 38 条，所缺条件是隔离执行环境或在线模型。通过新检出目录仅确认本机可从源码复现。异机部署仍待验证。
8. 2027-01-02 本机 Docker + 真实大模型（`deepseek-flash`）全量验收：将默认 `MODEL_PROMPT_VERSION` 切换为 `v3`，在 `prompts/tutor/v3.md` 补齐指令隔离（防提示词注入）与超范围非编程问题拒答规范；在 `runner-java/Dockerfile` 支持 `ARG BASE_IMAGE` 构建镜像并修复 `Sandbox.java` 在取消中断及 Windows Docker Desktop 清理时的竞态误熔断；Maven 全量通过 **168 项测试**（`backend` 145 + `runner-java` 23），前端 89 项测试、Prettier 格式检查与生产构建全绿；`RunnerFlowTest -DdockerTests=true`（8/8）、`scripts/check_execution.py`、`scripts/check_browser.py`（Chrome 真机三入口 + JDI + 反例 + 刷新恢复）全部通过；真实大模型在线实测达成 `scripts/check_extraction.py --live-model --version all` **16/16（100%）**、`run_frozen_regression.py --run --docker --live-model` **60/60 全量执行（0 阻塞、56/60 通过 93.33%，其中 43/43 确定性工程用例、8/8 `REG-CT-*` 与 8/8 `REG-SEC-*` 全绿）**、超范围拒答与防注入专项 **V3 10/10（100%，vs V0 7/10）**，以及联动真实 Docker 沙箱的 `batch-20270102-docker` 16×3 新批次 **48/48 全返有效 `MODEL` 回复（14/14 100% 真实 Docker 证据注入与精确编号引用，非运行场景 0 虚假引用，待成员 D 人工终评签核）**。

## 本机与部署差异

当前后端是单实例，创建请求的幂等协调在单进程内串行并与数据库事务配合。草稿修改、题意确认、测试维护和恢复使用同一草稿记录协调，再检查各自基线；两个不同确认请求使用同一旧基线时只有一个成功。确认/恢复幂等记录、新版本和对应历史事件在同一事务保存。后续部署多个实例前仍须完善创建幂等的数据库级竞争受理和 `REQUEST_IN_PROGRESS` 协调。H2 用于无 Docker 的基础联调，不替代 PostgreSQL 的最终回归。

执行器默认关闭。普通构建只运行固定的可信 Java 样例，Docker 模式另测。模型评测、人工审核、冻结集回归和异机部署各自记录结果。

Spring AI 只在指定服务、模型、密钥并启用开关后调用。实际判题与模型教学效果须分别评估。
