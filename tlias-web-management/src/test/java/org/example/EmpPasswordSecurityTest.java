package org.example;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.exception.EmployeeException;
import org.example.pojo.Emp;
import org.example.pojo.EmpQueryParam;
import org.example.pojo.LoginInfo;
import org.example.pojo.PageResult;
import org.example.service.EmpService;
import org.example.tool.EmpPasswordMigration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BCrypt 密码安全改造的集成测试。
 *
 * 必须指向独立测试库：环境变量 TLIAS_PWD_TEST_DB_URL，
 * 且库名必须以 tlias_pwd_test_ 开头，避免误用到业务库。
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "TLIAS_PWD_TEST_DB_URL", matches = ".+")
class EmpPasswordSecurityTest {

    private static final Pattern BCRYPT = Pattern.compile("^\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}$");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = System.getenv("TLIAS_PWD_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:mysql://[^/?#]+/tlias_pwd_test_[a-zA-Z0-9_]+(\\?.*)?")) {
            throw new IllegalArgumentException("Use a dedicated tlias_pwd_test_* schema");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("TLIAS_PWD_TEST_DB_USERNAME", "root"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("TLIAS_PWD_TEST_DB_PASSWORD", ""));
        // 登录用例会真实读写 Redis 计数 Key，切到独立测试库（默认 DB 15），
        // 否则失败计数会写进开发环境的 DB 0，污染真实员工的登录状态
        registry.add("spring.data.redis.database",
                () -> System.getenv().getOrDefault("REDIS_TEST_DATABASE", "15"));
    }

    @Autowired
    private EmpService empService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private BCryptPasswordEncoder passwordEncoder;
    @Autowired
    private ObjectMapper objectMapper;

    private String marker;
    private final List<String> backupTables = new ArrayList<>();

    @BeforeEach
    void setUp() {
        marker = UUID.randomUUID().toString();
    }

    @AfterEach
    void cleanup() {
        jdbc.update("delete from emp_expr where emp_id in (select id from emp where username like ?)", marker + "%");
        jdbc.update("delete from emp where username like ?", marker + "%");
        jdbc.update("delete from emp_log where info like ?", "%" + marker + "%");
        backupTables.forEach(table -> jdbc.execute("DROP TABLE IF EXISTS " + table));
        backupTables.clear();
    }

    @Test
    void saveStoresBcryptHashInsteadOfPlainText() {
        Emp emp = newEmp("save");
        emp.setPassword("Init#2026");

        empService.save(emp);

        String stored = rawPassword(emp.getId());
        assertNotNull(stored);
        assertNotEquals("Init#2026", stored, "库里不能保存明文密码");
        assertTrue(BCRYPT.matcher(stored).matches(), "库里必须是 BCrypt 格式");
        assertTrue(passwordEncoder.matches("Init#2026", stored), "哈希必须能校验回原密码");
    }

    @Test
    void samePasswordProducesDifferentHashes() {
        Emp first = newEmp("same1");
        first.setPassword("Same#Pwd1");
        Emp second = newEmp("same2");
        second.setPassword("Same#Pwd1");

        empService.save(first);
        empService.save(second);

        assertNotEquals(rawPassword(first.getId()), rawPassword(second.getId()),
                "相同明文因随机盐不同，哈希必须不同");
    }

    @Test
    void correctPasswordCanLogin() {
        Emp emp = newEmp("ok");
        emp.setPassword("Good#Pwd1");
        empService.save(emp);

        LoginInfo info = login(emp.getUsername(), "Good#Pwd1");

        assertNotNull(info);
        assertEquals(emp.getUsername(), info.getUsername());
        assertNotNull(info.getToken());
    }

    @Test
    void wrongPasswordCannotLogin() {
        Emp emp = newEmp("bad");
        emp.setPassword("Good#Pwd1");
        empService.save(emp);

        assertThrows(EmployeeException.class, () -> login(emp.getUsername(), "Wrong#Pwd"));
    }

    @Test
    void unknownUsernameCannotLogin() {
        assertThrows(EmployeeException.class, () -> login(marker + "_ghost", "Any#Pwd1"));
    }

    @Test
    void migratedPlainTextStillLogsIn() throws SQLException {
        String username = marker + "_legacy";
        insertPlainEmployee(username, "Legacy#Pwd1");
        int id = employeeId(username);
        assertFalse(BCRYPT.matcher(rawPassword(id)).matches(), "前置条件：库中是明文");

        EmpPasswordMigration.Report report = runMigration(true);
        rememberBackup(report);

        assertTrue(report.plain >= 1, "应至少迁移本用例插入的明文");
        assertTrue(BCRYPT.matcher(rawPassword(id)).matches(), "迁移后应为 BCrypt");
        assertNotNull(login(username, "Legacy#Pwd1"), "迁移后仍应能用原密码登录");
    }

    @Test
    void repeatedMigrationKeepsHashesStable() throws SQLException {
        String username = marker + "_twice";
        insertPlainEmployee(username, "Twice#Pwd1");
        int id = employeeId(username);

        rememberBackup(runMigration(true));
        String firstHash = rawPassword(id);

        EmpPasswordMigration.Report second = runMigration(true);

        assertEquals(0, second.plain, "第二次执行不应再发现明文");
        assertEquals(0, second.updated, "第二次执行不应更新任何行");
        assertNull(second.backupTable, "没有需要迁移的数据时不应创建备份表");
        assertEquals(firstHash, rawPassword(id), "已哈希密码不得被二次哈希");
        assertNotNull(login(username, "Twice#Pwd1"));
    }

    @Test
    void updateNormalInfoKeepsPassword() {
        Emp emp = newEmp("upd");
        emp.setPassword("Keep#Pwd1");
        empService.save(emp);
        String before = rawPassword(emp.getId());

        Emp update = new Emp();
        update.setId(emp.getId());
        update.setName("改名后");
        update.setExprList(List.of());
        empService.update(update);

        assertEquals(before, rawPassword(emp.getId()), "修改普通信息不得覆盖密码");
        assertEquals("改名后", jdbc.queryForObject("select name from emp where id = ?", String.class, emp.getId()));
        assertNotNull(login(emp.getUsername(), "Keep#Pwd1"));
    }

    @Test
    void clientSuppliedPasswordCannotOverwriteStoredPassword() {
        Emp emp = newEmp("force");
        emp.setPassword("Orig#Pwd1");
        empService.save(emp);
        String before = rawPassword(emp.getId());

        // 模拟客户端在 PUT /emps 里主动塞一个 password 字段
        Emp update = new Emp();
        update.setId(emp.getId());
        update.setName("改名后");
        update.setPassword("Client#Pwd9");
        update.setExprList(List.of());
        empService.update(update);

        assertEquals(before, rawPassword(emp.getId()), "普通信息修改不得覆盖已有密码");
        assertThrows(EmployeeException.class, () -> login(emp.getUsername(), "Client#Pwd9"),
                "客户端传入的密码不得生效");
        assertNotNull(login(emp.getUsername(), "Orig#Pwd1"), "原密码必须仍然有效");
    }

    @Test
    void updateWithoutExprListDoesNotFail() {
        Emp emp = newEmp("noexpr");
        emp.setPassword("NoExpr#Pwd1");
        empService.save(emp);

        Emp update = new Emp();
        update.setId(emp.getId());
        update.setName("只改基本信息");
        // 刻意不设置 exprList，模拟前端只提交基本信息的请求
        empService.update(update);

        assertEquals("只改基本信息",
                jdbc.queryForObject("select name from emp where id = ?", String.class, emp.getId()));
        assertEquals(0, count("select count(*) from emp_expr where emp_id = ?", emp.getId()));
        assertNotNull(login(emp.getUsername(), "NoExpr#Pwd1"), "未传工作经历不应影响密码");
    }

    @Test
    void queriesDoNotReturnPassword() {
        Emp emp = newEmp("query");
        emp.setPassword("Query#Pwd1");
        empService.save(emp);

        assertNull(empService.getInfo(emp.getId()).getPassword(), "员工详情不得返回密码");

        EmpQueryParam param = new EmpQueryParam();
        param.setName(emp.getName());
        PageResult<Emp> page = empService.list(param);
        assertFalse(page.getRows().isEmpty());
        assertTrue(page.getRows().stream().allMatch(row -> row.getPassword() == null), "分页列表不得返回密码");

        List<Emp> all = empService.listAll();
        assertFalse(all.isEmpty());
        assertTrue(all.stream().allMatch(row -> row.getPassword() == null), "列表查询不得返回密码");
    }

    @Test
    void passwordIsNotSerializedInJson() throws Exception {
        Emp emp = new Emp();
        emp.setId(1);
        emp.setUsername("json_user");
        emp.setPassword("$2a$10$abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG");

        String json = objectMapper.writeValueAsString(emp);

        assertFalse(json.contains("password"), "JSON 响应不得包含 password 字段");
        assertFalse(json.contains("$2a$"), "JSON 响应不得包含密码哈希");
    }

    @Test
    void empToStringDoesNotExposePassword() {
        Emp emp = new Emp();
        emp.setUsername("tostring_user");
        emp.setPassword("$2a$10$abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG");

        // Lombok @Data 生成的 toString 被日志和操作日志共同使用
        String text = emp.toString();

        assertTrue(text.contains("tostring_user"));
        assertFalse(text.contains("$2a$"), "toString 不得包含密码哈希");
        assertFalse(text.contains("password"), "toString 不得包含 password 字段");
    }

    @Test
    void passwordIsStillDeserializedFromRequest() throws Exception {
        Emp emp = objectMapper.readValue("{\"username\":\"json_user\",\"password\":\"Plain#1\"}", Emp.class);

        assertEquals("Plain#1", emp.getPassword(), "登录和新增员工仍必须能接收前端传入的密码");
    }

    private Emp newEmp(String suffix) {
        Emp emp = new Emp();
        emp.setUsername(marker + "_" + suffix);
        emp.setName("测试员工" + suffix);
        emp.setGender(1);
        emp.setJob(2);
        emp.setExprList(List.of());
        return emp;
    }

    private LoginInfo login(String username, String password) {
        Emp request = new Emp();
        request.setUsername(username);
        request.setPassword(password);
        return empService.login(request);
    }

    private void insertPlainEmployee(String username, String password) {
        jdbc.update("insert into emp(username, password, name, create_time, update_time) values (?,?,?,now(),now())",
                username, password, "历史员工");
    }

    private int employeeId(String username) {
        return jdbc.queryForObject("select id from emp where username = ?", Integer.class, username);
    }

    private String rawPassword(int id) {
        return jdbc.queryForObject("select password from emp where id = ?", String.class, id);
    }

    private int count(String sql, Object value) {
        return jdbc.queryForObject(sql, Integer.class, value);
    }

    private EmpPasswordMigration.Report runMigration(boolean execute) throws SQLException {
        try (Connection conn = dataSource.getConnection()) {
            return EmpPasswordMigration.migrate(conn, execute);
        }
    }

    private void rememberBackup(EmpPasswordMigration.Report report) {
        if (report.backupTable != null) {
            backupTables.add(report.backupTable);
        }
    }
}
