# Apifox 接口测试文档：报名关联查询与课程运营统计

> 适用后端路径：Spring Boot 服务根地址（默认 `http://localhost:8080`）。前端经 Nginx 访问时通常为 `http://localhost:90/api`，测试时请按实际部署填写变量。
>
> 本次新增 5 个 GET 接口，全部沿用项目现有的 JWT 鉴权：请求头 `token: {{token}}`，直接填写令牌字符串，不需要 `Bearer ` 前缀。
>
> 业务失败时 HTTP 状态码仍为 200，响应体 `code=0`；未携带或携带无效令牌时由拦截器直接返回 HTTP 401。

## 零、公共准备

### 1. 环境变量

| 变量名 | 示例值 | 说明 |
| --- | --- | --- |
| `baseUrl` | `http://localhost:8080` | 后端根地址，末尾不要加 `/` |
| `username`、`password` | 在本地填写 | 开发库测试账号与密码 |
| `token` | 登录接口提取 | JWT 字符串 |
| `courseId` | `101` | 一门存在且已有报名的课程 |
| `emptyCourseId` | `103` | 一门存在但没有报名的课程 |
| `studentId` | `7` | 一名存在且已报名的学员 |
| `missingId` | `9999` | 数据库中不存在的 ID |

### 2. 登录并提取令牌

请求：

```http
POST {{baseUrl}}/login
Content-Type: application/json

{"username":"{{username}}","password":"{{password}}"}
```

在 Apifox 中将“登录”和后续接口放入同一个测试场景，登录步骤添加后置操作“提取变量”：

- 变量名：`token`，变量类型：临时变量
- 提取来源：响应 JSON；JSONPath：`$.data.token`
- 断言：响应 JSON `$.code` 等于 `1`

后续每个接口在 Headers 中配置：`token: {{token}}`。账号密码请按实际开发库填写，不要提交真实凭据到 Git。

### 3. 测试数据建议

以下数据可在独立开发库中准备，避免影响正式数据：

- 课程 101：容量 30、已报名 25、状态 2（停止报名），学员 7 已报名，报名时间 `2026-12-02 10:00:00`。
- 课程 102：容量 30、已报名 15、状态 1（开放报名），学员 7 已报名。
- 课程 103：容量 10、已报名 0、状态 0（草稿），无报名记录。
- 学员 7：姓名“张三”、学号 `2024001001`。
- 课程 104：容量 0（仅用于验证异常数据不出现除零错误；真实库有 `capacity > 0` 约束时跳过该用例）。

---

## 一、查询指定课程的报名学员列表

### 基本信息

- 请求方式：`GET`
- 完整路径：`{{baseUrl}}/courses/{{courseId}}/students`
- 请求头：`token: {{token}}`
- 请求参数：路径参数 `courseId`（number，必填）；无 Query、无 Body

### 预期响应

```json
{
  "code": 1,
  "msg": "success",
  "data": [
    {
      "enrollmentId": 501,
      "studentId": 7,
      "studentName": "张三",
      "studentNo": "2024001001",
      "createTime": "2026-12-02T10:00:00"
    }
  ]
}
```

字段说明：`enrollmentId` 为报名记录 ID；`studentNo` 对应 `student.no`；`createTime` 为报名时间。不返回身份证号、地址、手机号等敏感字段。

### 正常用例

| 用例 | 操作 | 断言 |
| --- | --- | --- |
| 有报名学员 | `GET /courses/101/students` | `$.code=1`；`$.data[0].enrollmentId=501`；`$.data[0].studentName="张三"`；`$.data[0].studentNo="2024001001"`；`$.data[0].id_card` 不存在 |
| 无报名学员 | `GET /courses/103/students` | `$.code=1`；`$.data` 为 `[]` |
| 多条报名记录 | 先用已有报名接口为另一学员报名课程 101，再查询 | `$.data.length=2`；按报名 ID 升序返回 |

### 异常用例

