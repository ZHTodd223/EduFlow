package org.example;

import org.example.exception.EmployeeException;
import org.example.pojo.Emp;
import org.example.pojo.LoginInfo;
import org.example.service.EmpService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 真实 MySQL + 真实 Redis 的登录限制集成测试。
 *
 * 数据库复用 ENROLLMENT_TEST_DB_URL 指向的独立测试库（库名必须以 tlias_tx_test_ 开头），
 * Redis 只读写本用例员工 ID 对应的 tlias:login:fail:* Key，结束后逐条删除，不清空整个 Redis。
 * Redis 不可用时跳过，避免在没装 Redis 的机器上产生误报。
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "ENROLLMENT_TEST_DB_URL", matches = ".+")
class LoginLimitIntegrationTest {

    private static final String FAIL_KEY_PREFIX = "tlias:login:fail:";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = System.getenv("ENROLLMENT_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:mysql://[^/?#]+/tlias_tx_test_[a-zA-Z0-9_]+(\\?.*)?")) {
            throw new IllegalArgumentException("Use a dedicated tlias_tx_test_* schema");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("ENROLLMENT_TEST_DB_USERNAME", "root"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("ENROLLMENT_TEST_DB_PASSWORD", ""));
        // 用独立的 Redis 库，避免与开发环境的 DB 0 撞到员工 ID 相同的计数 Key
        registry.add("spring.data.redis.database",
                () -> System.getenv().getOrDefault("REDIS_TEST_DATABASE", "15"));
    }

    @Autowired
    private EmpService empService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private String marker;
    private final List<String> usernames = new ArrayList<>();
    private final List<String> redisKeys = new ArrayList<>();

    @BeforeEach
    void setUp() {
        marker = UUID.randomUUID().toString();
        assumeTrue(redisAvailable(), "本机 Redis 不可用，跳过登录限制集成测试");
    }

    @AfterEach
    void cleanup() {
        for (String username : usernames) {
            jdbc.update("delete from emp_expr where emp_id in (select id from emp where username = ?)", username);
            jdbc.update("delete from emp_log where info like ?", "%" + username + "%");
            jdbc.update("delete from emp where username = ?", username);
        }
        redisKeys.forEach(redisTemplate::delete);
    }

    @Test
    void mysqlRecognizedVariantsShareOneCounterKey() {
        Emp emp = createEmployee("CaseUser");
        String key = FAIL_KEY_PREFIX + "emp:" + emp.getId();
        redisKeys.add(key);

        String username = emp.getUsername();
        // utf8mb4_unicode_ci：大小写不敏感，且 VARCHAR 比较忽略尾部空格，这 5 种写法在 MySQL 里是同一个账号
        List<String> variants = List.of(
                username,
                username.toLowerCase(Locale.ROOT),
                username.toUpperCase(Locale.ROOT),
                username + "   ",
                username.toUpperCase(Locale.ROOT) + " "
        );

        for (String variant : variants) {
            assertEquals("用户名或密码错误",
                    assertThrows(EmployeeException.class, () -> login(variant, "Wrong#Pwd1")).getMessage());
        }

        assertEquals("登录失败次数过多，请稍后再试",
                assertThrows(EmployeeException.class, () -> login(username, "Limit#Pwd1")).getMessage());
    }

    @Test
    void unknownAccountIsCountedUnderOneNormalizedKey() {
        String ghost = marker + "_Ghost";
        redisKeys.add(FAIL_KEY_PREFIX + "unknown:" + ghost.toLowerCase(Locale.ROOT));

        List<String> variants = List.of(
                ghost,
                ghost.toLowerCase(Locale.ROOT),
                ghost.toUpperCase(Locale.ROOT),
                ghost + "  ",
                ghost.toUpperCase(Locale.ROOT) + " "
        );
        for (String variant : variants) {
            assertEquals("用户名或密码错误",
                    assertThrows(EmployeeException.class, () -> login(variant, "Wrong#Pwd1")).getMessage());
        }

        assertEquals("登录失败次数过多，请稍后再试",
                assertThrows(EmployeeException.class, () -> login(ghost, "Wrong#Pwd1")).getMessage());
    }

    @Test
    void successfulLoginClearsCounterAndAllowsNextAttempt() {
        Emp emp = createEmployee("ClearUser");
        String key = FAIL_KEY_PREFIX + "emp:" + emp.getId();
        redisKeys.add(key);

        for (int i = 0; i < 4; i++) {
            assertEquals("用户名或密码错误",
                    assertThrows(EmployeeException.class,
                            () -> login(emp.getUsername(), "Wrong#Pwd1")).getMessage());
        }
        assertNotNull(redisTemplate.opsForValue().get(key), "4 次失败后计数 Key 应存在");

        LoginInfo info = login(emp.getUsername(), "Limit#Pwd1");
        assertNotNull(info.getToken(), "正确密码应签发 JWT");
        assertNull(redisTemplate.opsForValue().get(key), "登录成功后应清除失败计数");

        assertEquals("用户名或密码错误",
                assertThrows(EmployeeException.class,
                        () -> login(emp.getUsername(), "Wrong#Pwd1")).getMessage(),
                "计数清除后应重新允许尝试，而不是继续锁定");
    }

    private Emp createEmployee(String suffix) {
        String username = marker + "_" + suffix;
        usernames.add(username);

        Emp emp = new Emp();
        emp.setUsername(username);
        emp.setName("登录限制测试");
        emp.setGender(1);
        emp.setJob(2);
        emp.setExprList(List.of());
        emp.setPassword("Limit#Pwd1");
        empService.save(emp);
        return emp;
    }

    private LoginInfo login(String username, String password) {
        Emp request = new Emp();
        request.setUsername(username);
        request.setPassword(password);
        return empService.login(request);
    }

    private boolean redisAvailable() {
        try {
            redisTemplate.opsForValue().get("tlias:test:connectivity");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
