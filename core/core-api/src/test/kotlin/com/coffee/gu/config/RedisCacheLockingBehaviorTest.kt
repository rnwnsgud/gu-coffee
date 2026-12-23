package com.coffee.gu.config

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.cache.Cache
import org.springframework.cache.CacheManager
import org.springframework.cache.annotation.Cacheable
import org.springframework.cache.annotation.CachingConfigurer
import org.springframework.cache.annotation.EnableCaching
import org.springframework.cache.interceptor.CacheErrorHandler
import org.springframework.cache.support.SimpleCacheManager
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.cache.RedisCacheConfiguration
import org.springframework.data.redis.cache.RedisCacheManager
import org.springframework.data.redis.connection.RedisConnection
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.connection.RedisKeyCommands
import org.springframework.data.redis.connection.RedisStringCommands
import org.springframework.data.redis.connection.RedisStringCommands.SetOption
import org.springframework.data.redis.core.types.Expiration
import org.springframework.data.redis.serializer.RedisSerializationContext
import org.springframework.data.redis.serializer.StringRedisSerializer
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Supplier

@Timeout(15)
class RedisCacheLockingBehaviorTest {

    @Test
    @DisplayName("기본 RedisCacheManager(nonLocking) 단독 사용 시 동시 캐시 미스에서 스탬피드가 발생하지만, FailOpenCache(Lock Striping)로 감싸면 DB 조회가 정확히 1회로 차단된다")
    fun failOpenCacheWithLockStripingPreventsStampedeOnNonLockingRedisCache() {
        val rawManager = RedisCacheManager.builder(createInMemoryRedisConnectionFactory())
            .cacheDefaults(stringCacheConfig())
            .build()
        val rawCache = rawManager.getCache("menuDetail")!!
        val rawDbCalls = runConcurrentCacheMiss(
            cacheProvider = { rawCache },
            key = "menu-1",
            threadCount = 20,
            dbLatencyMs = 80L,
        )
        assertThat(rawDbCalls).isGreaterThan(1)

        val failOpenManager = CacheConfig.FailOpenCacheManager(
            RedisCacheManager.builder(createInMemoryRedisConnectionFactory())
                .cacheDefaults(stringCacheConfig())
                .build(),
        )
        // Spring SimpleCacheResolver처럼 요청 스레드마다 cacheManager.getCache("menuDetail")를 호출해도 동일 Lock Stripe를 공유해야 함
        val protectedDbCalls = runConcurrentCacheMiss(
            cacheProvider = { failOpenManager.getCache("menuDetail")!! },
            key = "menu-1",
            threadCount = 20,
            dbLatencyMs = 80L,
        )
        assertThat(protectedDbCalls).isEqualTo(1)
        assertThat(failOpenManager.getCache("menuDetail")).isSameAs(failOpenManager.getCache("menuDetail"))
    }

    @Test
    @DisplayName("FailOpenCache는 키별 Lock Striping을 사용하므로 menu-1이 DB 조회 중이어도 다른 키(menu-2)의 캐시 히트는 블로킹되지 않는다")
    fun failOpenCacheDoesNotBlockOtherKeyHitsWhileOneKeyIsLoading() {
        val failOpenManager = CacheConfig.FailOpenCacheManager(
            RedisCacheManager.builder(createInMemoryRedisConnectionFactory())
                .cacheDefaults(stringCacheConfig())
                .build(),
        )
        val cache = failOpenManager.getCache("menuDetail")!!
        cache.put("menu-2", "카페라떼")

        val menu1LoadingStarted = CountDownLatch(1)
        val allowMenu1Finish = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()

        val menu1Future = executor.submit<String?> {
            cache.get("menu-1", Callable {
                menu1LoadingStarted.countDown()
                allowMenu1Finish.await(5, TimeUnit.SECONDS)
                "아메리카노"
            })
        }

        assertThat(menu1LoadingStarted.await(5, TimeUnit.SECONDS)).isTrue()

        val startNanos = System.nanoTime()
        val menu2Value = cache.get("menu-2", Callable { "DB에서 읽으면 안됨" })
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)

