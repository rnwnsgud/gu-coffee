package com.coffee.gu.config

import com.coffee.gu.menu.LimitedMenuPolicy
import com.coffee.gu.menu.MenuDetailResult
import com.coffee.gu.menu.StoreSoldOutMenus
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.InitializingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.cache.Cache
import org.springframework.cache.CacheManager
import org.springframework.cache.annotation.CachingConfigurer
import org.springframework.cache.annotation.EnableCaching
import org.springframework.cache.interceptor.CacheErrorHandler
import org.springframework.cache.transaction.TransactionAwareCacheDecorator
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.cache.RedisCacheConfiguration
import org.springframework.data.redis.cache.RedisCacheManager
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer
import org.springframework.data.redis.serializer.RedisSerializationContext
import org.springframework.data.redis.serializer.StringRedisSerializer
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import java.util.function.Supplier

@Configuration(proxyBeanMethods = false)
@EnableCaching
class CacheConfig : CachingConfigurer {

    companion object {
        private val log = LoggerFactory.getLogger(CacheConfig::class.java)
        const val MENU_DETAIL_CACHE = "menuDetail"
        const val LIMITED_MENU_POLICIES_CACHE = "limitedMenuPolicies"
        const val STORE_SOLD_OUT_MENUS_CACHE = "storeSoldOutMenus"
    }

    @Bean
    @ConditionalOnProperty(name = ["spring.cache.type"], havingValue = "redis", matchIfMissing = true)
    fun redisCacheManager(
        redisConnectionFactory: RedisConnectionFactory
    ): CacheManager {
        val jsonMapper = JsonMapper.builder()
            .findAndAddModules()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

        val baseConfiguration = RedisCacheConfiguration.defaultCacheConfig()
            .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(StringRedisSerializer()))
            .entryTtl(Duration.ofMinutes(30))
            .disableCachingNullValues()

