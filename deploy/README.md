# 部署配置

本机先使用后端默认的 H2 文件数据库即可完成框架联调。安装 Docker 后，可以改用 PostgreSQL：

```powershell
# 从仓库根目录执行；.env 只保存在本机
Copy-Item .env.example .env
docker compose --env-file .env -f deploy/compose.yml up -d --wait postgres
$env:SPRING_PROFILES_ACTIVE = 'postgres'
$env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:5432/smart_coding'
$env:SPRING_DATASOURCE_USERNAME = 'smart_coding'
$env:SPRING_DATASOURCE_PASSWORD = '<与 .env 中一致的密码>'
.\scripts\dev.ps1 backend
```

`.env` 由 Compose 读取，Java 进程使用当前终端环境变量，两者不会自动同步。具体 profile 以 `backend/src/main/resources` 的配置为准。不要将开发密码用于公网部署。

停止数据库使用 `docker compose --env-file .env -f deploy/compose.yml down`，保留数据卷。不需要删除卷来重新启动。

当前 Compose 只配置数据库。另按[执行器说明](../runner-java/README.md)构建镜像并检查容器清理，再按[题库说明](../docs/problem-bank-import.md)导入本批已核验内容。
