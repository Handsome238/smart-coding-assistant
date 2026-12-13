# 目录结构与模块责任

项目采用一个代码仓库、两个 Java 进程和一个前端工程。根 Maven 只聚合 `backend`、`runner-java`；前端使用 npm，教学内容与评测独立存放。

```text
smart-coding-assistant/
├─ pom.xml                       Java 父工程、版本与 JDK 约束
├─ mvnw / mvnw.cmd               Maven Wrapper 入口
├─ .mvn/wrapper/                 Maven 版本、下载地址与校验值
├─ .env.example                  无真实密钥的环境变量模板
├─ .github/workflows/ci.yml      Java 与前端构建检查
├─ backend/                      A：业务后端与模型编排
│  ├─ pom.xml
│  └─ src/
│     ├─ main/java/cn/edu/smartcoding/backend/
│     │  ├─ BackendApplication.java
│     │  ├─ common/              响应、错误、请求编号、鉴权过滤和限流
│     │  ├─ config/              类型化配置与资源限额
│     │  ├─ session/             匿名会话、续期、撤销与创建幂等
│     │  ├─ capability/          当前实际可用能力查询
│     │  ├─ tutor/               Spring AI、提取、分级提示和受控补测
│     │  ├─ problem/             已发布题目列表与版本读取
│     │  ├─ exercise/            草稿、确认快照、测试维护与版本历史
│     │  │  ├─ ExerciseController.java / ExerciseService.java
│     │  │  ├─ ExerciseRepository.java / ExerciseDtos.java
│     │  │  ├─ ExerciseQuery.java / ExerciseCursor.java
│     │  │  ├─ ExerciseDefinition.java / ExerciseDefinitionValidator.java
│     │  │  ├─ ExerciseConfirmationService.java / ExerciseConfirmationRepository.java
│     │  │  ├─ ConfirmationRequestHash.java  版本操作正文规范化与幂等摘要
│     │  │  ├─ ExerciseVersionService.java  测试维护、历史查询与恢复事务
│     │  │  ├─ ExerciseHistoryRepository.java / ExerciseHistoryCursor.java
│     │  │  └─ ExerciseTestCases.java / ExerciseTestCaseValidator.java
│     │  ├─ submission/          代码草稿、提交、输入和哈希
│     │  ├─ task/                有界任务、轮询、取消与发现
│     │  ├─ evidence/            学习活动、错题、查看参考解
│     │  ├─ trace/               保留包，回放接口位于 runner/RunController
│     │  └─ runner/              快照、执行器客户端、结果和回放、反例策略接口
│     ├─ main/resources/
│     │  ├─ application.yml      共用配置
│     │  ├─ application-dev.yml  本机 H2 文件库
│     │  ├─ application-postgres.yml
│     │  └─ db/migration/        Flyway：V1 会话、V2 草稿、V3 确认、V4 历史与恢复、V5 工作台与已发布题目
│     └─ test/                  Java 接口与业务测试
├─ runner-java/                 B：可信执行工作进程
│  ├─ pom.xml
│  └─ src/
│     ├─ main/java/cn/edu/smartcoding/runner/
│     │  ├─ RunnerApplication.java
│     │  ├─ api/                内部路由、服务鉴权、关闭响应
│     │  ├─ config/             执行器配置
│     │  ├─ execution/          隔离编译执行边界，待实现
│     │  ├─ comparison/         精确比较与测试快照边界，待实现
│     │  └─ trace/              JDI 真实事件采集边界，待实现
│     ├─ main/resources/application.yml
│     └─ test/                  内部凭证与禁用状态测试
├─ frontend/                    C：三个入口共用前端
│  ├─ package.json / package-lock.json
│  ├─ vite.config.ts            本机端口和后端代理
│  ├─ src/
│  │  ├─ api/                   类型、统一请求与错误处理
│  │  ├─ state/                 会话与本机草稿
│  │  ├─ components/workspace/  Monaco 编辑器等共用组件
│  │  ├─ views/WorkspaceView.vue
│  │  ├─ router.ts              三入口路由
│  │  ├─ App.vue / main.ts
│  │  └─ styles.css
│  └─ tests/                    API 客户端与草稿状态测试
├─ problem-bank/                D、F：公共精选题内容与导入模板
│  ├─ templates/problem.json
│  └─ references/README.md
├─ prompts/                     D：提取和辅导 Prompt 版本
│  ├─ extraction/v0.md
│  └─ tutor/v0.md
├─ evaluation/                  E：案例、原始记录与评测
│  ├─ cases/case-template.json
│  └─ results/README.md
├─ docs/                        A 主笔统稿，其他成员提供内容，F 整理排版
│  ├─ directory-structure.md   本文件
│  ├─ implementation-status.md 当前实际功能与接口
│  ├─ exercise-drafts.md        草稿接口、完整 JSON 与联调步骤
│  ├─ exercise-confirmation.md  确认、测试来源、重新确认和历史读取
│  ├─ exercise-versions.md      独立测试维护、历史分页与恢复
│  ├─ development.md           协作和后续实施步骤
│  ├─ verification.md          本次实际构建与联调记录
│  ├─ project-plan.md          项目方案的可维护文本
│  ├─ api.md                   完整目标接口契约
│  └─ reference/               两份 DOCX 的本次基线副本
├─ deploy/                      F：本机复现与部署
│  ├─ compose.yml              PostgreSQL，暂不包含学生沙箱
│  └─ README.md
├─ scripts/                     A、E、F：启动和检查入口
│  ├─ java-env.ps1             当前进程的 JDK 与代理设置
│  ├─ dev.ps1                  分别启动三个服务
│  ├─ check.ps1                构建与测试
│  ├─ smoke.ps1                会话与能力 HTTP 联调
│  ├─ exercise-draft-smoke.ps1  仅依赖后端的草稿 HTTP 联调
│  ├─ exercise-confirmation-smoke.ps1  确认与历史版本 HTTP 联调
│  └─ exercise-versions-smoke.ps1      测试维护与历史恢复 HTTP 联调
└─ .local/                      本机路径和运行数据，Git 忽略
```

