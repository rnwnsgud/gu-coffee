package com.coffee.gu.menu

import com.coffee.gu.OffsetLimit
import com.coffee.gu.TestApplication
import com.coffee.gu.config.CacheConfig
import com.coffee.gu.partner.auth.PartnerPrincipal
import com.coffee.gu.partner.menu.PartnerIngredientService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.cache.CacheManager
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.connection.RedisConnection
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.connection.RedisKeyCommands
import org.springframework.data.redis.connection.RedisStringCommands
import org.springframework.data.redis.connection.RedisStringCommands.SetOption
import org.springframework.data.redis.core.types.Expiration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest(
    classes = [
        TestApplication::class,
        StoreSoldOutCacheEvictionIntegrationTest.InMemoryRedisCacheTestConfig::class,
    ],
    properties = ["spring.cache.type=redis"],
)
class StoreSoldOutCacheEvictionIntegrationTest {

    @Autowired
    private lateinit var menuService: MenuService

    @Autowired
    private lateinit var menuAvailabilityReader: MenuAvailabilityReader

    @Autowired
    private lateinit var partnerIngredientService: PartnerIngredientService

    @Autowired
    private lateinit var cacheManager: CacheManager

    @Autowired
    private lateinit var redisStore: ConcurrentHashMap<String, ByteArray>

    @Autowired
    private lateinit var failOnEvict: AtomicBoolean

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @MockitoSpyBean
    private lateinit var menuRecipeRepository: MenuRecipeRepository

    @MockitoSpyBean
    private lateinit var ingredientRepository: IngredientRepository

    private val categoryId = 1L
    private val gangnamStoreId = 10L
    private val hongdaeStoreId = 20L
    private val beanIngredientId = 100L
    private val milkIngredientId = 200L
    private var americanoMenuId: Long = 0L
    private var latteMenuId: Long = 0L

