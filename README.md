# Tlias 学习管理系统

一个用于练习 Java Web 三层架构的教学管理后端项目：部门、员工、班级、学员、课程的增删改查，以及课程报名/退课、统计报表、操作日志和文件上传。

前端使用已经构建好的静态文件（不是 Vue 源码），由 Nginx 托管页面并把 `/api` 反向代理到本机后端 8080 端口。

## 技术栈

后端按实际 `pom.xml` 与源码统计，未使用任何未列出的框架：

| 类别 | 实际使用 |
| --- | --- |
| 语言 / 运行时 | Java 21 |
| 框架 | Spring Boot 3.3.7（Web + AOP） |
| 持久层 | MyBatis（mybatis-spring-boot-starter 3.0.4），注解与 XML 混用 |
| 分页 | PageHelper 2.1.0 |
| 数据库 | MySQL 8（mysql-connector-j） |
| 令牌 | jjwt 0.11.5（HS256） |
| 密码哈希 | spring-security-crypto 中的 `BCryptPasswordEncoder`（未引入完整 Spring Security） |
| 缓存与计数 | Redis 7（`spring-boot-starter-data-redis`，默认 Lettuce 客户端） |
| 对象简化 | Lombok |
| 文件存储 | 阿里云 OSS SDK 3.18.4 |
| 前端 | 已构建静态文件 + Nginx 反向代理 |
| 测试 | JUnit 5、Mockito、Spring Boot Test、MyBatis Test、独立 MySQL 测试库、真实 Redis |

## 目录结构

- `tlias-web-management/`：后端源码（Controller → Service → Mapper 三层），`src/main/resources/lua/login_fail.lua` 是登录失败计数的 Redis 脚本。
- `frontend/`：已构建的前端静态文件，无须 Node.js 或 npm 构建。
- `nginx/nginx.conf`：Nginx 示例配置，监听 90 端口。
- `database/dev-schema.sql`：按现有实体和 Mapper 推导的建表脚本，只用于新建空库。
- `database/dev-sample-data.sql`：虚构示例数据，仅供空的开发库导入。
- `scripts/`：本机 Windows 启动脚本（`start-backend.ps1`、`start-frontend.ps1`）。

## 已实现的业务模块

所有接口统一返回 `Result`（`code` 1 成功 / 0 失败，`msg` 提示，`data` 数据）。除 `POST /login` 外，其余接口都要求请求头带 `token`，由 `TokenInterceptor` 校验 JWT。

| 模块 | 主要接口 | 说明 |
| --- | --- | --- |
| 登录 | `POST /login` | 用户名 + 密码换取 JWT；同一账号连续失败 5 次后锁定 10 分钟 |
| 部门 | `GET/POST/PUT /depts`、`GET /depts/{id}`、`DELETE /depts?id=` | 删除前检查部门下是否还有员工 |
| 员工 | `GET /emps`（分页）、`GET /emps/{id}`、`GET /emps/list`、`POST /emps`、`PUT /emps`、`DELETE /emps?ids=` | 含工作经历（`emp_expr`）联动维护，新增/修改写 `emp_log` |
| 班级 | `GET /clazzs`（分页）、`GET /clazzs/{id}`、`GET /clazzs/list`、`POST /clazzs`、`PUT /clazzs`、`DELETE /clazzs/{id}` | 删除前检查班级下是否还有学员 |
| 学员 | `GET /students`（分页）、`GET /students/{id}`、`POST/PUT /students`、`DELETE /students/{id}`、`PUT /students/violation/{id}/{score}` | 违纪扣分累加次数与分数 |
| 课程 | `GET /courses`（分页）、`GET /courses/{id}`、`POST /courses`、`PUT /courses/{id}`、`DELETE /courses/{id}`、`PATCH /courses/{id}/status` | 状态：0 草稿、1 开放报名、2 停止报名 |
| 报名 / 退课 | `POST /enrollments`、`DELETE /enrollments/{id}` | 事务 + 条件更新控制容量，详见下节 |
| 报名查询 | `GET /courses/{courseId}/students`、`GET /students/{studentId}/courses` | 按课程查学员、按学员查课程 |
| 统计报表 | `GET /report/empJobData`、`empGenderData`、`studentCountData`、`studentDegreeData`、`courseEnrollmentData`、`courseCapacityData`、`popularCourses?limit=` | 均为聚合查询，`limit` 限制在 1–100 |
| 操作日志 | `GET /log/page` | 分页查看 `operate_log`，由 `@Log` 注解 + AOP 写入 |
| 文件上传 | `POST /upload` | 上传到阿里云 OSS，需要配置 OSS 凭据 |

