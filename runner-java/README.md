# Java 执行器

后端通过回环地址访问 /internal/runner/jobs。执行器需要 JDK 21、Docker CLI 和本机 Linux 容器引擎。使用独立测试机，确保引擎可以挂载当前进程的临时目录。端口只供业务后端使用，服务凭据只在两个 Java 进程间共享。

## 在仓库根目录检查

先设置 JAVA_HOME。Windows 用下面的命令，Linux 将 .\mvnw.cmd 换成 ./mvnw，python 换成 python3。

    .\mvnw.cmd verify
    docker build -t smart-coding-jdk:21 runner-java
    # 若直连 Docker Hub 受限，可改用：docker build --build-arg BASE_IMAGE=m.daocloud.io/docker.io/library/eclipse-temurin:21-jdk -t smart-coding-jdk:21 runner-java
    .\mvnw.cmd -pl runner-java -Dtest=RunnerFlowTest -DdockerTests=true test
    python -B -X utf8 scripts/check_execution.py

第一条命令只运行仓库内固定的可信样例。第三条命令让同一组执行测试走 Docker。最后一条命令用随机凭据和临时 H2 导入 30 道测试题并启动两个打包服务，检查自由运行、个人练习错误与改正、观察项、P001 全套判题、隐藏用例过滤、JDI 数组事件、反例复现及普通运行重放。审核标记只在这次测试库中生效。服务退出后数据库销毁。工作进程代码变动后要重新打包和构建镜像。

## 打开工作台执行能力

在同一 PowerShell 终端设置以下变量，再从该终端打开两个继承环境的终端运行项目启动脚本。不要把生成的凭据写入仓库。

    $env:RUNNER_SERVICE_TOKEN = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
    $env:RUNNER_ENABLED = 'true'
    $env:RUNNER_TRACE_ENABLED = 'true'
    $env:RUNNER_BASE_URL = 'http://127.0.0.1:8081'
    $env:RUNNER_VERSION = 'java-21-r1'

执行器终端运行 .\scripts\dev.ps1 runner，后端终端运行 .\scripts\dev.ps1 backend。前端另用未设置凭据的终端运行 .\scripts\dev.ps1 frontend。手动启动时也可以分别配置相同的密钥。健康检查只表示进程在运行，上面的容器测试才会启动编译和运行任务。

## 行为与边界

- 支持 Main.java 标准输入和 Solution.java 的约定静态方法。参数按声明顺序从对象读取，long 和 long[] 按十进制字符串传输。方法的调试打印与返回值分别保存。
- 编译与每次输入使用独立容器。学生进程只收到本次输入和所需入口信息。工作目录在执行时只读，禁用外部网络，限制 CPU、内存、进程和输出。镜像缺失或引擎不可用时任务失败，没有宿主机执行备用路径。
- 同时运行 2 个任务，等待队列 8 个。相同任务重复请求返回首次受理结果。完成记录保留约 5 分钟，最多保存 128 份。清理失败时停止接单，排查前缀为 coding- 的容器与临时目录后重启。
- 正式判题要求审核题的 ALL 用例。个人测试通过只说明与用户期望一致。样例和单次运行均不给正式通过结论。隐藏用例不返回输入、期望、实际值或异常文本。
- 回放按行号和调试事件记录主类方法、局部变量、数组、栈与异常，受事件数、深度、数组长度和时间预算限制。截断时保留原因。仅面向首轮单文件程序。
- 反例由业务后端编排，按合法输入域生成候选，参考解与学生代码分别执行。只有重复观察到同一失败才保留反例。详见[题库发布说明](../docs/problem-bank-import.md)。


## 浏览器验收

准备好上面的 Docker 镜像并在仓库根目录执行。Python 需要 Playwright 和 Chromium，可用 CHROMIUM_PATH 指定已有 Chromium 可执行文件路径。

    npm --prefix frontend ci
    python -m pip install playwright
    python -m playwright install chromium
    python -B -X utf8 scripts/check_browser.py

脚本启动独立的临时 H2、后端、执行器、Vite 和 Chromium。模型只连接回环地址的固定响应，校验入口传递、标题引用、方法名缺失、提示及证据关联，不消耗外部模型额度。请勿将测试截图或回复计入真实模型效果评分。

- 自由工作台输入 3，显示平方 9 且不判题。
- 精选题 P001 运行整套测试，逐步显示真实栈帧，然后提交错误代码寻找全负数反例。
- 自定义练习使用题库外的最大非空前缀和。提取题意、确认方法名、采纳并确认负数用例，验证错误程序得到不匹配结论，查看提示、替换代码重测、刷新后核验代码与结果。

Docker 自动清理与主动停止同时发生时，执行器会再次检查容器是否确已消失。仍无法确认时停止接单，健康接口返回 DOWN。后端观察到清理失败或执行器明确拒绝服务后会关闭新执行能力，并在下次查询时检查恢复情况。已接收的任务仍可查询和取消。
