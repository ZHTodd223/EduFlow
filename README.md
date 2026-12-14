# EduFlow · 教务与课程管理平台

面向培训机构的教务与课程运营管理系统，提供部门、员工、班级、学员管理，以及课程维护、报名退课、报名查询与运营统计。项目采用 Controller → Service → Mapper 三层结构，重点实践数据库事务、并发容量控制、Redis 缓存与登录安全。

本项目由本人在 Tlias 教学项目基础上学习与开发，是用于学习和展示 Java 后端开发能力的个人项目，无真实商业上线或生产性能数据。EduFlow 为对外展示名称；为保持运行兼容，后端模块名、Maven 坐标、启动类、数据库名、Redis Key 及测试环境变量中的原有名称均保留。

项目仓库：[ZHTodd223/EduFlow](https://github.com/ZHTodd223/EduFlow)。

## 技术栈

| 类别 | 实际使用 |
| --- | --- |
| 运行环境 | Java 21、Maven、MySQL 8、Redis 7 |
| 后端框架 | Spring Boot 3.3.7（Web、AOP、事务管理） |
| 数据访问 | MyBatis Starter 3.0.4（注解与 XML）、PageHelper 2.1.0 |
| 缓存 | Spring Data Redis、默认 Lettuce 客户端 |
| 登录安全 | jjwt 0.11.5（HS256）、BCrypt（仅引入 spring-security-crypto，未使用完整 Spring Security） |
| 其他 | Lombok、阿里云 OSS SDK 3.18.4 |
| 测试 | JUnit 5、Mockito、Spring Boot Test、MyBatis Test、独立 MySQL 测试库与真实 Redis |
| 前端配套 | 已构建静态文件，由 Nginx 托管并反向代理；仓库中不含 Vue 源码 |

## 业务范围

| 模块 | 已实现内容 |
| --- | --- |
| 基础教务 | 部门、员工及工作经历、班级、学员的维护与查询；部分列表支持分页 |
| 课程管理 | 课程增删改查、讲师关联、容量校验、草稿 / 开放报名 / 停止报名状态切换 |
| 课程报名 | 报名、退课、重复报名校验、按课程查学员、按学员查课程 |
| 运营统计 | 课程报名人数、容量利用率、热门课程排行，以及员工和学员统计 |
| 通用能力 | JWT 登录校验、参数与业务异常处理、AOP 操作日志、OSS 文件上传 |

业务接口使用 `Result` 返回 `code`、`msg`、`data`；`code` 为 1 表示成功、0 表示失败。登录为 `POST /login`，其余业务接口通过请求头 `token` 校验 JWT。后端路径保持原样，例如 `/courses`、`/enrollments`、`/students`；Nginx 将前端 `/api` 请求反向代理至本机后端 8080 端口。

## 技术实践

### 课程报名与事务一致性

- `EnrollmentServiceImpl` 的报名和退课方法使用 `@Transactional(rollbackFor = Exception.class)`，将课程人数变更与报名记录写入或删除放在同一事务内。报名插入失败、退课删除失败或更新影响行数异常时抛出异常并回滚。
- 报名前校验课程、学员、开放状态、重复报名与剩余容量；实际占位通过数据库条件更新完成：只有 `status = 1 AND enrolled_count < capacity` 时才增加人数，并检查影响行数，避免并发请求仅依赖先查后改造成超额报名。
- 退课仅在 `enrolled_count > 0` 时减少人数；修改课程容量时要求已报名人数不超过新容量，避免容量小于已报名人数。
- 建表脚本中的报名联合唯一索引 `(course_id, student_id)` 防止重复报名，外键及 CHECK 约束约束引用、状态与容量。实际保障依赖数据库已正确建立这些约束。

关键代码：`EnrollmentServiceImpl`、`CourseMapper`、`EnrollmentMapper`；原有 `EnrollmentTransactionTest` 覆盖报名插入失败与退课删除失败的事务回滚。项目没有容量并发压测或吞吐量指标，条件更新机制不等同于性能验证。

### Redis 部门缓存

`DeptServiceImpl` 使用 Cache Aside：先查询部门列表缓存，未命中时查询 MySQL 并写回 JSON，TTL 为 30 分钟；部门新增、修改、删除完成数据库写入后删除缓存。缓存 JSON 损坏或为 `null` 时回源重建。

Redis 读失败时降级查询 MySQL，本次不再尝试写缓存；缓存写入或删除失败只记录日志。原有 `DeptCacheTest` 覆盖命中、回源、坏数据、异常降级及写入后的缓存失效。该方案存在并发读写和删除失败导致的短期不一致，未实现缓存击穿保护。

### 登录安全与失败次数控制

- 员工新增时使用 BCrypt 哈希密码，登录按用户名查出员工后使用 `matches` 比对。`Emp.password` 不参与响应序列化和 `toString`，普通员工信息修改不会更新密码。
- JWT 使用 HS256，令牌有效期 12 小时，由拦截器校验。签名密钥在进程启动时随机生成，后端重启后旧令牌失效。
- Redis 记录账号失败次数，首次失败开始计时 600 秒，累计 5 次后阻止后续登录，成功登录清除计数。Lua 将 `INCR` 与首次 `EXPIRE` 原子执行，后续失败不会刷新 TTL。
- 已存在账号按员工 ID 计数，使 MySQL 排序规则下大小写或尾部空格不同的同一账号共享计数；未知账号按去首尾空格并转小写的用户名计数。
- Redis 读计数、执行脚本或清除计数失败时拒绝登录（Fail Closed）。用户名不存在与密码错误使用统一提示。

Lua 只保证计数与首次设置 TTL 的原子性，检查次数、密码校验、失败自增之间仍有竞争窗口；账号级限制不能替代 IP 限流，也可能被恶意触发锁定。相关测试为 `EmpPasswordSecurityTest`、`LoginLimitTest`、`LoginFailLuaTest`、`LoginLimitIntegrationTest` 和 `TokenInterceptorTest`。

## 目录结构

```text
tlias-web-management/          后端模块（名称保留以兼容现有脚本和配置）
  src/main/java/org/example/  Controller、Service、Mapper、实体与工具类
  src/main/resources/         应用配置、Mapper XML、登录计数 Lua
  src/test/java/              原有自动化测试及密码迁移工具
database/                     开发建表脚本与虚构示例数据
scripts/                      Windows 后端 / 前端启动脚本
frontend/                     已构建的前端静态文件
nginx/                        Nginx 示例配置
.env.example                  环境变量模板（PowerShell 语法）
```

## 本地启动

1. 准备 JDK 21、Maven、MySQL 8 和 Redis 7。前端演示另需 Nginx，无须 Node.js 或 npm 构建。
2. 已有数据库可直接使用；新建空的开发库时，在项目根目录导入：

   ```bash
   mysql -u root -p < database/dev-schema.sql
   mysql -u root -p tlias < database/dev-sample-data.sql
   ```

   第二条为可选的虚构示例数据。建表脚本依据实体及 Mapper 整理，并非原始数据库备份；若 `tlias` 库已存在，创建数据库会报错，勿通过强制继续执行来导入已有库。示例数据重复导入会产生重复记录。

3. 复制根目录 `.env.example` 为 `.env.local.ps1`，填写本机配置。后者已被 Git 忽略，请勿提交真实凭据。

   | 配置 | 环境变量 |
   | --- | --- |
   | MySQL | `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`（必填）；默认地址为 `jdbc:mysql://localhost:3306/tlias`，用户名为 `root` |
   | Redis | `REDIS_HOST`、`REDIS_PORT`；默认 `localhost:6379`，应用使用 DB 0 |
   | OSS 上传 | `OSS_ENDPOINT`、`OSS_BUCKET_NAME`、`OSS_REGION`、`OSS_ACCESS_KEY_ID`、`OSS_ACCESS_KEY_SECRET` |

   `.env.example` 使用 PowerShell 赋值语法。OSS AccessKey 由 SDK 直接读取；文件上传需要有效 OSS 配置。Redis 不可用时登录会被拒绝。

4. 确保 MySQL 与 Redis 已启动，在项目根目录执行：

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1
   ```

   脚本优先使用 PATH 中的 Maven，否则回退到脚本中指定的本机 IDEA Maven 路径；换机器时请将 Maven 加入 PATH。设置 `JAVA_HOME` 指向 JDK 21。脚本将临时目录和 Maven 本地仓库放在项目的 `.dev-temp/` 与 `.m2/repository/`。

5. 如需前端演示，另开窗口运行 `scripts/start-frontend.ps1`，访问 `http://localhost:90`。脚本将静态文件复制到本机 Nginx；换机器需自行安装 Nginx，参考 `nginx/nginx.conf`。前端仍保留教学项目原有展示，本次仅包装后端。后端在终端按 Ctrl+C 退出，Nginx 可在其实例目录执行 `nginx.exe -s quit` 停止。

## 测试与验证

原有测试覆盖 Service 校验、异常处理、JWT 拦截器、部门缓存、密码安全、登录限制、报名回滚及员工 / 学员操作。MySQL 集成测试只允许独立测试库：

| 测试库 | 环境变量 | 约束 |
| --- | --- | --- |
| 密码测试 | `TLIAS_PWD_TEST_DB_URL`、`TLIAS_PWD_TEST_DB_USERNAME`、`TLIAS_PWD_TEST_DB_PASSWORD` | 库名必须以 `tlias_pwd_test_` 开头 |
| 事务及其他数据库测试 | `ENROLLMENT_TEST_DB_URL`、`ENROLLMENT_TEST_DB_USERNAME`、`ENROLLMENT_TEST_DB_PASSWORD` | 库名必须以 `tlias_tx_test_` 开头 |

为上述测试准备独立空库，并导入 `dev-schema.sql` 中的表定义（不执行原脚本中的 `CREATE DATABASE tlias` 和 `USE tlias`）。配置示例见 `.env.example`。密码与登录限制集成测试的应用 Redis 连接默认使用 DB 15，可通过 `REDIS_TEST_DATABASE` 覆盖；连接地址使用 `REDIS_HOST`、`REDIS_PORT`。Lua 测试独立使用 `REDIS_TEST_HOST`、`REDIS_TEST_PORT`（默认 `127.0.0.1:6379`），仅操作独立测试 Key，不执行 `FLUSHDB`。

在根目录加载本机环境变量后执行：

```powershell
. .\.env.local.ps1
$env:TEMP = Join-Path $PWD '.dev-temp'
$env:TMP = $env:TEMP
New-Item -ItemType Directory -Path $env:TEMP -Force | Out-Null
$env:MAVEN_OPTS = "-Djava.io.tmpdir=$env:TEMP"
$repo = Join-Path $PWD '.m2/repository'
Set-Location tlias-web-management
mvn "-Dmaven.repo.local=$repo" clean compile
mvn "-Dmaven.repo.local=$repo" "-DargLine=-Djava.io.tmpdir=$env:TEMP" test
```

未配置测试库 URL 时，相关数据库集成测试由原有条件注解跳过；Redis 不可用时 Lua 测试通过 Assumptions 跳过。完整密码登录测试仍依赖真实 Redis。跳过测试不代表对应功能验证通过。

历史 README 记录的完整测试结果为 JDK 21、Redis 7.0.15 下 `Tests run: 78, Failures: 0, Errors: 0, Skipped: 0`，该记录不代表本次重新执行结果。

本次验证（2026-12-14）：使用原有 JDK 21.0.12.1、Maven 3.9.16，执行 `clean compile` 和原有 `test`，均为 `BUILD SUCCESS`。Surefire 汇总为：

```text
Tests run: 74, Failures: 0, Errors: 0, Skipped: 40
```

实际通过 34 项（含 Spring 上下文启动），40 项数据库集成测试因未配置独立测试库 URL 而跳过；另外 `LoginFailLuaTest` 的 4 项测试因 Redis 不可用，在 `@BeforeAll` 的 Assumptions 检查处跳过，Surefire 将该类计为 0 项，未计入上述 74 项。本机 MySQL、Redis 端口不可达，本次未完成完整集成验证。编译及测试日志分别保存在本机忽略目录 `.dev-temp/eduflow-compile.log`、`.dev-temp/eduflow-test.log`。

## 已知限制

- 个人学习项目，未进行生产部署或性能压测，没有高并发性能、可用性或商业使用结论，也未配置 Docker 和 CI/CD。
- 未实现注册、找回密码、角色权限管理或 IP 限流。新增员工未提供密码时使用原有默认密码 `123456`；历史明文密码可用原有 `EmpPasswordMigration` 工具迁移，默认 dry-run，显式 `--execute` 才写库并创建备份表。
- Redis 为单机配置，未配置认证、哨兵或集群；部门缓存非强一致，登录依赖 Redis 可用性，登录次数检查仍存在并发竞争窗口。
- JWT 签名密钥随重启变化，未实现共享密钥或多实例令牌管理。
- `EnrollmentException` 为受检异常，现有报名事务通过显式 `rollbackFor = Exception.class` 支持回滚，保留现状。
