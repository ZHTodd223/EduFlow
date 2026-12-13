package org.example;

import org.example.exception.EmployeeException;
import org.example.mapper.EmpExpMapper;
import org.example.mapper.EmpLogMapper;
import org.example.mapper.EmpMapper;
import org.example.pojo.Emp;
import org.example.pojo.LoginInfo;
import org.example.service.impl.EmpServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 登录失败限制的单元测试：Redis 与 BCrypt 用 Mockito 模拟。
 * 重点验证计数 Key 的选取、Fail Closed 行为、统一失败提示和登录成功后的计数清除；
 * “连续失败 5 次”和 TTL 的真实行为由 LoginLimitIntegrationTest / LoginFailLuaTest 覆盖。
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class LoginLimitTest {

    private static final String PREFIX = "tlias:login:fail:";
    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";

    private EmpMapper empMapper;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private BCryptPasswordEncoder passwordEncoder;
    private EmpServiceImpl service;

    @BeforeEach
    void setUp() {
        empMapper = mock(EmpMapper.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        passwordEncoder = mock(BCryptPasswordEncoder.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        service = new EmpServiceImpl();
        ReflectionTestUtils.setField(service, "empMapper", empMapper);
        ReflectionTestUtils.setField(service, "empExpMapper", mock(EmpExpMapper.class));
        ReflectionTestUtils.setField(service, "empLogMapper", mock(EmpLogMapper.class));
        ReflectionTestUtils.setField(service, "passwordEncoder", passwordEncoder);
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
    }

    @Test
    void fiveFailuresBlockFurtherAttempts() {
        Emp stored = emp(7, "Admin");
        when(empMapper.selectByUsername(any())).thenReturn(stored);
        when(valueOps.get(PREFIX + "emp:7")).thenReturn("5");

        EmployeeException ex = assertThrows(EmployeeException.class,
                () -> login("Admin", "Any#Pwd1"));

        assertEquals("登录失败次数过多，请稍后再试", ex.getMessage());
        // 已达上限时不应再校验密码，也不应继续自增
        verifyNoInteractions(passwordEncoder);
        verify(redisTemplate, never()).execute(any(DefaultRedisScript.class), anyList(), any());
    }

    @Test
    void fourthFailureStillAllowsPasswordCheck() {
        Emp stored = emp(7, "Admin");
        when(empMapper.selectByUsername(any())).thenReturn(stored);
        when(valueOps.get(PREFIX + "emp:7")).thenReturn("4");
        when(passwordEncoder.matches("Any#Pwd1", HASH)).thenReturn(false);
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), any())).thenReturn(5L);

        EmployeeException ex = assertThrows(EmployeeException.class,
                () -> login("Admin", "Any#Pwd1"));

        assertEquals("用户名或密码错误", ex.getMessage());
        verify(redisTemplate).execute(any(DefaultRedisScript.class), anyList(), any());
    }

    @Test
    void caseAndTrailingSpaceVariantsUseEmployeeIdKey() {
        // 模拟 MySQL utf8mb4_unicode_ci：大小写不敏感、尾部空格不参与比较
        Emp stored = emp(7, "Admin");
        when(empMapper.selectByUsername(any())).thenReturn(stored);
        when(valueOps.get(anyString())).thenReturn(null);
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), any())).thenReturn(1L);

        loginExpectingFailure("Admin", "Wrong#Pwd1");
        loginExpectingFailure("admin", "Wrong#Pwd1");
        loginExpectingFailure("ADMIN   ", "Wrong#Pwd1");

        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redisTemplate, times(3)).execute(any(DefaultRedisScript.class), keys.capture(), any());
        keys.getAllValues().forEach(key -> assertEquals(List.of(PREFIX + "emp:7"), key));
    }

    @Test
    void unknownAccountUsesTrimmedLowercaseKey() {
        when(empMapper.selectByUsername(any())).thenReturn(null);
        when(valueOps.get(anyString())).thenReturn(null);
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), any())).thenReturn(1L);

        loginExpectingFailure("Ghost ", "Wrong#Pwd1");
        loginExpectingFailure(" ghost", "Wrong#Pwd1");

        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redisTemplate, times(2)).execute(any(DefaultRedisScript.class), keys.capture(), any());
        keys.getAllValues().forEach(key -> assertEquals(List.of(PREFIX + "unknown:ghost"), key));
    }

    @Test
    void successfulLoginClearsFailureCounter() {
        Emp stored = emp(7, "Admin");
        when(empMapper.selectByUsername(any())).thenReturn(stored);
        when(valueOps.get(PREFIX + "emp:7")).thenReturn(null);
        when(passwordEncoder.matches("Good#Pwd1", HASH)).thenReturn(true);
        when(redisTemplate.delete(PREFIX + "emp:7")).thenReturn(true);

        LoginInfo info = login("Admin", "Good#Pwd1");

        assertEquals(7, info.getId());
        assertNotNull(info.getToken());
        assertFalse(info.getToken().isBlank());
        verify(redisTemplate).delete(PREFIX + "emp:7");
        verify(redisTemplate, never()).execute(any(DefaultRedisScript.class), anyList(), any());
    }

    @Test
    void redisReadFailureRejectsLogin() {
        when(empMapper.selectByUsername(any())).thenReturn(emp(7, "Admin"));
        when(valueOps.get(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));

        EmployeeException ex = assertThrows(EmployeeException.class,
                () -> login("Admin", "Good#Pwd1"));

        assertEquals("登录服务暂不可用，请稍后再试", ex.getMessage());
        verifyNoInteractions(passwordEncoder);
    }

    @Test
    void redisWriteFailureRejectsLogin() {
        when(empMapper.selectByUsername(any())).thenReturn(emp(7, "Admin"));
        when(valueOps.get(anyString())).thenReturn(null);
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), any()))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        EmployeeException ex = assertThrows(EmployeeException.class,
                () -> login("Admin", "Wrong#Pwd1"));

        assertEquals("登录服务暂不可用，请稍后再试", ex.getMessage());
    }

    @Test
    void corruptedCounterFailsClosed() {
        when(empMapper.selectByUsername(any())).thenReturn(emp(7, "Admin"));
        when(valueOps.get(anyString())).thenReturn("not-a-number");

        EmployeeException ex = assertThrows(EmployeeException.class,
                () -> login("Admin", "Good#Pwd1"));

        assertEquals("登录服务暂不可用，请稍后再试", ex.getMessage());
    }

    @Test
    void redisClearFailureRejectsLoginAfterPasswordVerified() {
        when(empMapper.selectByUsername(any())).thenReturn(emp(7, "Admin"));
        when(valueOps.get(anyString())).thenReturn(null);
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        when(redisTemplate.delete(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));

        EmployeeException ex = assertThrows(EmployeeException.class,
                () -> login("Admin", "Good#Pwd1"));

        assertEquals("登录服务暂不可用，请稍后再试", ex.getMessage());
    }

    @Test
    void blankCredentialsAreRejectedBeforeAnyLookup() {
        assertEquals("用户名或密码为空", assertThrows(EmployeeException.class,
                () -> service.login(null)).getMessage());
        assertEquals("用户名或密码为空", assertThrows(EmployeeException.class,
                () -> login("   ", "Any#Pwd1")).getMessage());
        assertEquals("用户名或密码为空", assertThrows(EmployeeException.class,
                () -> login("Admin", null)).getMessage());

        verifyNoInteractions(empMapper, redisTemplate);
    }

    @Test
    void unknownAccountAndWrongPasswordShareMessage() {
        when(empMapper.selectByUsername(any())).thenReturn(null);
        when(valueOps.get(anyString())).thenReturn(null);
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), any())).thenReturn(1L);

        assertEquals("用户名或密码错误", assertThrows(EmployeeException.class,
                () -> login("ghost", "Any#Pwd1")).getMessage());

        Emp stored = emp(7, "Admin");
        when(empMapper.selectByUsername(any())).thenReturn(stored);
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertEquals("用户名或密码错误", assertThrows(EmployeeException.class,
                () -> login("Admin", "Wrong#Pwd1")).getMessage());
    }

    private void loginExpectingFailure(String username, String password) {
        EmployeeException ex = assertThrows(EmployeeException.class, () -> login(username, password));
        assertEquals("用户名或密码错误", ex.getMessage());
    }

    private LoginInfo login(String username, String password) {
        Emp request = new Emp();
        request.setUsername(username);
        request.setPassword(password);
        return service.login(request);
    }

    private Emp emp(Integer id, String username) {
        Emp emp = new Emp();
        emp.setId(id);
        emp.setUsername(username);
        emp.setName("测试员工");
        emp.setPassword(HASH);
        return emp;
    }
}