## 课程报名与退课：事务、并发与一致性

**报名（`EnrollmentServiceImpl.createEnrollment`）**

1. 方法标注 `@Transactional(rollbackFor = Exception.class)`，整个流程在同一个事务内，任意一步失败都整体回滚。
2. 先做业务校验并给出可读提示：课程 ID / 学员 ID 非空、学员 ID 在 int 范围内、课程存在、学员存在、课程状态为 1（开放报名）、无重复报名、已报名人数未达容量。
3. 再用一条带条件的更新占位：

   ```sql
   UPDATE course SET enrolled_count = enrolled_count + 1
   WHERE id = #{courseId} AND status = 1 AND enrolled_count < capacity
   ```

   只有影响行数为 1 才算占位成功，否则抛业务异常。`enrolled_count < capacity` 写在 `WHERE` 里，所以并发下不会出现“两个请求都通过校验后把容量撑爆”的情况——这条更新本身是原子的。
4. 最后插入 `course_enrollment` 记录，影响行数不为 1 同样回滚。

**退课（`deleteEnrollment`）**

1. 先按 id 查报名记录，不存在直接抛异常。
2. 条件更新 `UPDATE course SET enrolled_count = enrolled_count - 1 WHERE id = ? AND enrolled_count > 0`，影响行数不为 1 则回滚。
3. 再删除报名记录，影响行数不为 1 则回滚。

**数据库层的兜底约束**

- `course_enrollment` 上的唯一索引 `(course_id, student_id)`：即使应用层校验被绕过，也不会产生重复报名。
- `course` 上的 `CHECK (capacity > 0)`、`CHECK (status IN (0,1,2))`、`CHECK (enrolled_count BETWEEN 0 AND capacity)`：容量与状态不会被写成非法值。
- `course.teacher_id`、`course_enrollment.course_id`、`course_enrollment.student_id` 的外键：引用的课程/学员必须真实存在。

**修改课程容量**同样走条件更新：`UPDATE course SET ... WHERE id = ? AND enrolled_count <= #{capacity}`，避免“校验通过后有人报名”导致容量小于已报名人数。

以上机制的正确性由 `EnrollmentTransactionTest` 与 `ParameterValidationTest` 覆盖（回滚、异常分支、非法参数）。项目未做压测，也没有分布式锁或乐观锁版本号，因此这里只保证单机 MySQL 事务下的数据一致性，不代表高并发场景下的性能结论。

## 密码安全（BCrypt）

