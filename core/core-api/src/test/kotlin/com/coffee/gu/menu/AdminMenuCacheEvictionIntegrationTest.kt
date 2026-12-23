package com.coffee.gu.menu

import com.coffee.gu.TestApplication
import com.coffee.gu.admin.domain.AdminMenuService
import com.coffee.gu.config.CacheConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.cache.CacheManager
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.data.redis.connection.RedisConnection
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.connection.RedisKeyCommands
import org.springframework.data.redis.connection.RedisStringCommands
import org.springframework.data.redis.connection.RedisStringCommands.SetOption
import org.springframework.data.redis.core.types.Expiration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

@SpringBootTest(
    classes = [
        TestApplication::class,
        AdminMenuCacheEvictionIntegrationTest.InMemoryRedisCacheTestConfig::class,
    ],
    properties = ["spring.cache.type=redis"],
)
class AdminMenuCacheEvictionIntegrationTest {

    @Autowired
    private lateinit var menuService: MenuService

    @Autowired
    private lateinit var adminMenuService: AdminMenuService

    @Autowired
    private lateinit var limitedMenuFinder: LimitedMenuFinder

    @Autowired
    private lateinit var cacheManager: CacheManager

    @Autowired
    private lateinit var redisStore: ConcurrentHashMap<String, ByteArray>

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    private var menu1Id: Long = 0L
    private var menu2Id: Long = 0L
    private var optionGroup1Id: Long = 0L
    private var optionGroup2Id: Long = 0L

