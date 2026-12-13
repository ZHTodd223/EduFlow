package org.example;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 使用真实 Redis 验证 lua/login_fail.lua：
 * 并发自增的原子性、只在第一次计数时设置 TTL、过期后计数重置、Key 之间互不影响。
 *
 * 只读写本次测试生成的 tlias:test:login-fail:* Key，结束后逐个删除，不执行 FLUSHDB。
 * Redis 地址可用 REDIS_TEST_HOST / REDIS_TEST_PORT 覆盖；连不上时整个类跳过。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LoginFailLuaTest {

    private static final String HOST = System.getenv().getOrDefault("REDIS_TEST_HOST", "127.0.0.1");
    private static final int PORT = Integer.parseInt(System.getenv().getOrDefault("REDIS_TEST_PORT", "6379"));
    private static final int DATABASE = Integer.parseInt(System.getenv().getOrDefault("REDIS_TEST_DATABASE", "15"));
    private static final String KEY_PREFIX = "tlias:test:login-fail:";

    private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>();

    static {
        SCRIPT.setLocation(new ClassPathResource("lua/login_fail.lua"));
        SCRIPT.setResultType(Long.class);
    }

    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;
    private final List<String> createdKeys = Collections.synchronizedList(new ArrayList<>());

    @BeforeAll
    void connect() {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(HOST, PORT);
        configuration.setDatabase(DATABASE);
        connectionFactory = new LettuceConnectionFactory(configuration);
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        redis.afterPropertiesSet();

        boolean reachable;
        try {
            redis.opsForValue().get(KEY_PREFIX + "connectivity");
            reachable = true;
        } catch (RuntimeException e) {
            reachable = false;
        }
        Assumptions.assumeTrue(reachable, "Redis 不可用（" + HOST + ":" + PORT + "），跳过 Lua 集成测试");
    }

    @AfterAll
    void disconnect() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @AfterEach
    void cleanup() {
        createdKeys.forEach(redis::delete);
        createdKeys.clear();
    }

    @Test
    void countsAtomicallyUnderConcurrency() throws Exception {
        String key = newKey();
        int threads = 16;
        int perThread = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int j = 0; j < perThread; j++) {
                        Long count = redis.execute(SCRIPT, List.of(key), "600");
                        assertNotNull(count);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(String.valueOf(threads * perThread), redis.opsForValue().get(key));
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertNotNull(ttl);
        assertTrue(ttl > 0 && ttl <= 600, "第一次 INCR 后应带上 600 秒 TTL，实际：" + ttl);
    }

    @Test
    void ttlIsNotRefreshedByLaterIncrements() throws Exception {
        String key = newKey();

        assertEquals(1L, redis.execute(SCRIPT, List.of(key), "600").longValue());
        Long first = redis.getExpire(key, TimeUnit.SECONDS);
        assertNotNull(first);
        assertTrue(first > 0 && first <= 600);

        Thread.sleep(1100);

        assertEquals(2L, redis.execute(SCRIPT, List.of(key), "600").longValue());
        Long second = redis.getExpire(key, TimeUnit.SECONDS);
        assertNotNull(second);
        assertTrue(second < first, "后续计数不应刷新 TTL，first=" + first + " second=" + second);
        assertTrue(second > 0);
    }

    @Test
    void counterRestartsAfterExpiry() throws Exception {
        String key = newKey();

        assertEquals(1L, redis.execute(SCRIPT, List.of(key), "1").longValue());
        assertTrue(redis.getExpire(key, TimeUnit.MILLISECONDS) > 0, "1 秒 TTL 应立即生效");

        Thread.sleep(1200);
        assertNotEquals(Boolean.TRUE, redis.hasKey(key), "1 秒 TTL 到期后 Key 应被删除");

        assertEquals(1L, redis.execute(SCRIPT, List.of(key), "600").longValue(), "过期后应重新从 1 开始计数");
        assertTrue(redis.getExpire(key, TimeUnit.SECONDS) > 0, "重新计数时应重新设置 TTL");
    }

    @Test
    void keysAreIndependent() {
        String first = newKey();
        String second = newKey();

        assertEquals(1L, redis.execute(SCRIPT, List.of(first), "600").longValue());
        assertEquals(1L, redis.execute(SCRIPT, List.of(second), "600").longValue());
        assertEquals(2L, redis.execute(SCRIPT, List.of(first), "600").longValue());
        assertEquals("2", redis.opsForValue().get(first));
        assertEquals("1", redis.opsForValue().get(second));
    }

    private String newKey() {
        String key = KEY_PREFIX + UUID.randomUUID();
        createdKeys.add(key);
        return key;
    }
}