- 存储：`EmpServiceImpl.save()` 在写库前用 `BCryptPasswordEncoder`（强度默认 10）对初始密码做哈希；请求体没有密码时使用项目约定的默认初始密码。`emp.password` 列存的是 60 字符哈希，长度定义为 `VARCHAR(255)` 以便将来更换算法。
- 校验：`login()` 先按 `username` 查出员工，再用 `passwordEncoder.matches(明文, 密文)` 比对。哈希带随机盐，同一明文每次加密结果不同，所以不能把密码拼进 `WHERE` 条件。
- 不泄露：`Emp.password` 上加了 `@JsonProperty(access = WRITE_ONLY)`（响应永不输出、入参仍可接收）和 `@ToString.Exclude`（日志与操作日志不打印哈希）；`list`、`getById`、`listAll` 三处查询 SQL 都不再 SELECT `password` 列。
- 不覆盖：`EmpMapper.updateById` 里已移除 `password` 的更新分支，`PUT /emps` 只改普通信息，客户端传 `password` 也不会写入。
- 迁移工具：`tlias-web-management/src/test/java/org/example/tool/EmpPasswordMigration.java` 可把历史明文密码一次性转成 BCrypt 哈希。默认 dry-run 只打印统计，加程序参数 `--execute` 才写库，并在写库前自动建备份表；已符合 BCrypt 格式的记录会跳过，空密码和超长密码只报告不重置，重复执行不会二次哈希。
- JWT 签名密钥在启动时用 `Keys.secretKeyFor(SignatureAlgorithm.HS256)` 随机生成（256 位，满足 HS256 的最小长度要求），因此后端重启后旧令牌失效。

## Redis 缓存与登录失败限制

Redis 只承担两件事：部门列表缓存、登录失败次数计数。没有引入 Redisson、分布式锁、消息队列、布隆过滤器或 Redis 集群。

**依赖与连接配置**

- `pom.xml` 只新增 `spring-boot-starter-data-redis`，使用默认的 Lettuce 客户端，没有额外引入连接池。
- 连接信息在 `application.yml` 的 `spring.data.redis`：`host` / `port` 默认 `localhost:6379`，可用环境变量 `REDIS_HOST` / `REDIS_PORT` 覆盖；`database` 固定为 0。
- `timeout`（命令超时）与 `connect-timeout`（连接超时）都设为 500ms，Redis 故障时请求最多等待半秒，随后进入降级或拒绝逻辑。
- 当前是单机、单连接、无密码的简单配置，未配置哨兵、集群、连接池或高可用。

**部门列表：Cache Aside**

1. 读：`DeptServiceImpl.findAll()` 先读 `tlias:dept:list`，命中则把 JSON 反序列化为 `List<Dept>` 返回，不查 MySQL。
2. 未命中：查询 MySQL，把结果序列化为 JSON 写回 Redis，TTL 30 分钟。
3. 写：新增、修改、删除部门时，先完成数据库写入，再**删除**缓存（不是更新缓存），下一次读自然回源重建。
4. 数据库写入失败时异常直接抛出，不会执行后面的缓存删除；缓存删除失败只记录 `warn`，不影响已经成功的数据库写入，旧数据最多存活到 TTL 到期。
5. 降级：Redis 读失败时直接查 MySQL，且本次不再尝试写缓存；写缓存失败也只记录日志并返回数据库结果。部门查询不会因为 Redis 不可用而失败。
6. 坏数据：JSON 解析失败或内容为 `null` 时按未命中处理，回源后用新结果覆盖旧值。

**登录失败限制**

- 计数脚本 `src/main/resources/lua/login_fail.lua`：先 `INCR`，仅在返回值为 1 时执行 `EXPIRE`。因此只有第一次失败设置 600 秒 TTL，后续失败只累加计数、不刷新 TTL；整个脚本在 Redis 内原子执行，避免“先 GET 再 INCR”在并发下丢计数。
- 规则：同一账号累计失败 5 次后，第 6 次起直接返回“登录失败次数过多，请稍后再试”；TTL 到期后自动恢复；登录成功后删除计数 Key。
- Key：真实账号用 `tlias:login:fail:emp:<员工ID>`；不存在的账号用 `tlias:login:fail:unknown:<去首尾空格并转小写后的用户名>`。
- 为什么用员工 ID：`emp.username` 的排序规则是 `utf8mb4_unicode_ci`，MySQL 比较时忽略大小写和尾部空格，而 Redis Key 区分大小写。若直接用输入的用户名拼 Key，`Admin`、`admin`、`ADMIN   ` 会变成三个 Key，失败次数被拆散；先按用户名查出员工，再用员工 ID 拼 Key，才能和 MySQL 的“同一账号”判断保持一致。查不到员工时才退回规范化后的用户名。
- Fail Closed：登录过程中任何 Redis 操作失败（读计数、执行 Lua、删除计数）都抛出“登录服务暂不可用，请稍后再试”，不会在无法判断失败次数时放行登录。
- `checkLoginLimit()` 在按用户名查询员工之后执行，所以被锁定的账号在锁定期内仍会产生一次 MySQL 查询；这是账号级限制的固有成本，项目未做 IP 限流或前置拦截。

