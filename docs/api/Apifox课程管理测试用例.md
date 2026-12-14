# 课程管理 Apifox 测试用例

准备：`{{baseUrl}}` 指向后端地址，登录获取 JWT 并设置请求头 `token: {{token}}`；JSON 请求设置 `Content-Type: application/json`。以下 ID 替换为实际数据。成功检查 `code=1`、`msg=success`；异常检查 `code=0` 和明确错误信息。

## 1. 新增课程

`POST {{baseUrl}}/courses`

```json
{"name":" Java Web 实战 ","description":"Spring Boot 与 MyBatis 实战","teacherId":2,"capacity":30}
```

正常：检查返回 `data.id`；查询详情验证名称已去除首尾空格，状态和报名人数为 0。description、teacherId 可为空。尝试额外传入 status、enrolledCount，确认仍初始化为 0。

异常：名称为空、全空格或去空格后超过 100 字符；描述超过 500 字符；容量为空、0、10001；讲师不存在。

## 2. 课程详情

`GET {{baseUrl}}/courses/{{courseId}}`

正常：检查 id、name、description、teacherId、capacity、enrolledCount、status；不返回时间和讲师姓名。异常：使用不存在的 ID，返回课程不存在。

## 3. 条件分页

`GET {{baseUrl}}/courses?name=Java&status=1&teacherId=2&page=1&pageSize=10`

正常：分别测试单条件、多个条件和无条件；核对名称模糊匹配、状态和讲师精确匹配。检查默认页码 1、每页 10 条；验证 pageSize=100。无匹配时检查 total=0、rows=[]，超出末页时 rows=[]。

异常：page=0、pageSize=0、pageSize=101、status=-1 或 3。

## 4. 修改课程

`PUT {{baseUrl}}/courses/{{courseId}}`

```json
{"name":"Java 后端工程实践","description":"升级版课程","teacherId":2,"capacity":40}
```

正常：查询详情核对变更；将 description 和 teacherId 设为 null；容量等于已报名人数应成功。额外传入 status、enrolledCount、createTime，验证这些字段未被修改。

异常：课程不存在、名称为空或去空格后超过 100 字符、描述超过 500 字符、讲师不存在、容量为空或非正数、容量小于已报名人数。

## 5. 删除课程

`DELETE {{baseUrl}}/courses/{{courseId}}`

正常：删除无报名记录的课程，再查询确认不存在。异常：删除不存在的课程或有报名记录的课程，应返回失败，保留课程和报名记录。并发新增报名记录时应由数据库外键阻止删除，响应不暴露数据库异常。

## 6. 修改状态

`PATCH {{baseUrl}}/courses/{{courseId}}/status`

```json
{"status":1}
```

正常：依次设置 0、1、2 及重复设置相同状态，查询详情确认状态正确且其他业务字段不变。异常：课程不存在、status 缺失、null、-1 或 3。

以上为手工测试用例，需准备实际数据库执行。后续开发选课时应另行验证只有状态为 1 的课程允许报名。