| 用例 | 操作 | 预期结果 |
| --- | --- | --- |
| 课程不存在 | `GET /courses/{{missingId}}/students` | `code=0`，`msg="课程不存在"`，`data=null` |
| 未携带令牌 | 删除 `token` 请求头 | HTTP 401，无 JSON 响应体 |
| 路径参数非数字 | `GET /courses/abc/students` | 参数类型不匹配，返回统一错误响应 `code=0` |
| 敏感字段检查 | 检查响应字段名 | 不出现 `idCard`、`address`、`phone`、`password` |

---

## 二、查询指定学员已报名的课程列表

### 基本信息

- 请求方式：`GET`
- 完整路径：`{{baseUrl}}/students/{{studentId}}/courses`
- 请求头：`token: {{token}}`
- 请求参数：路径参数 `studentId`（number，必填）；无 Query、无 Body

### 预期响应

```json
{
  "code": 1,
  "msg": "success",
  "data": [
    {
      "enrollmentId": 501,
      "courseId": 101,
      "courseName": "Java Web 实战",
      "teacherId": 2,
      "capacity": 30,
      "enrolledCount": 25,
      "status": 2,
      "createTime": "2026-12-02T10:00:00"
    }
  ]
}
```

`status`：0 草稿、1 开放报名、2 停止报名。已停止报名的课程仍会正常返回。

### 正常用例

| 用例 | 操作 | 断言 |
| --- | --- | --- |
| 已报名多门课程 | `GET /students/7/courses` | `$.code=1`；`$.data.length=2` |
| 停止报名的课程可见 | 检查课程 101 的结果 | `$.data[?(@.courseId==101)].status=2`，且记录存在 |
| 只返回报名课程 | 对比学员未报名的课程 | 未报名课程不在 `data` 中 |
| 无报名课程 | 对一个存在但未报名的学员查询 | `$.code=1`，`$.data=[]` |
| 查询不产生副作用 | 查询后调用课程详情核对报名人数 | `enrolledCount` 与查询前一致 |

### 异常用例

| 用例 | 操作 | 预期结果 |
| --- | --- | --- |
| 学员不存在 | `GET /students/{{missingId}}/courses` | `code=0`，`msg="学员不存在"`，`data=null` |
| 未携带令牌 | 删除 `token` 请求头 | HTTP 401 |
| 路径参数非数字 | `GET /students/abc/courses` | 统一错误响应 `code=0` |

---

## 三、课程报名人数统计

### 基本信息

- 请求方式：`GET`
- 完整路径：`{{baseUrl}}/report/courseEnrollmentData`
- 请求头：`token: {{token}}`
- 请求参数：无

### 预期响应

```json
{
  "code": 1,
  "msg": "success",
  "data": [
    {"courseId": 101, "courseName": "Java Web 实战", "enrolledCount": 25},
    {"courseId": 102, "courseName": "Python 开发基础", "enrolledCount": 15},
    {"courseId": 103, "courseName": "空课程", "enrolledCount": 0}
  ]
}
```

### 正常用例

| 用例 | 操作 | 断言 |
| --- | --- | --- |
| 全量统计 | `GET /report/courseEnrollmentData` | `$.code=1`；返回条数等于课程总数；无报名课程 `enrolledCount=0` |
| 与报名查询一致 | 对课程 101 同时调用本接口和 `/courses/101/students` | 本接口 `enrolledCount` 与学员列表长度一致 |
| 空课程 | 检查课程 103 | `enrolledCount=0`，该项仍存在 |

### 异常用例

| 用例 | 操作 | 预期结果 |
| --- | --- | --- |
| 未携带令牌 | 删除 `token` 请求头 | HTTP 401 |
| 附带无关 Query 参数 | `?status=9` | 参数被忽略，正常返回统计结果 |

---

## 四、课程容量利用率统计

### 基本信息

- 请求方式：`GET`
- 完整路径：`{{baseUrl}}/report/courseCapacityData`
- 请求头：`token: {{token}}`
- 请求参数：无

### 预期响应

```json
{
  "code": 1,
  "msg": "success",
  "data": [
    {
      "courseId": 101,
      "courseName": "Java Web 实战",
      "capacity": 30,
      "enrolledCount": 25,
      "remainingCount": 5,
      "utilizationRate": 83.33
    }
  ]
}
```

