package org.example;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.example.exception.DeletionNotAllowedException;
import org.example.mapper.DeptMapper;
import org.example.pojo.Dept;
import org.example.service.impl.DeptServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 部门列表 Cache Aside 的单元测试：Redis 用 Mockito 模拟，不依赖真实 Redis。
 * 覆盖未命中回源、命中不查库、坏 JSON 重建、读写异常降级以及增删改后的缓存失效。
 */
class DeptCacheTest {

    private static final String CACHE_KEY = "tlias:dept:list";

    private DeptMapper deptMapper;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;
    private DeptServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        deptMapper = mock(DeptMapper.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new DeptServiceImpl();
        ReflectionTestUtils.setField(service, "deptmapper", deptMapper);
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(service, "objectMapper", objectMapper);
    }

    @Test
    void cacheMissQueriesDatabaseAndWritesCacheWithTtl() throws Exception {
        List<Dept> dbRows = List.of(dept(1, "教研部"), dept(2, "学工部"));
        when(valueOps.get(CACHE_KEY)).thenReturn(null);
        when(deptMapper.findAll()).thenReturn(dbRows);

        List<Dept> result = service.findAll();

        assertEquals(dbRows, result);
        verify(deptMapper).findAll();

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq(CACHE_KEY), json.capture(), eq(30L), eq(TimeUnit.MINUTES));
        assertEquals(dbRows, objectMapper.readValue(json.getValue(), new TypeReference<List<Dept>>() {
        }));
    }

    @Test
    void cacheHitDoesNotQueryDatabase() throws Exception {
        List<Dept> cached = List.of(dept(1, "教研部"));
        when(valueOps.get(CACHE_KEY)).thenReturn(objectMapper.writeValueAsString(cached));

        List<Dept> result = service.findAll();

        assertEquals(cached, result);
        verifyNoInteractions(deptMapper);
        verify(valueOps, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    void corruptedJsonFallsBackToDatabaseAndRebuildsCache() {
        List<Dept> dbRows = List.of(dept(1, "教研部"));
        when(valueOps.get(CACHE_KEY)).thenReturn("{not-json");
        when(deptMapper.findAll()).thenReturn(dbRows);

        List<Dept> result = service.findAll();

        assertEquals(dbRows, result);
        verify(deptMapper).findAll();
        // 坏数据没有被删除，但会被本次回源结果覆盖重建
        verify(valueOps).set(eq(CACHE_KEY), anyString(), eq(30L), eq(TimeUnit.MINUTES));
    }

    @Test
    void jsonNullIsTreatedAsMissAndRebuilt() {
        List<Dept> dbRows = List.of(dept(1, "教研部"));
        when(valueOps.get(CACHE_KEY)).thenReturn("null");
        when(deptMapper.findAll()).thenReturn(dbRows);

        List<Dept> result = service.findAll();

        assertEquals(dbRows, result);
        verify(deptMapper).findAll();
        verify(valueOps).set(eq(CACHE_KEY), anyString(), eq(30L), eq(TimeUnit.MINUTES));
    }

    @Test
    void redisReadFailureFallsBackToDatabaseWithoutWritingCache() {
        List<Dept> dbRows = List.of(dept(1, "教研部"));
        when(valueOps.get(CACHE_KEY)).thenThrow(new RedisConnectionFailureException("redis down"));
        when(deptMapper.findAll()).thenReturn(dbRows);

        List<Dept> result = service.findAll();

        assertEquals(dbRows, result);
        verify(deptMapper).findAll();
        // Redis 读都失败时不再尝试写，避免每次请求都多一次超时等待
        verify(valueOps, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    void redisWriteFailureStillReturnsDatabaseResult() {
        List<Dept> dbRows = List.of(dept(1, "教研部"));
        when(valueOps.get(CACHE_KEY)).thenReturn(null);
        when(deptMapper.findAll()).thenReturn(dbRows);
        doThrow(new RedisConnectionFailureException("redis down"))
                .when(valueOps).set(eq(CACHE_KEY), anyString(), eq(30L), eq(TimeUnit.MINUTES));

        List<Dept> result = service.findAll();

        assertEquals(dbRows, result);
    }

    @Test
    void writesInvalidateCacheAfterDatabaseUpdate() {
        Dept dept = dept(1, "教研部");

        service.add(dept);
        service.update(dept);
        service.deleteById(1);

        InOrder order = inOrder(deptMapper, redisTemplate);
        order.verify(deptMapper).insert(dept);
        order.verify(redisTemplate).delete(CACHE_KEY);
        order.verify(deptMapper).update(dept);
        order.verify(redisTemplate).delete(CACHE_KEY);
        order.verify(deptMapper).countEmpByDeptId(1);
        order.verify(deptMapper).deleteById(1);
        order.verify(redisTemplate).delete(CACHE_KEY);
    }

    @Test
    void failedDatabaseWriteDoesNotInvalidateCache() {
        Dept dept = dept(1, "教研部");
        doThrow(new DataIntegrityViolationException("duplicate name"))
                .when(deptMapper).insert(any(Dept.class));

        assertThrows(DataIntegrityViolationException.class, () -> service.add(dept));

        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    void blockedDeleteDoesNotTouchCacheOrDatabase() {
        when(deptMapper.countEmpByDeptId(9)).thenReturn(2);

        assertThrows(DeletionNotAllowedException.class, () -> service.deleteById(9));

        verify(deptMapper, never()).deleteById(9);
        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    void cacheDeleteFailureDoesNotBreakSuccessfulWrite() {
        Dept dept = dept(1, "教研部");
        when(redisTemplate.delete(CACHE_KEY)).thenThrow(new RedisConnectionFailureException("redis down"));

        // 数据库已写入成功，缓存删除失败只记录告警，不能把请求变成失败
        service.add(dept);

        verify(deptMapper).insert(dept);
    }

    private Dept dept(Integer id, String name) {
        Dept dept = new Dept();
        dept.setId(id);
        dept.setName(name);
        dept.setCreateTime(LocalDateTime.now());
        dept.setUpdateTime(LocalDateTime.now());
        return dept;
    }
}