        allowMenu1Finish.countDown()
        assertThat(menu1Future.get(5, TimeUnit.SECONDS)).isEqualTo("아메리카노")
        assertThat(menu2Value).isEqualTo("카페라떼")
        assertThat(elapsedMillis).isLessThan(100L)
        executor.shutdown()
    }

    @Test
    @DisplayName("FailOpenCache는 Redis 장애 중 DB fallback에서 발생한 비즈니스 예외(CoreException)를 Cache.ValueRetrievalException으로 감싸 원본 원인을 보존한다")
    fun failOpenCachePreservesOriginalBusinessExceptionOnRedisFallback() {
        val delegate = mock<Cache>()
        whenever(delegate.name).thenReturn("menuDetail")
        whenever(delegate.get("missing-menu"))
            .thenThrow(RedisConnectionFailureException("Redis connection refused"))

        val failOpenCache = CacheConfig.FailOpenCache(delegate)

        assertThatThrownBy {
            failOpenCache.get("missing-menu", Callable<String> {
                throw CoreException(ErrorType.NOT_FOUND_DATA)
            })
        }.isInstanceOf(Cache.ValueRetrievalException::class.java)
            .cause()
            .isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.NOT_FOUND_DATA)
    }

    @Test
    @DisplayName("Spring AOP(@Cacheable sync=true) 경유 시 비즈니스 예외가 발생하면 정상 캐시 미스·Redis 장애 모두 DB 1회만 호출되고 CacheErrorHandler는 호출되지 않으며 원본 CoreException이 전파된다")
    fun failOpenCacheThroughSpringAopDoesNotRetryDbOrInvokeErrorHandlerOnBusinessException() {
        val delegate = mock<Cache>()
        whenever(delegate.name).thenReturn("menuDetail")
        val errorHandler = mock<CacheErrorHandler>()
        val dbCallCount = AtomicInteger(0)

        val fixture = SyncCacheAopFixture(
            mockCache = delegate,
            errorHandler = errorHandler,
            dbCallCount = dbCallCount,
        )

        AnnotationConfigApplicationContext().use { context ->
            context.registerBean(SyncCacheAopFixture::class.java, Supplier { fixture })
            context.register(SyncCacheAopTestConfig::class.java)
            context.refresh()

            val service = context.getBean(SyncCacheTestService::class.java)

            // 1) Redis 정상(캐시 미스) 상태에서 비즈니스 예외 발생
            whenever(delegate.get("missing-normal")).thenReturn(null)
            assertThatThrownBy { service.findOrThrow("missing-normal") }
                .isInstanceOf(CoreException::class.java)
                .extracting("errorType")
                .isEqualTo(ErrorType.NOT_FOUND_DATA)
            assertThat(dbCallCount.get()).isEqualTo(1)
            verify(errorHandler, never()).handleCacheGetError(any(), any(), any())

            // 2) Redis 장애(Fail-Open) 상태에서 비즈니스 예외 발생
            dbCallCount.set(0)
            whenever(delegate.get("missing-redis-down"))
                .thenThrow(RedisConnectionFailureException("Redis connection refused"))
            assertThatThrownBy { service.findOrThrow("missing-redis-down") }
                .isInstanceOf(CoreException::class.java)
                .extracting("errorType")
                .isEqualTo(ErrorType.NOT_FOUND_DATA)
            assertThat(dbCallCount.get()).isEqualTo(1)
            verify(errorHandler, never()).handleCacheGetError(any(), any(), any())
        }
    }

    @Test
    @DisplayName("FailOpenCache는 Cache 인터페이스의 Java default 메서드 5종도 delegate 구현으로 직접 위임한다")
    fun failOpenCacheExplicitlyDelegatesJavaDefaultMethods() {
        val delegate = mock<Cache>()
        val failOpenCache = CacheConfig.FailOpenCache(delegate)
        val supplier = Supplier { CompletableFuture.completedFuture("ok") }
        whenever(delegate.retrieve("k2", supplier)).thenReturn(CompletableFuture.completedFuture("ok"))

        failOpenCache.retrieve("k1")
        failOpenCache.retrieve("k2", supplier)
        failOpenCache.putIfAbsent("k3", "v3")
        failOpenCache.evictIfPresent("k4")
        failOpenCache.invalidate()

        verify(delegate).retrieve("k1")
        verify(delegate).retrieve("k2", supplier)
        verify(delegate).putIfAbsent("k3", "v3")
        verify(delegate).evictIfPresent("k4")
        verify(delegate).invalidate()
    }

    @Test
    @DisplayName("FailOpenCacheManager는 활성 트랜잭션 중 evict를 커밋 후(afterCommit)로 지연하고, 롤백 시에는 기존 캐시를 유지한다")
    fun failOpenCacheManagerDefersEvictUntilAfterCommitAndPreservesCacheOnRollback() {
        val failOpenManager = CacheConfig.FailOpenCacheManager(
            RedisCacheManager.builder(createInMemoryRedisConnectionFactory())
                .cacheDefaults(stringCacheConfig())
                .build(),
        )
        val cache = failOpenManager.getCache("menuDetail")!!
        cache.put("menu-1", "아메리카노")
        cache.put("menu-2", "라떼")

        // 1) 트랜잭션 커밋 시나리오: 커밋 전 유지 -> afterCommit 후 삭제
        TransactionSynchronizationManager.initSynchronization()
        TransactionSynchronizationManager.setActualTransactionActive(true)
        try {
            cache.evict("menu-1")
            assertThat(cache.get("menu-1")?.get()).isEqualTo("아메리카노")

            TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
            assertThat(cache.get("menu-1")).isNull()
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
            TransactionSynchronizationManager.setActualTransactionActive(false)
        }

        // 2) 트랜잭션 롤백 시나리오: afterCommit 미호출 -> 기존 캐시 유지
        TransactionSynchronizationManager.initSynchronization()
        TransactionSynchronizationManager.setActualTransactionActive(true)
        try {
            cache.evict("menu-2")
            assertThat(cache.get("menu-2")?.get()).isEqualTo("라떼")
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
            TransactionSynchronizationManager.setActualTransactionActive(false)
        }
        assertThat(cache.get("menu-2")?.get()).isEqualTo("라떼")
    }

    @Test
    @DisplayName("트랜잭션 afterCommit 시점에 Redis 장애가 발생해도 FailOpenCache는 put·evict·clear 예외를 흡수한다")
    fun failOpenCacheAbsorbsRedisExceptionsOnAfterCommitMutations() {
        val failingDelegate = mock<Cache>()
        whenever(failingDelegate.name).thenReturn("menuDetail")
        whenever(failingDelegate.put(any(), any())).thenThrow(RedisConnectionFailureException("Redis down"))
        whenever(failingDelegate.evict(any())).thenThrow(RedisConnectionFailureException("Redis down"))
        whenever(failingDelegate.clear()).thenThrow(RedisConnectionFailureException("Redis down"))

        val simpleCacheManager = SimpleCacheManager().apply {
            setCaches(listOf(failingDelegate))
            afterPropertiesSet()
        }
        val cache = CacheConfig.FailOpenCacheManager(simpleCacheManager).getCache("menuDetail")!!

        TransactionSynchronizationManager.initSynchronization()
        TransactionSynchronizationManager.setActualTransactionActive(true)
        try {
            cache.put("menu-1", "아메리카노")
            cache.evict("menu-1")
            cache.clear()

            // afterCommit 실행 시 RedisConnectionFailureException이 전파되지 않아야 함
            TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
            TransactionSynchronizationManager.setActualTransactionActive(false)
        }

        verify(failingDelegate).put("menu-1", "아메리카노")
        verify(failingDelegate).evict("menu-1")
        verify(failingDelegate).clear()
    }

    private fun runConcurrentCacheMiss(
        cacheProvider: () -> Cache,
        key: String,
        threadCount: Int,
        dbLatencyMs: Long,
    ): Int {
        val executor = Executors.newFixedThreadPool(threadCount)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)
        val dbCallCount = AtomicInteger(0)

        repeat(threadCount) {
            executor.submit {
                try {
                    startLatch.await()
                    val value = cacheProvider().get(
                        key,
                        Callable {
                            dbCallCount.incrementAndGet()
                            Thread.sleep(dbLatencyMs)
                            "아메리카노"
                        },
                    )
                    assertThat(value).isEqualTo("아메리카노")
                } finally {
                    doneLatch.countDown()
                }
            }
        }

        startLatch.countDown()
        assertThat(doneLatch.await(10, TimeUnit.SECONDS)).isTrue()
        executor.shutdown()
        return dbCallCount.get()
    }

    private fun stringCacheConfig(): RedisCacheConfiguration {
        return RedisCacheConfiguration.defaultCacheConfig()
            .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(StringRedisSerializer()))
            .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(StringRedisSerializer()))
            .entryTtl(Duration.ofMinutes(10))
    }

    private fun createInMemoryRedisConnectionFactory(): RedisConnectionFactory {
        val store = ConcurrentHashMap<String, ByteArray>()
        val connectionFactory = mock<RedisConnectionFactory>()

        whenever(connectionFactory.connection).thenAnswer {
            val connection = mock<RedisConnection>()
            val stringCommands = mock<RedisStringCommands>()
            val keyCommands = mock<RedisKeyCommands>()

            whenever(connection.stringCommands()).thenReturn(stringCommands)
            whenever(connection.keyCommands()).thenReturn(keyCommands)

            whenever(stringCommands.get(any())).thenAnswer { inv ->
                val key = String(inv.getArgument<ByteArray>(0), StandardCharsets.UTF_8)
                store[key]
            }
            whenever(stringCommands.set(any(), any())).thenAnswer { inv ->
                val key = String(inv.getArgument<ByteArray>(0), StandardCharsets.UTF_8)
                val value = inv.getArgument<ByteArray>(1)
                store[key] = value
                true
            }
            whenever(stringCommands.set(any(), any(), any<Expiration>(), any<SetOption>())).thenAnswer { inv ->
                val key = String(inv.getArgument<ByteArray>(0), StandardCharsets.UTF_8)
                val value = inv.getArgument<ByteArray>(1)
                val option = inv.getArgument<SetOption>(3)
                if (option == SetOption.SET_IF_ABSENT) {
                    store.putIfAbsent(key, value) == null
                } else {
                    store[key] = value
                    true
                }
            }
            whenever(keyCommands.exists(any<ByteArray>())).thenAnswer { inv ->
                val key = String(inv.getArgument<ByteArray>(0), StandardCharsets.UTF_8)
                store.containsKey(key)
            }
            whenever(keyCommands.del(anyVararg())).thenAnswer { inv ->
                var deleted = 0L
                for (arg in inv.arguments) {
                    if (arg is ByteArray && store.remove(String(arg, StandardCharsets.UTF_8)) != null) {
                        deleted++
                    }
                }
                deleted
            }
            connection
        }
        return connectionFactory
    }

    data class SyncCacheAopFixture(
        val mockCache: Cache,
        val errorHandler: CacheErrorHandler,
        val dbCallCount: AtomicInteger,
    )

    @Suppress("SpringJavaInjectionPointsAutowiringInspection")
    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    class SyncCacheAopTestConfig(
        private val fixture: SyncCacheAopFixture,
    ) : CachingConfigurer {

        @Bean
        override fun cacheManager(): CacheManager {
            val simpleCacheManager = SimpleCacheManager().apply {
                setCaches(listOf(fixture.mockCache))
                afterPropertiesSet()
            }
            return CacheConfig.FailOpenCacheManager(simpleCacheManager)
        }

        override fun errorHandler(): CacheErrorHandler = fixture.errorHandler

        @Bean
        fun syncCacheTestService(): SyncCacheTestService {
            return SyncCacheTestService(fixture.dbCallCount)
        }
    }

    open class SyncCacheTestService(
        private val dbCallCount: AtomicInteger,
    ) {
        @Cacheable(cacheNames = ["menuDetail"], key = "#key", sync = true)
        open fun findOrThrow(key: String): String {
            dbCallCount.incrementAndGet()
            throw CoreException(ErrorType.NOT_FOUND_DATA)
        }
    }
}