计算规则：`remainingCount = capacity - enrolledCount`；`utilizationRate = enrolledCount / capacity × 100`，保留两位小数；`capacity=0` 时返回 `0.0` 且不报错。

### 正常用例

| 用例 | 操作 | 断言 |
| --- | --- | --- |
| 常规计算 | 检查课程 101 | `remainingCount=5`；`utilizationRate=83.33` |
| 整除场景 | 检查课程 102 | `utilizationRate=50.0` |
| 零报名课程 | 检查课程 103 | `remainingCount=10`；`utilizationRate=0.0` |
| 数据类型 | 断言字段类型 | `utilizationRate` 为 number，不是字符串 |
| 小数精度 | 构造 1/3 数据（如容量 3、报名 1） | `utilizationRate=33.33` |

### 异常用例

| 用例 | 操作 | 预期结果 |
| --- | --- | --- |
| 容量为 0 | 使用容量为 0 的异常数据课程 | `utilizationRate=0.0`，接口不报错、不出现除零异常 |
| 未携带令牌 | 删除 `token` 请求头 | HTTP 401 |

---

## 五、热门课程排行榜

### 基本信息

- 请求方式：`GET`
- 完整路径：`{{baseUrl}}/report/popularCourses?limit=5`
- 请求头：`token: {{token}}`
- 请求参数：

| 参数名 | 类型 | 是否必须 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `limit` | number | 否 | `5` | 返回课程数量，允许范围 1～100 |

### 预期响应

```json
{
  "code": 1,
  "msg": "success",
  "data": [
    {"courseId": 101, "courseName": "Java Web 实战", "enrolledCount": 25},
    {"courseId": 102, "courseName": "Python 开发基础", "enrolledCount": 15}
  ]
}
```

排序规则：先按 `enrolledCount` 降序；人数相同时按 `courseId` 升序。`LIMIT` 使用 MyBatis 参数绑定，不拼接 SQL 字符串。

### 正常用例

| 用例 | 操作 | 断言 |
| --- | --- | --- |
| 指定数量 | `GET /report/popularCourses?limit=2` | `$.code=1`；`$.data.length=2`；第一条 `courseId=101` |
| 默认数量 | `GET /report/popularCourses` | 不传 `limit` 时最多返回 5 条 |
| 边界值 1 | `?limit=1` | 只返回报名人数最多的一门课程 |
| 边界值 100 | `?limit=100` | 正常返回，不超过课程总数 |
| 并列排序 | 构造两门报名人数相同的课程 | 课程 ID 小的排在前面 |

### 异常用例

| 用例 | 操作 | 预期结果 |
| --- | --- | --- |
| limit 为 0 | `?limit=0` | `code=0`，`msg="limit 必须在1到100之间"` |
| limit 为负数 | `?limit=-1` | 同上 |
| limit 超过 100 | `?limit=101` | 同上 |
| limit 非数字 | `?limit=abc` | 参数类型不匹配，返回统一错误响应 `code=0` |
| SQL 注入尝试 | `?limit=1%3BDROP+TABLE+course` | 参数绑定不会执行额外 SQL；接口返回参数错误；随后课程列表仍可查询 |
| 未携带令牌 | 删除 `token` 请求头 | HTTP 401 |

---

## 六、回归检查建议

新增接口只增加了查询方法，未改动报名、退课和课程状态核心逻辑。建议在 Apifox 中额外运行已有的课程管理用例，确认以下接口仍正常：

| 接口 | 方式 | 检查点 |
| --- | --- | --- |
| `/courses/{id}` | GET | 课程详情正常返回，新增的 `/{courseId}/students` 不影响原路径匹配 |
| `/courses?page=1&pageSize=10` | GET | 分页正常 |
| `/enrollments` | POST | 报名成功、重复报名失败、人数上限校验正常 |
| `/enrollments/{id}` | DELETE | 退课成功、人数回退、重复退课失败 |
| `/courses/{id}/status` | PATCH | 状态变更正常，停止报名后关联查询仍展示该课程 |

> 以上测试用例为文档说明。实际执行结果取决于当前数据库数据和后端是否启动；本次开发已在本地完成编译、单元测试、SQL 执行与真实 HTTP 响应验证，详细结论见交付说明。