**这个方案的局限**

- 缓存与数据库不是强一致：先写库再删缓存之间如果有并发读，旧值仍可能被重新写回；删除失败时也只能等 30 分钟 TTL 自然过期。
- 未做缓存击穿保护：缓存失效瞬间的并发请求可能同时回源 MySQL；只有单个部门列表 Key，不存在多 Key 同时过期导致的雪崩放大。
- 登录限制存在竞争窗口：检查计数、BCrypt 校验、失败自增不是同一个原子操作，多个并发请求可能同时通过检查；Lua 只保证“自增 + 首次设置 TTL”这一步原子。
- 账号级锁定可以被恶意利用：知道用户名就能在 10 分钟内反复把该账号锁死；也无法阻止所有 MySQL 查询。
- 未实现 IP 限流、验证码、分布式限流、审计告警，Redis 也是单机部署；Redis 不可用时登录按 Fail Closed 拒绝，部门查询降级到 MySQL。

## 数据库表结构与索引

9 张表，字段以 `database/dev-schema.sql` 和业务库实际结构为准。

| 表 | 用途 | 关键约束 / 索引 |
| --- | --- | --- |
| `dept` | 部门 | 主键 `id`；`name` 非空 |
| `emp` | 员工 | 主键 `id`；`username` 唯一索引（登录与新增用）；`password` 非空；`dept_id` 逻辑关联 `dept` |
| `emp_expr` | 员工工作经历 | 主键 `id`；`emp_id` 关联 `emp` |
| `emp_log` | 员工变动日志 | 主键 `id`；`info` 为文本 |
| `clazz` | 班级 | 主键 `id`；`name` 非空；`master_id` 指向 `emp.id` |
| `student` | 学员 | 主键 `id`；`name` 非空；`clazz_id` 关联 `clazz`；`violation_count` / `violation_score` 默认 0 |
| `course` | 课程 | 主键 `id`；`teacher_id` 普通索引 + 外键 `emp.id`；三个 CHECK 约束（容量 > 0、状态取值、已报名人数不超过容量） |
| `course_enrollment` | 报名记录 | 主键 `id`；唯一索引 `(course_id, student_id)`；`student_id` 普通索引；两个外键分别指向 `course`、`student` |
| `operate_log` | 操作日志 | 主键 `id`；记录类名、方法名、参数、返回值、耗时 |

索引设计：除主键外只保留 `emp.username`（唯一）、`course.teacher_id`、`course_enrollment.student_id` 以及 `course_enrollment` 的联合唯一索引。这四类索引分别服务于“按用户名登录/查重”“按讲师筛选课程”“按学员查已报名课程”“防止重复报名”，其余查询的过滤与分页条件都走主键，已用 `EXPLAIN` 人工分析过，暂不新增索引。

## 本地环境配置与启动

1. 启动 MySQL，确认本地 `tlias` 库及其表已存在。新建空库可直接导入脚本：

   ```bash
   mysql -u root -p < database/dev-schema.sql
   mysql -u root -p tlias < database/dev-sample-data.sql   # 可选，虚构演示数据
   ```

   `dev-schema.sql` 会先 `CREATE DATABASE tlias`，库已存在时会报错停止，不会覆盖现有数据；`dev-sample-data.sql` 重复执行会产生重复记录。