    @BeforeEach
    fun setUp() {
        redisStore.clear()
        cacheManager.getCache(CacheConfig.MENU_DETAIL_CACHE)?.clear()

        jdbcTemplate.update("DELETE FROM limited_menu")
        jdbcTemplate.update("DELETE FROM menu_option_group")
        jdbcTemplate.update("DELETE FROM `option`")
        jdbcTemplate.update("DELETE FROM option_group")
        jdbcTemplate.update("DELETE FROM menu")

        jdbcTemplate.update(
            """
            INSERT INTO menu (name, type, cost_price, sales_price, entity_status, created_at, updated_at)
            VALUES ('아메리카노', 'DRINK', 1000, 4500, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
        )
        menu1Id = jdbcTemplate.queryForObject(
            "SELECT id FROM menu WHERE name = '아메리카노'",
            Long::class.java,
        )!!

        jdbcTemplate.update(
            """
            INSERT INTO menu (name, type, cost_price, sales_price, entity_status, created_at, updated_at)
            VALUES ('카페라떼', 'DRINK', 1500, 5000, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
        )
        menu2Id = jdbcTemplate.queryForObject(
            "SELECT id FROM menu WHERE name = '카페라떼'",
            Long::class.java,
        )!!

        jdbcTemplate.update(
            """
            INSERT INTO option_group (name, is_exclusive, is_required, entity_status, created_at, updated_at)
            VALUES ('샷 선택', true, false, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
        )
        optionGroup1Id = jdbcTemplate.queryForObject(
            "SELECT id FROM option_group WHERE name = '샷 선택'",
            Long::class.java,
        )!!

        jdbcTemplate.update(
            """
            INSERT INTO option_group (name, is_exclusive, is_required, entity_status, created_at, updated_at)
            VALUES ('우유 변경', true, false, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
        )
        optionGroup2Id = jdbcTemplate.queryForObject(
            "SELECT id FROM option_group WHERE name = '우유 변경'",
            Long::class.java,
        )!!

        jdbcTemplate.update(
            """
            INSERT INTO `option` (option_group_id, name, extra_price, entity_status, created_at, updated_at)
            VALUES (?, '기본 샷', 0, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
            optionGroup1Id,
        )
        jdbcTemplate.update(
            """
            INSERT INTO `option` (option_group_id, name, extra_price, entity_status, created_at, updated_at)
            VALUES (?, '오트 밀크', 700, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
            optionGroup2Id,
        )

        jdbcTemplate.update(
            """
            INSERT INTO menu_option_group (menu_id, option_group_id, entity_status, created_at, updated_at)
            VALUES (?, ?, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
            menu1Id,
            optionGroup1Id,
        )
        jdbcTemplate.update(
            """
            INSERT INTO menu_option_group (menu_id, option_group_id, entity_status, created_at, updated_at)
            VALUES (?, ?, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
            menu2Id,
            optionGroup2Id,
        )
    }

    @Test
    @DisplayName("관리자 메뉴-옵션 그룹 매핑 변경 시 트랜잭션 커밋 후에만 Redis 캐시가 무효화되고, 재조회 시 변경된 옵션이 반영된다")
    fun updateMenuOptionGroups_evictsRedisCacheOnlyAfterCommit() {
        // given: 메뉴 상세 조회로 Redis 캐시 적재
        val initial = menuService.getMenu(menu1Id)
        assertThat(initial.optionGroups).extracting<String> { it.name }.containsExactly("샷 선택")
        val redisKey = "${CacheConfig.MENU_DETAIL_CACHE}::$menu1Id"
        assertThat(redisStore).containsKey(redisKey)

        // when: 외부 트랜잭션 안에서 수정 호출 -> 커밋 전에는 Redis 캐시가 아직 남아 있어야 함
        val txTemplate = TransactionTemplate(transactionManager)
        txTemplate.executeWithoutResult {
            adminMenuService.updateMenuOptionGroups(menu1Id, listOf(optionGroup2Id))
            assertThat(redisStore).containsKey(redisKey)
        }

        // then: 커밋 완료 직후 Redis 키 삭제 및 재조회 시 새 옵션 그룹 반영
        assertThat(redisStore).doesNotContainKey(redisKey)

        val refreshed = menuService.getMenu(menu1Id)
        assertThat(refreshed.optionGroups).extracting<String> { it.name }.containsExactly("우유 변경")
        assertThat(refreshed.options).extracting<String> { it.name }.containsExactly("오트 밀크")
    }

    @Test
    @DisplayName("관리자 메뉴-옵션 그룹 매핑 변경 트랜잭션이 롤백되면 기존 Redis 캐시는 무효화되지 않고 유지된다")
    fun updateMenuOptionGroups_preservesRedisCacheOnRollback() {
        // given
        menuService.getMenu(menu1Id)
        val redisKey = "${CacheConfig.MENU_DETAIL_CACHE}::$menu1Id"
        assertThat(redisStore).containsKey(redisKey)

        // when: 트랜잭션 롤백 유도
        val txTemplate = TransactionTemplate(transactionManager)
        txTemplate.executeWithoutResult { status ->
            adminMenuService.updateMenuOptionGroups(menu1Id, listOf(optionGroup2Id))
            status.setRollbackOnly()
        }

        // then: 롤백되었으므로 Redis 키가 그대로 유지됨
        assertThat(redisStore).containsKey(redisKey)
        val cached = menuService.getMenu(menu1Id)
        assertThat(cached.optionGroups).extracting<String> { it.name }.containsExactly("샷 선택")
    }

    @Test
    @DisplayName("관리자 신규 옵션 추가 시 해당 옵션 그룹을 참조하는 메뉴 캐시만 커밋 후 무효화되고 무관한 메뉴 캐시는 유지된다")
    fun createOption_evictsOnlyLinkedMenuCachesAfterCommit() {
        // given: 두 메뉴 모두 Redis 캐시 적재
        val initialMenu1 = menuService.getMenu(menu1Id)
        assertThat(initialMenu1.options).extracting<String> { it.name }.containsExactly("기본 샷")
        menuService.getMenu(menu2Id)

        val menu1Key = "${CacheConfig.MENU_DETAIL_CACHE}::$menu1Id"
        val menu2Key = "${CacheConfig.MENU_DETAIL_CACHE}::$menu2Id"
        assertThat(redisStore).containsKeys(menu1Key, menu2Key)

        // when: optionGroup1(메뉴 1에 연결)에 신규 옵션 추가
        val txTemplate = TransactionTemplate(transactionManager)
        txTemplate.executeWithoutResult {
            adminMenuService.createOption(optionGroup1Id, "디카페인 변경", 500L)
            // 커밋 전에는 두 캐시 모두 유지
            assertThat(redisStore).containsKeys(menu1Key, menu2Key)
        }

        // then: 커밋 후 메뉴 1 캐시만 삭제되고 무관한 메뉴 2 캐시는 유지됨
        assertThat(redisStore).doesNotContainKey(menu1Key)
        assertThat(redisStore).containsKey(menu2Key)

        val refreshedMenu1 = menuService.getMenu(menu1Id)
        assertThat(refreshedMenu1.options).extracting<String> { it.name }
            .containsExactlyInAnyOrder("기본 샷", "디카페인 변경")
    }

    @Test
    @DisplayName("limitedMenuPolicies 캐시는 Redis JSON 직렬화·역직렬화 왕복 후에도 LimitedMenuPolicy 도메인 타입을 유지한다")
    fun limitedMenuPolicies_preservesDomainTypeOnRedisCacheHit() {
        // given
        cacheManager.getCache(CacheConfig.LIMITED_MENU_POLICIES_CACHE)?.clear()
        jdbcTemplate.update(
            """
            INSERT INTO limited_menu (menu_id, total_quantity, sold_quantity, max_purchase_per_user, entity_status, created_at, updated_at)
            VALUES (?, 100, 0, 2, 'ACTIVE', NOW(), NOW())
            """.trimIndent(),
            menu1Id,
        )

        // when: 1회차 캐시 적재 -> 2회차 Redis 역직렬화 히트
        val first = limitedMenuFinder.getAllActivePolicies()
        val second = limitedMenuFinder.getAllActivePolicies()

        // then: LinkedHashMap이 아닌 LimitedMenuPolicy 인스턴스로 정상 복원
        assertThat(first).containsExactly(LimitedMenuPolicy(menuId = menu1Id, maxPurchasePerUser = 2))
        assertThat(second).containsExactly(LimitedMenuPolicy(menuId = menu1Id, maxPurchasePerUser = 2))
        assertThat(second.first()).isInstanceOf(LimitedMenuPolicy::class.java)
    }

    @TestConfiguration
    class InMemoryRedisCacheTestConfig {

        @Bean
        fun inMemoryRedisStore(): ConcurrentHashMap<String, ByteArray> = ConcurrentHashMap()

        @Bean
        @Primary
        fun redisConnectionFactory(store: ConcurrentHashMap<String, ByteArray>): RedisConnectionFactory {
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
    }
}
