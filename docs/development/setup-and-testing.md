# 运行与测试指南

[返回项目首页](../../README.md)

## 运行配置

### 环境与数据库

使用 JDK 21、Maven、MySQL 8 和 Redis 7。Windows 启动脚本优先使用 PATH 中的 Maven，找不到时回退到脚本中指定的 IDEA Maven 路径；换机器时应将 Maven 加入 PATH，并设置 `JAVA_HOME` 指向 JDK 21。

新建空开发库时，在支持输入重定向的终端中执行：

```bash
mysql -u root -p < database/dev-schema.sql
mysql -u root -p tlias < database/dev-sample-data.sql
```

第二条为可选的虚构示例数据。建表脚本依据实体及 Mapper 整理，并非原始数据库备份；如果 `tlias` 库已存在，创建数据库会报错，不应强制继续导入。示例数据重复导入会产生重复记录。

### 环境变量

复制根目录 `.env.example` 为 `.env.local.ps1`，将占位值替换为本机配置。文件使用 PowerShell 赋值语法，启动脚本自动加载；`.env.local.ps1` 已被 Git 忽略，请勿提交真实凭据。

| 配置 | 环境变量与默认值 |
| --- | --- |
| MySQL | `DB_URL` 默认 `jdbc:mysql://localhost:3306/tlias`，`DB_USERNAME` 默认 `root`，`DB_PASSWORD` 必填 |
| Redis | `REDIS_HOST`、`REDIS_PORT` 默认 `localhost:6379`，应用使用 DB 0 |
| OSS 上传 | `OSS_ENDPOINT`、`OSS_BUCKET_NAME`、`OSS_REGION`、`OSS_ACCESS_KEY_ID`、`OSS_ACCESS_KEY_SECRET` |

OSS AccessKey 由 SDK 直接读取，文件上传需要有效配置。Redis 不可用时，部门查询降级到 MySQL，登录拒绝请求。Redis 连接与命令超时均配置为 500ms。

### 启动与停止

确保 MySQL 与 Redis 已启动，在项目根目录运行：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1
```

后端默认监听 8080 端口，在终端按 Ctrl+C 退出。

### 前端开发与部署

前端源码位于 [frontend-src](../../frontend-src/)。安装 Node.js 和 npm 后，从项目根目录运行以下命令。Vite 的开发地址以终端输出为准，开发服务器会将 `/api` 请求转发到 `http://localhost:8080` 并去掉该前缀。

```powershell
Set-Location frontend-src
npm ci
npm run dev
```

若只演示仓库中已有的 [frontend](../../frontend/) 版本，可以跳过 npm 步骤。若修改了源码，停止开发服务器后在 `frontend-src` 中执行下列命令。构建输出到 `dist/`，部署脚本只读取根目录的 `frontend/`。更新前先备份当前部署目录。

```powershell
npm run build
if ($LASTEXITCODE -ne 0) { throw '前端构建失败' }
Copy-Item -Path .\dist\assets\* -Destination ..\frontend\assets -Recurse -Force
Copy-Item -LiteralPath .\dist\favicon.ico, .\dist\index.html -Destination ..\frontend -Force
Set-Location ..
```

将 Windows 版 Nginx 解压至 `nginx/runtime/`，确保存在 `nginx/runtime/nginx.exe`。首次安装时将[示例配置](../../nginx/nginx.conf)复制为 `nginx/runtime/conf/nginx.conf`。已有实例修改配置后需重新加载。在项目根目录运行：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start-frontend.ps1
```

脚本将静态文件复制到 Nginx 并启动，访问 `http://localhost:90`；`/api` 请求反向代理到后端。停止时在 Nginx 实例目录执行 `nginx.exe -s quit`。

## 测试配置与记录

### 独立测试环境

