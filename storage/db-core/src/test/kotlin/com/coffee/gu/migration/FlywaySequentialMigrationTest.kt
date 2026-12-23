package com.coffee.gu.migration

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class FlywaySequentialMigrationTest {

    @Test
    @DisplayName("V1~V9 적용 후 V10 스크립트를 추가하여 migrate()를 재실행하면 flyway_schema_history에 순차적으로 기록된다")
    fun testSequentialMigration() {
        val config = HikariConfig().apply {
            jdbcUrl = "jdbc:h2:mem:seq_flyway_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
            username = "sa"
            password = ""
            driverClassName = "org.h2.Driver"
        }
        val dataSource = HikariDataSource(config)
        val jdbcTemplate = JdbcTemplate(dataSource)

        // 1. 기본 프로덕션 마이그레이션(classpath:db/migration -> V1~V9)으로 1차 실행
        val flywayV1ToV9 = Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .load()

        val v1ToV9Result = flywayV1ToV9.migrate()
        assertThat(v1ToV9Result.migrationsExecuted).isEqualTo(9)

        // V1~V9 실행 직후 flyway_schema_history 검증
        val initialMigrations = jdbcTemplate.queryForList("SELECT installed_rank, version, description, type, script, success FROM \"flyway_schema_history\" WHERE \"version\" IS NOT NULL ORDER BY installed_rank")
        assertThat(initialMigrations).hasSize(9)
        assertThat(initialMigrations[0]["version"]).isEqualTo("1")
        assertThat(initialMigrations[0]["description"]).isEqualTo("init schema")
        assertThat(initialMigrations[1]["version"]).isEqualTo("2")
        assertThat(initialMigrations[1]["description"]).isEqualTo("add limited coupon")
        assertThat(initialMigrations[2]["version"]).isEqualTo("3")
        assertThat(initialMigrations[2]["description"]).isEqualTo("add limited menu")
        assertThat(initialMigrations[3]["version"]).isEqualTo("4")
        assertThat(initialMigrations[3]["description"]).isEqualTo("add ingredient and recipe")
        assertThat(initialMigrations[4]["version"]).isEqualTo("5")
        assertThat(initialMigrations[4]["description"]).isEqualTo("drop ingredient stock quantity")
        assertThat(initialMigrations[5]["version"]).isEqualTo("6")
        assertThat(initialMigrations[5]["description"]).isEqualTo("add webhook idempotency and menu mapping")
        assertThat(initialMigrations[6]["version"]).isEqualTo("7")
        assertThat(initialMigrations[6]["description"]).isEqualTo("add store device")
        assertThat(initialMigrations[7]["version"]).isEqualTo("8")
        assertThat(initialMigrations[7]["description"]).isEqualTo("replace issued coupon unique with issue key")
        assertThat(initialMigrations[8]["version"]).isEqualTo("9")
        assertThat(initialMigrations[8]["description"]).isEqualTo("add financial reliability structures")
        println("=== [1차 마이그레이션 직후 flyway_schema_history (V1~V9 적용)] ===")
        initialMigrations.forEach { println(it) }

        // 2. V10 스크립트가 추가된 위치(classpath:db/migration_seq_test)를 추가하여 2차 순차 마이그레이션 실행
        val flywayV10 = Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration", "classpath:db/migration_seq_test")
            .load()

        val v10Result = flywayV10.migrate()
        assertThat(v10Result.migrationsExecuted).isEqualTo(1) // V1~V9는 이미 실행되었으므로 V10 1개만 실행됨!

        // V10 실행 직후 flyway_schema_history 검증
        val subsequentMigrations = jdbcTemplate.queryForList("SELECT installed_rank, version, description, type, script, success FROM \"flyway_schema_history\" WHERE \"version\" IS NOT NULL ORDER BY installed_rank")
        assertThat(subsequentMigrations).hasSize(10)
        assertThat(subsequentMigrations[9]["version"]).isEqualTo("10")
        assertThat(subsequentMigrations[9]["description"]).isEqualTo("add store test memo")
        println("=== [2차 마이그레이션 직후 flyway_schema_history (V1~V10 순차 누적)] ===")
        subsequentMigrations.forEach { println(it) }

        // V10에 의해 실제로 컬럼이 추가되었는지 검증 (예: store 테이블에 test_memo 추가)
        val columnCheck = jdbcTemplate.queryForList("SELECT test_memo FROM store")
        assertThat(columnCheck).isNotNull

        // Flyway API 상태 객체 검증
        val current = flywayV10.info().current()
        assertThat(current?.version?.version).isEqualTo("10")
        assertThat(current?.description).isEqualTo("add store test memo")
        assertThat(current?.state?.isApplied).isTrue()
    }
}
