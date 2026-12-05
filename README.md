# 智能编程学习助手

Java 编程与算法学习的课程项目，提供精选题库、自定义练习、自由代码工作台三个入口。

本仓库已建立初始工程，并开始接入个人练习业务。当前已支持**服务端个人练习版本管理**：草稿创建、查询、修改与题意确认，独立维护测试用例、分页查看版本历史，以及复制历史内容恢复为新版本；后续继续接入代码提交、隔离执行、分级辅导、真实回放与有限反例搜索。

已建立 Vue 3 + TypeScript + Monaco 前端、Spring Boot 业务后端、独立 Java 执行器服务、数据库迁移和统一构建。后端可建立匿名会话、读取能力、管理本人练习草稿、测试集合与版本历史；前端可切换三个入口并保存本机编辑草稿，尚未接入服务端个人练习接口。执行、判题、模型辅导、真实回放和反例搜索尚未接入，页面不会产生模拟结果。

## 从这里开始

- [完整目录结构与模块责任](docs/directory-structure.md)
- [当前已实现接口与待接入功能](docs/implementation-status.md)
- [个人练习草稿接口与联调示例](docs/exercise-drafts.md)
- [题意确认、测试快照与历史读取](docs/exercise-confirmation.md)
- [测试维护、历史列表与恢复](docs/exercise-versions.md)
- [开发协作与后续小步骤](docs/development.md)
- [本次构建与联调记录](docs/verification.md)
- [完整项目方案](docs/project-plan.md) · [完整接口契约](docs/api.md)
- [项目方案 DOCX](docs/reference/智能编程学习助手_项目方案.docx) · [接口文档 DOCX](docs/reference/智能编程学习助手_接口文档.docx)

## 本机启动

需要 JDK 21、Node.js 24 和 Git。Maven 已由 Wrapper 固定，无需自行安装；首次启动会下载依赖。初始框架默认使用 H2 文件数据库，因此不要求先安装 Docker、PostgreSQL 或配置模型密钥。

```powershell
# 在本仓库根目录执行，只修改当前终端
$env:JAVA_HOME = 'C:\你的安装目录\jdk-21'
cd frontend
npm.cmd ci
cd ..
```

打开三个终端，在仓库根目录分别执行。其他成员需在两个 Java 终端各设置一次自己的 `JAVA_HOME`，或在启动命令后加 `-JavaHome 'JDK21路径'`；当前电脑可直接使用已保存的本机路径：

```powershell
.\scripts\dev.ps1 backend
```

```powershell
.\scripts\dev.ps1 runner
```

```powershell
.\scripts\dev.ps1 frontend
```

浏览器打开 **http://127.0.0.1:5173**。前端通过 Vite 将 `/api` 代理至 `127.0.0.1:8080`。执行器只在 `127.0.0.1:8081` 提供内部服务，浏览器不直接调用它。关闭对应终端中的进程使用 `Ctrl+C`。

本次搭建的电脑已在被 Git 忽略的 `.local/java-home.txt` 中记录独立 JDK 21 路径，启动脚本会优先使用它。其他成员设置自己的 `JAVA_HOME` 即可；需要临时覆盖时使用 `-JavaHome '路径'`。脚本沿用当前终端已有的无认证 HTTP 代理用于 Maven 下载，不保存代理地址，也不修改系统 Java 配置。

Linux/macOS 使用 JDK 21，在不同终端执行 `./mvnw -pl backend spring-boot:run`、`./mvnw -pl runner-java spring-boot:run` 和 `cd frontend && npm ci && npm run dev`。若本机 Maven 下载需要代理，请在当前终端设置对应的 Maven JVM 选项。

## 检查与联调

```powershell
# 构建 Java 模块、运行测试，再安装、测试并构建前端
.\scripts\check.ps1

# 在两个 Java 服务已启动时检查真实 HTTP 会话和能力查询
.\scripts\smoke.ps1

# 只需后端已启动，检查服务端个人练习草稿
.\scripts\exercise-draft-smoke.ps1

# 只需后端已启动，检查确认、重新确认和历史版本
.\scripts\exercise-confirmation-smoke.ps1

# 只需后端已启动，检查独立测试维护、历史分页与恢复
.\scripts\exercise-versions-smoke.ps1
```

健康地址为 `http://127.0.0.1:8080/actuator/health` 和 `http://127.0.0.1:8081/actuator/health`。服务健康只表示进程就绪，不表示已经具备学生代码执行能力。

在页面点击“建立匿名档案”后可检查会话联通。三个入口的编辑内容按浏览器和档案区分；当前页面仍使用本机草稿，服务端个人练习通过 API 联调，二者暂不自动同步。后端默认数据写入模块工作目录下的 `.local/backend`；换启动目录会改变默认数据库路径，可设置 `APP_DATA_DIR` 为固定绝对目录。

## 配置与依赖

`.env.example` 是配置示例，不会自动进入 Java 进程。运行 Java 时设置终端环境变量；使用数据库 Compose 时通过 `--env-file` 指定本机 `.env`。[PostgreSQL 配置说明](deploy/README.md)单独列出启动方法。

| 项目 | 固定位置 | 当前选择 |
|---|---|---|
| Java | 根 `pom.xml` 与 CI | JDK 21 |
| Maven | `.mvn/wrapper/maven-wrapper.properties` | 3.9.12，包含下载校验值 |
| Spring Boot | 根 `pom.xml` | 3.5.16 |
| Spring AI | 根 BOM | 1.1.8，仅预留依赖管理，未启用模型客户端 |
| Vue、Vite、Monaco 等 | `frontend/package.json`、`package-lock.json` | 使用精确版本和锁文件 |
| 本机/部署数据库 | `backend` profiles、`deploy/compose.yml` | H2 开发库 / PostgreSQL 16 |

Boot 3.5 与 Spring AI 1.1 按[官方兼容关系](https://github.com/spring-projects/spring-ai#readme)配套锁定，作为课程工程的当前基线。升级时一起验证接口序列化、模型适配和依赖，不单独追随最新主版本。PostgreSQL 镜像版本依据[官方镜像列表](https://hub.docker.com/_/postgres)固定。

## Git

仓库使用 `main`，每个独立模块或修正分别提交。远程 `origin` 已配置为本项目的 GitHub 仓库，检查通过后按独立功能分步提交和推送。用 `git log --oneline` 查看记录。后续提交建议一次只解决一个可检查的问题，先运行相关测试，再提交对应文件。不要提交 `.env`、数据库、`target`、`node_modules` 或模型密钥。