| 测试库 | 环境变量 | 库名要求 |
| --- | --- | --- |
| 密码测试 | `TLIAS_PWD_TEST_DB_URL`、`TLIAS_PWD_TEST_DB_USERNAME`、`TLIAS_PWD_TEST_DB_PASSWORD` | 以 `tlias_pwd_test_` 开头 |
| 事务及其他数据库测试 | `ENROLLMENT_TEST_DB_URL`、`ENROLLMENT_TEST_DB_USERNAME`、`ENROLLMENT_TEST_DB_PASSWORD` | 以 `tlias_tx_test_` 开头 |

为测试创建独立空库，导入 `database/dev-schema.sql` 中的表定义，不执行其中的 `CREATE DATABASE tlias` 与 `USE tlias`。测试会校验库名，不能使用业务库。环境变量示例见根目录 `.env.example`。

密码与登录限制集成测试使用 `REDIS_HOST`、`REDIS_PORT` 连接 Redis，默认使用 DB 15，可通过 `REDIS_TEST_DATABASE` 覆盖。Lua 测试使用 `REDIS_TEST_HOST`、`REDIS_TEST_PORT`（默认 `127.0.0.1:6379`）及相同的测试 DB 配置，仅操作独立测试 Key，不执行 `FLUSHDB`。

加载本机环境变量后，在后端模块执行：

```powershell
. .\.env.local.ps1
Set-Location tlias-web-management
mvn clean test
```

未配置测试库 URL 时，相关数据库测试由条件注解跳过；Redis 不可用时，Lua 测试通过 Assumptions 跳过，登录限制集成测试也有 Redis 可用性检查。密码集成测试中的登录用例依赖真实 Redis，完整运行需要 MySQL 测试库和 Redis 均可用。

### 测试记录

| 记录 | 环境 | 结果 |
| --- | --- | --- |
| 历史完整测试（原 README 记录，未注明日期） | JDK 21、Redis 7.0.15 | `Tests run: 78, Failures: 0, Errors: 0, Skipped: 0` |
| 最近一次执行（2026-12-14） | JDK 21.0.12.1、Maven 3.9.16 | `Tests run: 74, Failures: 0, Errors: 0, Skipped: 40` |

最近一次执行的 `clean compile` 与 `test` 均为 `BUILD SUCCESS`，实际通过 34 项，包含 Spring 上下文启动测试。40 项数据库测试因未配置独立测试库 URL 而跳过；`LoginFailLuaTest` 的 4 项用例因 Redis 不可用，在 `@BeforeAll` 的 Assumptions 检查处跳过，Surefire 将该类计为 0 项，未计入上述 74 项。

该次执行时 MySQL、Redis 端口不可达，未完成完整集成验证。历史完整结果与最近一次执行分别保留，跳过的测试不计为通过。本次文档调整未重新运行测试。

## 技术限制

- **报名一致性**：容量控制依赖 MySQL 条件更新、事务及实际建库约束；现有报名事务测试覆盖插入、删除失败时的回滚，未进行容量并发压测，也无吞吐量或延迟指标。
- **部门缓存**：先写数据库再删除缓存不保证强一致，并发读写可能回填旧值；删除失败时等待 30 分钟 TTL 过期。未实现缓存击穿保护。
- **登录限制**：Lua 仅保证自增与首次设置 TTL 的原子性，检查次数、密码校验和计数之间仍有竞争窗口。账号级限制可能被恶意触发，不替代 IP 限流；检查计数前仍会查询 MySQL。
- **Redis 部署**：当前为单机配置，未配置认证、哨兵或集群；Redis 故障时部门查询降级，登录采用 Fail Closed。
- **JWT**：有效期 12 小时，签名密钥在进程启动时随机生成，重启后旧令牌失效；未实现多实例共享密钥或令牌管理。
- **账号管理**：未实现注册、找回密码、角色权限管理或 IP 限流。新增员工未提供密码时使用默认密码 `123456`。原有 `EmpPasswordMigration` 支持历史明文密码迁移，默认 dry-run，显式 `--execute` 才写库并创建备份表。
- **事务异常**：`EnrollmentException` 为受检异常，报名与退课方法显式指定 `rollbackFor = Exception.class`。
- **部署验证**：未进行生产部署或性能压测，未配置 Docker 和 CI/CD。
