# EduFlow · 教务与课程管理平台

EduFlow 面向培训机构的教务管理场景，支持班级与学员管理、课程发布、报名、退课和统计。后端使用 Spring Boot 与 MyBatis，前端使用 Vue 3 与 Element Plus。

项目的核心问题是**如何在多人报名时控制课程容量，并让课程人数与报名明细保持一致**。报名和退课由 Spring 事务协调，MySQL 条件更新控制名额，联合唯一索引约束同一学员的重复报名。

## 技术栈

| 层次 | 技术 |
| --- | --- |
| 后端 | Java 21、Maven、Spring Boot 3.3.7、Spring AOP、Spring 事务 |
| 数据访问 | MySQL 8、MyBatis Starter 3.0.4、PageHelper 2.1.0 |
| 缓存与登录限制 | Redis 7、Spring Data Redis、Lua |
| 身份认证 | JWT（jjwt 0.11.5）、BCrypt（spring-security-crypto） |
| 前端与部署 | Vue 3、JavaScript、Vite、Vue Router、Element Plus、Axios、Nginx |
| 文件存储 | 阿里云 OSS SDK 3.18.4 |
| 测试 | JUnit 5、Mockito、Spring Boot Test、MyBatis Test、Apifox |

## 系统展示

| 教务概览 | 报名与退课 | 课程统计 |
| --- | --- | --- |
| [![教务概览与热门课程](docs/screenshots/index.png)](docs/screenshots/index.png) | [![课程学员名单与学员已报课程](docs/screenshots/enrollment.png)](docs/screenshots/enrollment.png) | [![报名人数、热门排行与容量利用率](docs/screenshots/courseReport.png)](docs/screenshots/courseReport.png) |

更多页面：[登录](docs/screenshots/login.png) · [员工统计](docs/screenshots/empReport.png) · [学员统计](docs/screenshots/stuReport.png)

## 核心业务功能

| 模块 | 功能 |
| --- | --- |
| 课程管理 | 创建草稿、关联讲师、设置容量、开放或停止报名，按名称、状态和讲师筛选 |
| 报名管理 | 选择课程和学员进行报名，按课程查看学员或按学员查看课程，通过报名记录退课 |
| 教务管理 | 班级与学员的条件查询、分页和资料维护，学员违纪扣分 |
| 组织管理 | 部门、员工和工作经历维护，员工头像上传 |
| 数据统计 | 课程报名人数、容量利用率、热门课程排行，员工岗位与性别分布、班级人数与学员学历分布 |
| 登录与日志 | 登录认证、失败次数限制、操作日志记录与分页查询 |

## 系统架构

```mermaid
flowchart LR
    UI[Vue 3] -->|/api| N[Nginx 或 Vite 开发代理]
    N --> Web[Spring MVC]
    Web --> C[Controller]
    C --> S[Service]
    S --> M[MyBatis Mapper]
    M --> DB[(MySQL)]
    S --> R[(Redis)]
    C --> OSS[阿里云 OSS]
    C -.-> A[AOP 操作日志]
    A --> M
```

代理去掉 `/api` 前缀后将请求转发到后端。客户端通过 `POST /login` 登录，后续业务请求在 `token` 请求头携带 JWT。业务响应统一使用 `code`、`msg`、`data`，未通过身份校验时返回 HTTP 401。

## 核心技术亮点

### 报名与退课的一致性

假设一门课只剩一个名额，两个请求都可能在查询时看到余量。在[课程 Mapper](tlias-web-management/src/main/java/org/example/mapper/CourseMapper.java) 中，报名操作将容量判断放进更新语句，只有课程开放且仍有名额时才增加人数。

```sql
UPDATE course
SET enrolled_count = enrolled_count + 1
WHERE id = #{courseId}
  AND status = 1
  AND enrolled_count < capacity;
```

- **报名**：更新命中一行后才插入报名记录。[建表脚本](database/dev-schema.sql) 中的联合唯一索引 `(course_id, student_id)` 限制重复报名。若插入失败，事务回滚人数变更。
- **退课**：按报名记录 ID 定位课程，在人数大于零时减一，再删除对应记录。任一步影响行数异常都会触发回滚。
- **事务边界**：[报名服务](tlias-web-management/src/main/java/org/example/service/impl/EnrollmentServiceImpl.java) 的两个写操作均使用 `@Transactional(rollbackFor = Exception.class)`，覆盖受检业务异常。调整课程容量时，更新条件还要求新容量不低于当前报名人数。