2. 复制项目根目录的 `.env.example` 为 `.env.local.ps1`，把 `change_me` 替换为本机真实值（至少要有 `DB_PASSWORD`）。`.env.example` 只含占位符、可以提交；`.env.local.ps1` 已被 Git 忽略，不要把真实凭据提交上去。
   数据库、OSS、Redis 的配置项全部通过环境变量读取，`application.yml` 中不保存任何账号密码：`DB_URL` / `DB_USERNAME` / `DB_PASSWORD`，`OSS_ENDPOINT` / `OSS_BUCKET_NAME` / `OSS_REGION`，以及由 OSS SDK 直接读取的 `OSS_ACCESS_KEY_ID` / `OSS_ACCESS_KEY_SECRET`；Redis 使用 `REDIS_HOST` / `REDIS_PORT`，默认 `localhost:6379` 时可以不设置。

3. 启动本地 Redis（默认 `localhost:6379`）。Windows 下可直接运行安装目录中的 `redis-server.exe`，或把 Redis 注册为系统服务；用 `redis-cli ping` 确认返回 `PONG`。如果使用非默认地址，先设置 `REDIS_HOST` / `REDIS_PORT`。

4. 启动后端（PowerShell）：

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1
   ```

   也可以用 IDEA 中的后端运行配置。脚本优先使用 PATH 中的 Maven，找不到时回退到本机 IntelliJ IDEA 自带的 Maven；请确保 `JAVA_HOME` 指向 JDK 21（JDK 25 下 Lombok 会编译失败）。

5. 另开一个 PowerShell 窗口启动前端：

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\scripts\start-frontend.ps1
   ```

   然后访问 `http://localhost:90`。该脚本把 `frontend/` 的静态文件复制到本机 Nginx 并按需启动它。

后端退出时在其终端按 Ctrl+C。Nginx 本机实例位于 `nginx/runtime`（不提交到 Git），也可以手动 `nginx.exe -t` 后用 `nginx.exe` 启动、`nginx.exe -s quit` 停止。换机器时需自行安装 Nginx，使用 `nginx/nginx.conf` 并把 `frontend/` 的内容复制到 Nginx 的 `html/` 目录。

## 自动化测试

测试分三类：不需要外部服务的单元测试（Service 逻辑、异常处理器响应内容、JWT 拦截器）、跑在独立 MySQL 测试库上的集成测试，以及连接真实 Redis 的 Lua / 登录限制测试。集成测试对库名有强制校验，不会碰业务库：

- 密码相关：库名必须以 `tlias_pwd_test_` 开头（`TLIAS_PWD_TEST_DB_URL`）。
- 事务、参数校验与登录限制：库名必须以 `tlias_tx_test_` 开头（`ENROLLMENT_TEST_DB_URL`）。
- Redis：应用侧连接使用 `REDIS_HOST` / `REDIS_PORT`（默认 `localhost:6379`）；`EmpPasswordSecurityTest` 与 `LoginLimitIntegrationTest` 通过 `DynamicPropertySource` 把应用连接的 `spring.data.redis.database` 切到 DB 15（`REDIS_TEST_DATABASE` 可覆盖），避免测试写入的失败计数污染开发环境 DB 0 里真实员工的登录状态。`LoginFailLuaTest` 默认连接 `127.0.0.1:6379` 的 DB 15，可用 `REDIS_TEST_HOST` / `REDIS_TEST_PORT` 覆盖；它只读写 `tlias:test:login-fail:*` 下的独立 Key，结束后逐条删除，不会执行 `FLUSHDB`。

准备两个空库（表结构用 `dev-schema.sql` 去掉前两行 `CREATE DATABASE` / `USE` 后导入即可），然后执行：