    @BeforeEach
    fun setUp() {
        failOnEvict.set(false)
        redisStore.clear()
        cacheManager.getCache(CacheConfig.STORE_SOLD_OUT_MENUS_CACHE)?.clear()

        jdbcTemplate.update("DELETE FROM menu_recipe")
        jdbcTemplate.update("DELETE FROM ingredient")
        jdbcTemplate.update("DELETE FROM menu_category")
        jdbcTemplate.update("DELETE FROM menu")

        jdbcTemplate.update(
            """
            INSERT INTO menu (name, type, cost_price, sales_price, entity_status, created_at, updated_at)
            VALUES ('아메리카노', 'DRINK', 1000, 4500, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
        )
        americanoMenuId = jdbcTemplate.queryForObject(
            "SELECT id FROM menu WHERE name = '아메리카노'",
            Long::class.java,
        )!!

        jdbcTemplate.update(
            """
            INSERT INTO menu (name, type, cost_price, sales_price, entity_status, created_at, updated_at)
            VALUES ('카페라떼', 'DRINK', 1500, 5000, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
        )
        latteMenuId = jdbcTemplate.queryForObject(
            "SELECT id FROM menu WHERE name = '카페라떼'",
            Long::class.java,
        )!!

        jdbcTemplate.update(
            """
            INSERT INTO menu_category (menu_id, category_id, entity_status, created_at, updated_at)
            VALUES (?, ?, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
            americanoMenuId,
            categoryId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO menu_category (menu_id, category_id, entity_status, created_at, updated_at)
            VALUES (?, ?, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
            latteMenuId,
            categoryId,
        )

        menuRecipeRepository.saveAll(
            listOf(
                MenuRecipe(menuId = americanoMenuId, ingredientId = beanIngredientId, requiredQuantity = 1),
                MenuRecipe(menuId = latteMenuId, ingredientId = beanIngredientId, requiredQuantity = 1),
                MenuRecipe(menuId = latteMenuId, ingredientId = milkIngredientId, requiredQuantity = 1),
            ),
        )

        ingredientRepository.saveAll(
            listOf(
                Ingredient(storeId = gangnamStoreId, ingredientId = beanIngredientId, name = "원두", isAvailable = true),
                Ingredient(storeId = gangnamStoreId, ingredientId = milkIngredientId, name = "우유", isAvailable = true),
                Ingredient(storeId = hongdaeStoreId, ingredientId = beanIngredientId, name = "원두", isAvailable = true),
                Ingredient(storeId = hongdaeStoreId, ingredientId = milkIngredientId, name = "우유", isAvailable = true),
            ),
        )

        clearInvocations(menuRecipeRepository, ingredientRepository)
    }

    @Test
    @DisplayName("매장별 품절 메뉴 목록은 Redis에 storeId 단위로 캐싱되며, 오프셋·커서 재조회 시 DB 조회 0회와 Long 타입 원소가 유지된다")
    fun cachesStoreSoldOutMenusInRedisAndPreservesLongTypeAcrossPaginationApis() {
        // given: 강남점 우유 품절 상태로 설정 (DB에 직접 변경해 초기 품절 상태 구성)
        val gangnamOwner = PartnerPrincipal(partnerId = "PARTNER-GN", storeId = gangnamStoreId)
        partnerIngredientService.updateAvailability(gangnamOwner, gangnamStoreId, milkIngredientId, false)
        clearInvocations(menuRecipeRepository, ingredientRepository)

        // when 1: 오프셋 페이징으로 1회차 조회 -> Cache Miss, DB 조회 각 1회 수행 후 Redis 적재
        val firstPage = menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
        val firstItems = firstPage.content.associateBy { it.menu.id }

        assertThat(firstItems[americanoMenuId]?.isSoldOut).isFalse()
        assertThat(firstItems[latteMenuId]?.isSoldOut).isTrue()
        verify(menuRecipeRepository, times(1)).findAll()
        verify(ingredientRepository, times(1)).findAllByStoreId(gangnamStoreId)

        val redisKey = "${CacheConfig.STORE_SOLD_OUT_MENUS_CACHE}::$gangnamStoreId"
        assertThat(redisStore).containsKey(redisKey)

        clearInvocations(menuRecipeRepository, ingredientRepository)

        // when 2: 커서 페이징으로 2회차 조회 -> Redis JSON 역직렬화 캐시 히트, DB 조회 0회
        val secondPage = menuService.findMenus(categoryId, pageSize = 10, storeId = gangnamStoreId)
        val secondItems = secondPage.content.associateBy { it.menu.id }

        // then: Set<Long>이 Integer가 아닌 java.lang.Long으로 정확히 복원되어 isSoldOut 판정이 일치함
        assertThat(secondItems[americanoMenuId]?.isSoldOut).isFalse()
        assertThat(secondItems[latteMenuId]?.isSoldOut).isTrue()
        verify(menuRecipeRepository, times(0)).findAll()
        verify(ingredientRepository, times(0)).findAllByStoreId(gangnamStoreId)

        val cachedSoldOutMenus = menuAvailabilityReader.findSoldOutMenus(gangnamStoreId)
        assertThat(cachedSoldOutMenus).isInstanceOf(StoreSoldOutMenus::class.java)
        assertThat(cachedSoldOutMenus.soldOutMenuIds).containsExactly(latteMenuId)
        assertThat(cachedSoldOutMenus.soldOutMenuIds.first()).isInstanceOf(java.lang.Long::class.java)
    }

    @Test
    @DisplayName("점주가 원재료를 품절 처리하면 트랜잭션 커밋 후에만 해당 매장 캐시가 무효화되고 타 매장 캐시는 유지된다")
    fun evictsOnlyTargetStoreCacheAfterCommitWhenPartnerUpdatesIngredientAvailability() {
        // given: 강남점·홍대점 모두 캐시 적재 (초기에는 빈 Set []이 캐싱됨)
        val initialGangnam = menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
            .content.associateBy { it.menu.id }
        val initialHongdae = menuService.findMenus(categoryId, OffsetLimit(0, 10), hongdaeStoreId)
            .content.associateBy { it.menu.id }
        assertThat(initialGangnam[latteMenuId]?.isSoldOut).isFalse()
        assertThat(initialHongdae[latteMenuId]?.isSoldOut).isFalse()

        val gangnamKey = "${CacheConfig.STORE_SOLD_OUT_MENUS_CACHE}::$gangnamStoreId"
        val hongdaeKey = "${CacheConfig.STORE_SOLD_OUT_MENUS_CACHE}::$hongdaeStoreId"
        assertThat(redisStore).containsKeys(gangnamKey, hongdaeKey)

        // when: 외부 트랜잭션 안에서 강남점 우유 품절 처리 -> 커밋 전에는 두 매장 캐시 모두 유지
        val gangnamOwner = PartnerPrincipal(partnerId = "PARTNER-GN", storeId = gangnamStoreId)
        val txTemplate = TransactionTemplate(transactionManager)
        txTemplate.executeWithoutResult {
            partnerIngredientService.updateAvailability(gangnamOwner, gangnamStoreId, milkIngredientId, false)
            assertThat(redisStore).containsKeys(gangnamKey, hongdaeKey)
        }

        // then: 커밋 직후 강남점 키만 삭제되고 홍대점 키는 그대로 유지
        assertThat(redisStore).doesNotContainKey(gangnamKey)
        assertThat(redisStore).containsKey(hongdaeKey)

        clearInvocations(menuRecipeRepository, ingredientRepository)

        // 강남점 재조회 -> 캐시 미스 후 DB에서 최신 품절 상태 적재
        val refreshedGangnam = menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
            .content.associateBy { it.menu.id }
        assertThat(refreshedGangnam[americanoMenuId]?.isSoldOut).isFalse()
        assertThat(refreshedGangnam[latteMenuId]?.isSoldOut).isTrue()
        verify(ingredientRepository, times(1)).findAllByStoreId(gangnamStoreId)

        // 홍대점 재조회 -> 기존 캐시 히트로 DB 조회 0회
        val cachedHongdae = menuService.findMenus(categoryId, OffsetLimit(0, 10), hongdaeStoreId)
            .content.associateBy { it.menu.id }
        assertThat(cachedHongdae[latteMenuId]?.isSoldOut).isFalse()
        verify(ingredientRepository, times(0)).findAllByStoreId(hongdaeStoreId)
    }

    @Test
    @DisplayName("원재료 품절 변경 트랜잭션이 롤백되면 기존 Redis 캐시는 무효화되지 않고 유지된다")
    fun preservesStoreSoldOutCacheWhenTransactionRollsBack() {
        // given: 강남점 캐시 적재
        menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
        val gangnamKey = "${CacheConfig.STORE_SOLD_OUT_MENUS_CACHE}::$gangnamStoreId"
        assertThat(redisStore).containsKey(gangnamKey)

        // when: 트랜잭션 롤백 유도
        val gangnamOwner = PartnerPrincipal(partnerId = "PARTNER-GN", storeId = gangnamStoreId)
        val txTemplate = TransactionTemplate(transactionManager)
        txTemplate.executeWithoutResult { status ->
            partnerIngredientService.updateAvailability(gangnamOwner, gangnamStoreId, milkIngredientId, false)
            status.setRollbackOnly()
        }

        // then: 롤백되었으므로 Redis 키가 그대로 유지됨
        assertThat(redisStore).containsKey(gangnamKey)
        val cached = menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
            .content.associateBy { it.menu.id }
        assertThat(cached[latteMenuId]?.isSoldOut).isFalse()
    }

    @Test
    @DisplayName("점주가 원재료 판매를 재개하면 캐시가 무효화되어 품절 해제되고, 빈 품절 집합도 정상 캐싱된다")
    fun recoversSoldOutStatusAndCachesEmptySetWhenIngredientBecomesAvailableAgain() {
        // given: 우유 품절 -> 캐시 적재 (라떼 품절)
        val gangnamOwner = PartnerPrincipal(partnerId = "PARTNER-GN", storeId = gangnamStoreId)
        partnerIngredientService.updateAvailability(gangnamOwner, gangnamStoreId, milkIngredientId, false)
        val soldOutPage = menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
            .content.associateBy { it.menu.id }
        assertThat(soldOutPage[latteMenuId]?.isSoldOut).isTrue()

        // when: 우유 판매 재개 -> 커밋 후 캐시 무효화
        partnerIngredientService.updateAvailability(gangnamOwner, gangnamStoreId, milkIngredientId, true)
        val gangnamKey = "${CacheConfig.STORE_SOLD_OUT_MENUS_CACHE}::$gangnamStoreId"
        assertThat(redisStore).doesNotContainKey(gangnamKey)

        clearInvocations(menuRecipeRepository, ingredientRepository)

        // then 1: 1회차 재조회 -> 품절 해제 반영 및 빈 Set [] Redis 캐싱
        val recoveredFirst = menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
            .content.associateBy { it.menu.id }
        assertThat(recoveredFirst[latteMenuId]?.isSoldOut).isFalse()
        assertThat(redisStore).containsKey(gangnamKey)
        verify(ingredientRepository, times(1)).findAllByStoreId(gangnamStoreId)

        clearInvocations(menuRecipeRepository, ingredientRepository)

        // then 2: 2회차 재조회 -> 빈 Set 캐시 히트로 DB 조회 0회
        val recoveredSecond = menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
            .content.associateBy { it.menu.id }
        assertThat(recoveredSecond[latteMenuId]?.isSoldOut).isFalse()
        verify(menuRecipeRepository, times(0)).findAll()
        verify(ingredientRepository, times(0)).findAllByStoreId(gangnamStoreId)
    }

    @Test
    @DisplayName("커밋 후 캐시 무효화 시점에 Redis 장애가 발생해도 Fail-Open으로 예외를 흡수하여 점주 품절 변경은 정상 커밋된다")
    fun absorbsRedisEvictFailureWithFailOpenAfterCommit() {
        // given: 캐시 적재 후 Redis del 장애 주입
        menuService.findMenus(categoryId, OffsetLimit(0, 10), gangnamStoreId)
        failOnEvict.set(true)

        // when: 점주가 우유 품절 처리 -> 커밋 후 Redis del이 예외를 던져도 Fail-Open으로 흡수
        val gangnamOwner = PartnerPrincipal(partnerId = "PARTNER-GN", storeId = gangnamStoreId)
        val updated = partnerIngredientService.updateAvailability(gangnamOwner, gangnamStoreId, milkIngredientId, false)

        // then: 반환값 및 DB 영속 상태 모두 정상 커밋됨
        assertThat(updated.isAvailable).isFalse()
        val persisted = ingredientRepository.findByStoreIdAndIngredientId(gangnamStoreId, milkIngredientId)
        assertThat(persisted?.isAvailable).isFalse()
    }

    @TestConfiguration
    class InMemoryRedisCacheTestConfig {

        @Bean
        fun inMemoryRedisStore(): ConcurrentHashMap<String, ByteArray> = ConcurrentHashMap()

        @Bean
        fun failOnEvictFlag(): AtomicBoolean = AtomicBoolean(false)

        @Bean
        @Primary
        fun redisConnectionFactory(
            store: ConcurrentHashMap<String, ByteArray>,
            failOnEvictFlag: AtomicBoolean,
        ): RedisConnectionFactory {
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
                    if (failOnEvictFlag.get()) {
                        throw RedisConnectionFailureException("Simulated Redis evict failure")
                    }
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
    }
}