### Redis 缓存与登录失败限制

[部门列表](tlias-web-management/src/main/java/org/example/service/impl/DeptServiceImpl.java) 采用 Cache Aside。读请求先查 Redis，未命中时查询 MySQL 并缓存 30 分钟。部门变更后删除缓存。Redis 读取失败时回源数据库，删除失败时旧值可能保留至过期。

[登录服务](tlias-web-management/src/main/java/org/example/service/impl/EmpServiceImpl.java) 对已存在的账号按员工 ID 计数。[Lua 脚本](tlias-web-management/src/main/resources/lua/login_fail.lua) 原子执行自增和首次设置 600 秒有效期，后续失败不延长窗口。累计失败 5 次后限制后续登录，成功登录清除计数。Redis 不可用时拒绝登录。

### 身份认证与操作追踪

新增员工时使用 BCrypt 哈希密码，登录时校验哈希并签发 JWT。[拦截器](tlias-web-management/src/main/java/org/example/interceptor/TokenInterceptor.java) 校验签名后将员工 ID 写入 `ThreadLocal`，请求结束时清理。[日志切面](tlias-web-management/src/main/java/org/example/aop/OperationLogAspect.java) 通过 `@Log` 和环绕通知获取操作人、方法、参数、返回值或异常及耗时，写入操作日志表。

## 目录结构

```text
├── tlias-web-management/   Java 后端、Mapper XML、Lua 脚本和自动化测试
├── frontend-src/           Vue 源码、Vite 配置和依赖锁文件
├── frontend/               Nginx 部署脚本读取的静态文件
├── database/               建表脚本和示例数据
├── nginx/                  Nginx 配置示例
├── scripts/                Windows 启动脚本
├── docs/
│   ├── screenshots/        运行截图
│   ├── api/                Apifox 测试说明、用例和 Postman 集合
│   └── development/        环境配置、测试记录和历史开发清单
└── README.md
```

## 快速启动

准备 JDK 21、Maven、MySQL 8 和 Redis 7，配置 `JAVA_HOME` 和 Maven 的 `PATH`。以下命令从仓库根目录的 PowerShell 执行。

1. 首次创建开发库时导入 [dev-schema.sql](database/dev-schema.sql)，可选导入 [dev-sample-data.sql](database/dev-sample-data.sql)。已有库请勿重复初始化。
2. 将 [.env.example](.env.example) 复制为 `.env.local.ps1`，填写数据库连接信息和 `DB_PASSWORD`，确认 Redis 可达。上传头像另需配置 OSS。
3. 运行后端脚本，默认端口为 `8080`。

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1
```

**使用现成页面**。将 Windows 版 Nginx 解压到 `nginx/runtime/`，首次安装时将 [nginx.conf](nginx/nginx.conf) 复制到 `nginx/runtime/conf/nginx.conf`。另开终端执行以下命令，访问 [http://localhost:90](http://localhost:90)。

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start-frontend.ps1
```

**开发前端**。安装 Node.js 和 npm 后，另开终端运行以下命令，访问 Vite 输出的地址。

```powershell
Set-Location frontend-src
npm ci
npm run dev
```

在 `frontend-src/` 执行 `npm run build` 会生成 `dist/`。将构建文件同步到根目录的 `frontend/` 后重新运行部署脚本。详细步骤见[运行与测试指南](docs/development/setup-and-testing.md#前端开发与部署)。

## 测试与验证

- 后端测试覆盖课程校验、报名回滚、缓存、密码安全、登录限制和 JWT 拦截器等。运行 `mvn clean test` 前请配置独立测试库及 Redis，环境不满足时部分用例会跳过。[测试条件与历史记录](docs/development/setup-and-testing.md#测试配置与记录) · [技术限制](docs/development/setup-and-testing.md#技术限制)
- 本地通过 Nginx 和真实后端验证了登录、分页、主要管理页面的增删改查、违纪扣分、报名与退课、双向名单查询及统计展示。头像上传未做真实 OSS 验证，未开展并发压测。
- 接口示例与测试场景见 [Apifox 测试资料](docs/api/)，包括登录提取令牌、课程管理、报名关联查询与运营统计。

---

基于 Tlias 教学项目学习与开发。仓库当前未提供 LICENSE 文件，第三方依赖和原始素材遵循各自许可。