## 模块怎么连接

```mermaid
flowchart LR
    Browser[浏览器：三个入口与共用工作台] -->|/api| Backend[业务后端 8080]
    Backend --> DB[(H2 开发库 / PostgreSQL)]
    Backend -. 按配置调用 .-> Runner[可信 Java 工作进程 8081]
    Runner -. 后续隔离执行 .-> Sandbox[学生代码容器]
    Backend -. 可选受控调用 .-> Model[模型服务]
```

实线是当前可运行链路，虚线需要配置或其他模块配合。执行器进程和学生代码容器是两个层次：业务后端与可信进程均不直接在自身 JVM 中运行学生代码。

## 六人从哪里开始

| 成员 | 当前接手位置 | 接下来的具体交付 |
|---|---|---|
| A | 根构建、`backend`、`docs` | 维护初始框架、个人草稿、确认、测试维护和历史恢复；联调提交、证据与单次工具编排；同步 DTO 和接口说明；主笔并统稿最终报告 |
| B | `runner-java` | 先打通受限 Main 与 Solution；实现测试快照校验、比较、限额取消，再做 JDI 与约定题反例 |
| C | `frontend` | 在同一工作台接服务端草稿、确认、测试维护与历史恢复，区分候选和已确认版本，处理修订冲突；再接任务和刷新恢复 |
| D | `problem-bank`、`prompts` | 完成首批六题、答案依据与初始提示词，再补题库及三轮 Prompt 改进和评分 |
| E | 模块测试、`evaluation` | 逐项加入权限、版本、并发和结果语义案例；建立冻结回归与可追溯统计 |
| F | `problem-bank`、`deploy`、`docs` | 实现内容导入和参考解批跑；完成另一台电脑复现；整理报告素材、排版与演示材料 |

未实现的 Java 包目前只放 `package-info.java` 说明边界，不预造大量 Controller、Service 和空接口。新增代码按业务模块归属；共用规则先落在一个明确位置，避免前端、业务后端和运行器各自解释不同的版本或状态含义。