```powershell
$env:JAVA_HOME = 'E:\java'          # JDK 21
$env:DB_URL = 'jdbc:mysql://localhost:3306/tlias'
$env:DB_USERNAME = 'root'
$env:DB_PASSWORD = '本机数据库密码'
$env:TLIAS_PWD_TEST_DB_URL = 'jdbc:mysql://localhost:3306/tlias_pwd_test_local'
$env:TLIAS_PWD_TEST_DB_USERNAME = 'root'
$env:TLIAS_PWD_TEST_DB_PASSWORD = '本机数据库密码'
$env:ENROLLMENT_TEST_DB_URL = 'jdbc:mysql://localhost:3306/tlias_tx_test_local'
$env:ENROLLMENT_TEST_DB_USERNAME = 'root'
$env:ENROLLMENT_TEST_DB_PASSWORD = '本机数据库密码'
# Redis 使用默认 localhost:6379；非默认地址时再设置 REDIS_HOST / REDIS_PORT

cd tlias-web-management
mvn test
```

`LoginFailLuaTest` 与 `LoginLimitIntegrationTest` 在 Redis 连不上时会通过 JUnit `Assumptions` 跳过；但 `EmpPasswordSecurityTest` 的登录用例依赖真实 Redis（Fail Closed），因此完整跑通 78 项仍需要本机 Redis 正常运行。

当前实际结果（JDK 21，Redis 7.0.15，本次最终验收执行）：

```
Tests run: 78, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

其中 50 项是此前已有的测试，28 项是本次为 Redis 功能新增的测试。

| 测试类 | 用例数 | 覆盖内容 |
| --- | --- | --- |
| `TliasWebManagementApplicationTests` | 1 | Spring 上下文启动 |
| `CourseServiceTest` | 2 | 课程容量、状态校验 |
| `CourseReportServiceTest` | 1 | 容量利用率计算 |
| `EnrollmentQueryServiceTest` | 1 | 学员已报名课程查询 |
| `EnrollmentTransactionTest` | 2 | 报名/退课的异常分支与回滚 |
| `DeptCacheTest` | 10 | 缓存未命中回源与写入、命中不查库、坏 JSON/`null` 重建、读写异常降级、增删改后失效、写库失败不删缓存 |
| `EmpPasswordSecurityTest` | 14 | BCrypt 入库、哈希不重复、登录成功/失败/账号不存在、迁移幂等、改信息不改密码、查询与 JSON 不返回密码 |
| `LoginLimitTest` | 11 | 计数 Key 选取（员工 ID/规范化未知账号）、达到上限拦截、成功清除、Redis 读/写/删除异常 Fail Closed、参数校验、统一失败提示 |
| `LoginFailLuaTest` | 4 | 真实 Redis 并发原子计数、首次设置 TTL、后续不刷新 TTL、过期重置、Key 隔离 |
| `LoginLimitIntegrationTest` | 3 | 真实 MySQL 排序规则下大小写/尾部空格共用计数、未知账号计数、成功登录清除计数 |
| `GlobalExceptionHandlerTest` | 6 | 异常响应不泄露 SQL、表名、类名；各业务异常走专属处理器 |
| `ParameterValidationTest` | 14 | 员工/学员/班级的分页参数与必填项、报名 ID 校验、扣分校验 |
| `StudentEmpIntegrationTest` | 7 | 学员与员工的增改查、工作经历联动 |
| `TokenInterceptorTest` | 2 | JWT 缺失/非法时返回 401 |

## 已知限制

- 没有注册、找回密码和权限管理功能，账号由管理员在员工模块维护。
- 登录失败统一返回“用户名或密码错误”，空用户名/密码单独返回“用户名或密码为空”，不再区分账号是否存在。
- Redis 仅单机、无密码、无连接池；缓存非强一致、账号锁定可被恶意利用、存在检查与密码校验的竞争窗口等限制，见“Redis 缓存与登录失败限制”一节的说明。
- 未配置数据库连接池参数，也未做 IP 限流、分布式限流、性能压测，没有 Docker、云服务器部署和 CI/CD 配置。
- `EnrollmentException` 是受检异常，与其余 `RuntimeException` 业务异常不一致；现有事务方法都显式写了 `rollbackFor = Exception.class`，回滚行为正确，暂未重构。