        val menuDetailSerializer = JacksonJsonRedisSerializer(jsonMapper, MenuDetailResult::class.java)
        val menuDetailConfig = baseConfiguration
            .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(menuDetailSerializer))
            .entryTtl(Duration.ofHours(1))

        val limitedMenuPoliciesType = jsonMapper.typeFactory.constructCollectionType(
            List::class.java,
            LimitedMenuPolicy::class.java,
        )
        val limitedMenuPoliciesSerializer = JacksonJsonRedisSerializer<List<LimitedMenuPolicy>>(
            jsonMapper,
            limitedMenuPoliciesType,
        )
        val limitedMenuPoliciesConfig = baseConfiguration
            .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(limitedMenuPoliciesSerializer))
            .entryTtl(Duration.ofMinutes(10))

        val storeSoldOutMenusSerializer = JacksonJsonRedisSerializer(jsonMapper, StoreSoldOutMenus::class.java)
        val storeSoldOutMenusConfig = baseConfiguration
            .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(storeSoldOutMenusSerializer))
            .entryTtl(Duration.ofMinutes(5))

        val delegate = RedisCacheManager.builder(redisConnectionFactory)
            .cacheDefaults(baseConfiguration)
            .withCacheConfiguration(MENU_DETAIL_CACHE, menuDetailConfig)
            .withCacheConfiguration(LIMITED_MENU_POLICIES_CACHE, limitedMenuPoliciesConfig)
            .withCacheConfiguration(STORE_SOLD_OUT_MENUS_CACHE, storeSoldOutMenusConfig)
            .build()
        delegate.afterPropertiesSet()

        return FailOpenCacheManager(delegate)
    }

    override fun errorHandler(): CacheErrorHandler {
        return object : CacheErrorHandler {
            override fun handleCacheGetError(exception: RuntimeException, cache: Cache, key: Any) {
                log.warn("Redis 캐시 조회 실패 (DB Fallback 수행 - Fail-Open): cache={}, key={}", cache.name, key, exception)
            }

            override fun handleCachePutError(exception: RuntimeException, cache: Cache, key: Any, value: Any?) {
                log.warn("Redis 캐시 저장 실패 (무시 - Fail-Open): cache={}, key={}", cache.name, key, exception)
            }

            override fun handleCacheEvictError(exception: RuntimeException, cache: Cache, key: Any) {
                log.warn("Redis 캐시 삭제 실패 (무시 - Fail-Open): cache={}, key={}", cache.name, key, exception)
            }

            override fun handleCacheClearError(exception: RuntimeException, cache: Cache) {
                log.warn("Redis 캐시 초기화 실패 (무시 - Fail-Open): cache={}", cache.name, exception)
            }
        }
    }

    internal class FailOpenCacheManager(
        private val delegate: CacheManager,
    ) : CacheManager, InitializingBean {
        private val wrappedCaches = ConcurrentHashMap<String, Cache>()

        override fun afterPropertiesSet() {
            if (delegate is InitializingBean) {
                delegate.afterPropertiesSet()
            }
        }

        override fun getCache(name: String): Cache? {
            wrappedCaches[name]?.let { return it }
            val target = delegate.getCache(name) ?: return null
            return wrappedCaches.computeIfAbsent(name) {
                TransactionAwareCacheDecorator(FailOpenCache(target))
            }
        }

        override fun getCacheNames(): Collection<String> = delegate.cacheNames
    }

    internal class FailOpenCache(
        private val delegate: Cache,
        ) : Cache {
        private val stripes = Array(LOCK_STRIPE_COUNT) { ReentrantLock() }

        override fun getName(): String = delegate.name

        override fun getNativeCache(): Any = delegate.nativeCache

        override fun get(key: Any): Cache.ValueWrapper? = delegate.get(key)

        override fun <T : Any> get(key: Any, type: Class<T>?): T? = delegate.get(key, type)

        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> get(key: Any, valueLoader: Callable<T>): T? {
            val initialHit = try {
                delegate.get(key)
            } catch (e: RuntimeException) {
                log.warn("Redis sync 캐시 조회 실패 (DB Fallback 수행 - Fail-Open): cache={}, key={}", delegate.name, key, e)
                return invokeValueLoader(key, valueLoader)
            }
            if (initialHit != null) {
                return initialHit.get() as T?
            }

            val lock = lockFor(key)
            lock.lock()
            try {
                val doubleCheckHit = try {
                    delegate.get(key)
                } catch (e: RuntimeException) {
                    log.warn("Redis sync 캐시 재조회 실패 (DB Fallback 수행 - Fail-Open): cache={}, key={}", delegate.name, key, e)
                    return invokeValueLoader(key, valueLoader)
                }
                if (doubleCheckHit != null) {
                    return doubleCheckHit.get() as T?
                }

                val loadedValue = invokeValueLoader(key, valueLoader)
                if (loadedValue != null) {
                    try {
                        delegate.put(key, loadedValue)
                    } catch (e: RuntimeException) {
                        log.warn("Redis sync 캐시 저장 실패 (무시 - Fail-Open): cache={}, key={}", delegate.name, key, e)
                    }
                }
                return loadedValue
            } finally {
                lock.unlock()
            }
        }

        private fun <T : Any> invokeValueLoader(key: Any, valueLoader: Callable<T>): T? {
            return try {
                valueLoader.call()
            } catch (e: Exception) {
                throw Cache.ValueRetrievalException(key, valueLoader, e)
            }
        }

        override fun retrieve(key: Any): CompletableFuture<*>? = delegate.retrieve(key)

        override fun <T : Any> retrieve(
            key: Any,
            valueLoader: Supplier<CompletableFuture<T>>,
        ): CompletableFuture<T> = delegate.retrieve(key, valueLoader)

        override fun put(key: Any, value: Any?) {
            try {
                delegate.put(key, value)
            } catch (e: RuntimeException) {
                log.warn("Redis 캐시 저장 실패 (무시 - Fail-Open): cache={}, key={}", delegate.name, key, e)
            }
        }

        override fun putIfAbsent(key: Any, value: Any?): Cache.ValueWrapper? = delegate.putIfAbsent(key, value)

        override fun evict(key: Any) {
            try {
                delegate.evict(key)
            } catch (e: RuntimeException) {
                log.warn("Redis 캐시 삭제 실패 (무시 - Fail-Open): cache={}, key={}", delegate.name, key, e)
            }
        }

        override fun evictIfPresent(key: Any): Boolean = delegate.evictIfPresent(key)

        override fun clear() {
            try {
                delegate.clear()
            } catch (e: RuntimeException) {
                log.warn("Redis 캐시 초기화 실패 (무시 - Fail-Open): cache={}", delegate.name, e)
            }
        }

        override fun invalidate(): Boolean = delegate.invalidate()

        private fun lockFor(key: Any): ReentrantLock {
            return stripes[Math.floorMod(key.hashCode(), stripes.size)]
        }

        companion object {
            private const val LOCK_STRIPE_COUNT = 256
        }
    }
}
