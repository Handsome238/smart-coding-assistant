# 智能编程学习助手

Java 编程与算法学习的课程项目，提供精选题库、自定义练习、自由代码工作台三个入口。

后端已支持匿名会话、个人练习版本管理、代码草稿、固定提交、输入、对话、任务与学习记录。前端已接入个人练习、版本、代码提交及输入。功能和验收进度见[当前实现范围](docs/implementation-status.md)。

先看[工作台后端联调](docs/workspace-api.md)。模型和执行默认关闭。启用 Java 判题、运行和回放请按[执行器说明](runner-java/README.md)构建 Docker 镜像。30 道题已在审核机器上[完成核验与发布](docs/problem-bank-run-record.md)。仓库内附带的是[预览数据](docs/problem-bank-import.md)，换机时需导入正式发布包才能启用正式判题和 P001、P004 的反例搜索。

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
- [报告章节初稿](docs/report-draft.md)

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

# 只需后端，检查代码、提交、输入和离线辅导
.\scripts\workspace-smoke.ps1
```

健康地址为 `http://127.0.0.1:8080/actuator/health` 和 `http://127.0.0.1:8081/actuator/health`。服务健康只表示进程就绪，不表示已经具备学生代码执行能力。

在页面点击“建立匿名档案”后可检查会话联通。三个入口的编辑内容按浏览器和档案区分；个人练习通过业务接口保存，浏览器仍保留本地编辑与恢复状态。后端默认数据写入模块工作目录下的 `.local/backend`；换启动目录会改变默认数据库路径，可设置 `APP_DATA_DIR` 为固定绝对目录。

## 配置与依赖

`.env.example` 是配置示例，不会自动进入 Java 进程。运行 Java 时设置终端环境变量；使用数据库 Compose 时通过 `--env-file` 指定本机 `.env`。[PostgreSQL 配置说明](deploy/README.md)单独列出启动方法。

| 项目 | 固定位置 | 当前选择 |
|---|---|---|
| Java | 根 `pom.xml` 与 CI | JDK 21 |
| Maven | `.mvn/wrapper/maven-wrapper.properties` | 3.9.12，包含下载校验值 |
| Spring Boot | 根 `pom.xml` | 3.5.16 |
| Spring AI | 根 BOM | 1.1.8，按环境配置启用兼容模型客户端 |
| Vue、Vite、Monaco 等 | `frontend/package.json`、`package-lock.json` | 使用精确版本和锁文件 |
| 本机/部署数据库 | `backend` profiles、`deploy/compose.yml` | H2 开发库 / PostgreSQL 16 |

Boot 3.5 与 Spring AI 1.1 按[官方兼容关系](https://github.com/spring-projects/spring-ai#readme)配套锁定，作为课程工程的当前基线。升级时一起验证接口序列化、模型适配和依赖，不单独追随最新主版本。PostgreSQL 镜像版本依据[官方镜像列表](https://hub.docker.com/_/postgres)固定。

## Git 协作规则

**所有成员直接在 `main` 开发、提交和推送，推送后自动运行 GitHub Actions。** 不另建功能分支，不通过 PR 合入；同步远端统一使用 `git pull --rebase origin main`，不用 `git merge`、`git pull --no-rebase` 或会生成 merge 提交的普通 pull。

开始开发前，确认工作区干净，再切换并同步 `main`：

```powershell
git status
git switch main
git pull --rebase origin main
```

每完成一个独立改动，先检查和运行相关测试，只提交本次涉及的文件。下面的路径和提交说明按实际改动填写：

```powershell
git diff --check
git diff
git add <本次修改的文件路径>
git commit -m "feat(exercise): 描述本次改动"

# 推送前再次同步，保留其他成员已推送的提交
git pull --rebase origin main
# 如果同步带入了相关代码改动，重新运行对应测试
git push origin main
```

- 拉取前先提交本次已经完成的修改，保持工作区干净；多人修改同一文件时先沟通。
- rebase 发生冲突时，检查并处理冲突文件，然后执行 `git add <已解决的文件>`、`git rebase --continue`；需要放弃本次 rebase 时用 `git rebase --abort`，不要改用 merge 或随意跳过提交。
- 推送被拒绝，通常表示别人刚推送了新提交；再次 `git pull --rebase origin main`，检查并测试后重试。禁止向 `main` 强制推送，也不要改写已经推送的提交；修正问题另建一个提交。
- 推送后到 [GitHub Actions](https://github.com/Handsome238/smart-coding-assistant/actions) 查看本次提交的 **Build and test**，Java 与前端检查都通过后再交接；失败时查看日志、修复并新增提交。
- 不提交 `.env`、数据库、`target`、`node_modules`、运行日志或模型密钥。用 `git status` 检查文件范围，用 `git log --oneline` 查看提交记录。

自动检查由 [CI 工作流](.github/workflows/ci.yml) 提供，包含 Java 构建与测试，以及前端依赖安装、测试和生产构建。更完整的开发约定见 [开发协作说明](docs/development.md)。
