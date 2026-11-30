package com.coffee.gu.architecture

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.domain.JavaModifier
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.ArchCondition
import com.tngtech.archunit.lang.ConditionEvents
import com.tngtech.archunit.lang.SimpleConditionEvent
import com.tngtech.archunit.lang.conditions.ArchConditions.be
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ArchitectureTest {

    private lateinit var importedClasses: JavaClasses

    // 각 모듈의 소스 위치 판별 Predicate (non-null Boolean 반환으로 플랫폼 타입 경고 제거)
    private val resideInCoreDomain = DescribedPredicate.describe<JavaClass>("reside in core-domain module") { javaClass ->
        val uri = javaClass.source.orElse(null)?.uri?.toString() ?: ""
        uri.contains("core/core-domain") || uri.contains("core-domain")
    }

    private val resideInCoreApi = DescribedPredicate.describe<JavaClass>("reside in core-api module") { javaClass ->
        val uri = javaClass.source.orElse(null)?.uri?.toString() ?: ""
        uri.contains("core/core-api") || uri.contains("core-api")
    }

    private val resideInDbCore = DescribedPredicate.describe<JavaClass>("reside in storage:db-core module") { javaClass ->
        val uri = javaClass.source.orElse(null)?.uri?.toString() ?: ""
        uri.contains("storage/db-core") || uri.contains("db-core")
    }

    private val resideInAdminApi = DescribedPredicate.describe<JavaClass>("reside in admin-api module") { javaClass ->
        val uri = javaClass.source.orElse(null)?.uri?.toString() ?: ""
        uri.contains("admin-api")
    }

    private val resideInPartnerApi = DescribedPredicate.describe<JavaClass>("reside in partner-api module") { javaClass ->
        val uri = javaClass.source.orElse(null)?.uri?.toString() ?: ""
        uri.contains("partner-api")
    }

    private val resideInStoreDeviceApi = DescribedPredicate.describe<JavaClass>("reside in store-device-api module") { javaClass ->
        val uri = javaClass.source.orElse(null)?.uri?.toString() ?: ""
        uri.contains("store-device-api")
    }

    private val resideInDeliveryWebhookApi = DescribedPredicate.describe<JavaClass>("reside in delivery-webhook-api module") { javaClass ->
        val uri = javaClass.source.orElse(null)?.uri?.toString() ?: ""
        uri.contains("delivery-webhook-api")
    }

    private val resideInPaymentWebhookApi = DescribedPredicate.describe<JavaClass>("reside in payment-webhook-api module") { javaClass ->
        val uri = javaClass.source.orElse(null)?.uri?.toString() ?: ""
        uri.contains("payment-webhook-api")
    }

    private val resideInEntryPointModules = resideInCoreApi
        .or(resideInPartnerApi)
        .or(resideInStoreDeviceApi)
        .or(resideInDeliveryWebhookApi)
        .or(resideInPaymentWebhookApi)

    private val isLogicLayer = DescribedPredicate.describe<JavaClass>("be in logic layer") { javaClass ->
        val name = javaClass.simpleName
        name.endsWith("Manager") || name.endsWith("Finder") || name.endsWith("Reader") ||
            name.endsWith("Validator") || name.endsWith("Preparer") || name.endsWith("Completer") ||
            name.endsWith("Rollbacker") || name.endsWith("Processor") || name.endsWith("Handler") ||
            name.endsWith("Executor") || name.endsWith("Recorder") || name.endsWith("TxHandler")
    }

    @BeforeAll
    fun setup() {
        importedClasses = ClassFileImporter()
            .withImportOption(ImportOption.DoNotIncludeTests())
            .importPackages("com.coffee.gu")
    }

    @Test
    @DisplayName("[규칙 1] core-domain 모듈은 Spring 및 JPA/Hibernate 프레임워크에 전혀 의존하지 않아야 한다 (순수 도메인 원칙)")
    fun coreDomainShouldNotDependOnSpringOrJpa() {
        noClasses()
            .that(resideInCoreDomain)
            .should().dependOnClassesThat().resideInAnyPackage(
                "org.springframework..",
                "jakarta.persistence..",
                "org.hibernate.."
            )
            .because("도메인 모델과 도메인 Repository 인터페이스는 특정 프레임워크나 ORM 기술에 종속되지 않는 순수한 코틀린 클래스여야 합니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 2] 진입점 API 모듈(core-api, partner-api, delivery-webhook-api, payment-webhook-api)은 storage:db-core 모듈의 구현체에 직접 의존하지 않아야 한다 (DIP 원칙)")
    fun coreApiShouldNotDependOnDbCore() {
        noClasses()
            .that(resideInEntryPointModules)
            .should().dependOnClassesThat(resideInDbCore)
            .because("진입점 API 모듈은 DIP(의존 역전 원칙)에 따라 오직 core-domain의 Repository 인터페이스만 참조해야 하며, db-core의 JPA 구현체나 Entity를 직접 의존할 수 없습니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 3] core-domain 모듈은 상위 계층인 API 모듈 및 storage:db-core에 의존하지 않아야 한다 (단방향 의존성)")
    fun coreDomainShouldNotDependOnUpperModules() {
        noClasses()
            .that(resideInCoreDomain)
            .should().dependOnClassesThat(resideInEntryPointModules.or(resideInDbCore))
            .because("도메인 레이어는 시스템의 핵심 비즈니스 로직을 담는 최하위 순수 계층이므로 상위 계층인 API나 인프라 레이어를 역참조할 수 없습니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 4] JPA 엔티티(@Entity) 및 JpaRepository는 storage:db-core 및 admin-api 내부에만 위치해야 한다 (인프라 은닉)")
    fun jpaEntitiesAndRepositoriesShouldResideOnlyInStorage() {
        classes()
            .that().areAnnotatedWith("jakarta.persistence.Entity")
            .should(be(resideInDbCore.or(resideInAdminApi)))
            .because("JPA Entity는 데이터 영속성 계층(db-core, admin-api)에만 은닉되어야 하며 core-domain이나 core-api에 선언되어서는 안 됩니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 5] 진입점 API 모듈의 Service 계층은 db-core의 Entity나 JpaRepository를 참조하거나 노출하지 않아야 한다")
    fun servicesShouldNotExposeOrDependOnEntities() {
        noClasses()
            .that(resideInEntryPointModules).and().haveSimpleNameEndingWith("Service")
            .should().dependOnClassesThat().haveSimpleNameEndingWith("Entity")
            .orShould().dependOnClassesThat().haveSimpleNameEndingWith("JpaRepository")
            .because("Service 계층은 Domain Model과 Domain Repository 인터페이스만을 다루어야 합니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 6] 패키지 간 순환 참조가 존재하지 않아야 한다 (Cycle-Free Architecture)")
    fun packagesShouldBeFreeOfCycles() {
        slices().matching("com.coffee.gu.(*)..")
            .should().beFreeOfCycles()
            .because("하위 패키지 간의 상호 순환 참조는 유지보수성과 확장성을 저해합니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 7] Business Layer(Service)는 다른 Service를 직접 참조하지 않아야 한다 (동일 레이어 참조 금지)")
    fun servicesShouldNotDependOnOtherServices() {
        noClasses()
            .that(resideInEntryPointModules).and().haveSimpleNameEndingWith("Service")
            .should(object : ArchCondition<JavaClass>("depend on another Service") {
                override fun check(item: JavaClass, events: ConditionEvents) {
                    item.directDependenciesFromSelf.forEach { dep ->
                        val target = dep.targetClass
                        if (target.simpleName.endsWith("Service") && target.name != item.name) {
                            val message = "${item.name}이 다른 Service(${target.name})를 참조합니다. 비즈니스 레이어 간 상호 참조는 금지됩니다."
                            events.add(SimpleConditionEvent.violated(dep, message))
                        }
                    }
                }
            })
            .because("비즈니스 레이어(Service) 간에는 서로 직접 참조할 수 없으며, 도메인 로직 공유 및 협력은 Logic Layer(*Manager, *Finder, *Handler 등)를 통해 이루어져야 합니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 8] Logic Layer(*Manager, *Finder, *Reader 등)는 상위 Business Layer(Service)를 역참조하지 않아야 한다 (역류 금지)")
    fun logicLayerShouldNotDependOnServices() {
        noClasses()
            .that(resideInEntryPointModules.and(isLogicLayer))
            .should().dependOnClassesThat().haveSimpleNameEndingWith("Service")
            .because("하위 레이어인 Logic Layer는 상위 레이어인 Business Layer(Service)를 역참조할 수 없습니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 9] Presentation Layer(Controller)는 Business Layer(Service)를 건너뛰고 Logic Layer나 Repository를 직접 참조하지 않아야 한다 (건너뛰기 금지)")
    fun controllersShouldNotSkipBusinessLayer() {
        noClasses()
            .that(resideInEntryPointModules).and().haveSimpleNameEndingWith("Controller")
            .should().dependOnClassesThat(isLogicLayer)
            .orShould().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
            .because("Presentation Layer(Controller)는 Business Layer(Service)를 건너뛰고 하위 Logic Layer나 Data Access Layer를 직접 참조할 수 없습니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 10] 진입점 API 모듈(core-api, partner-api, store-device-api, delivery-webhook-api, payment-webhook-api)은 서로 직접 참조하지 않고 독립성을 유지해야 한다 (진입점 모듈 격리)")
    fun coreApiAndPartnerApiShouldBeIsolatedFromEachOther() {
        noClasses()
            .that(resideInCoreApi)
            .should().dependOnClassesThat(resideInPartnerApi.or(resideInStoreDeviceApi).or(resideInDeliveryWebhookApi).or(resideInPaymentWebhookApi))
            .because("고객용 API(core-api)는 타 진입점 모듈에 의존해서는 안 되며, 도메인 협력은 core-domain을 통해서만 이루어져야 합니다.")
            .check(importedClasses)

        noClasses()
            .that(resideInPartnerApi)
            .should().dependOnClassesThat(resideInCoreApi.or(resideInStoreDeviceApi).or(resideInDeliveryWebhookApi).or(resideInPaymentWebhookApi))
            .because("점주 전용 파트너 모듈(partner-api)은 타 진입점 모듈에 의존해서는 안 되며, 도메인 협력은 core-domain을 통해서만 이루어져야 합니다.")
            .check(importedClasses)

        noClasses()
            .that(resideInStoreDeviceApi)
            .should().dependOnClassesThat(resideInCoreApi.or(resideInPartnerApi).or(resideInDeliveryWebhookApi).or(resideInPaymentWebhookApi))
            .because("매장 고정 기기 API 모듈(store-device-api)은 타 진입점 모듈에 의존해서는 안 되며, 도메인 협력은 core-domain을 통해서만 이루어져야 합니다.")
            .check(importedClasses)

        noClasses()
            .that(resideInDeliveryWebhookApi)
            .should().dependOnClassesThat(resideInCoreApi.or(resideInPartnerApi).or(resideInStoreDeviceApi).or(resideInPaymentWebhookApi))
            .because("배달 웹훅 전용 어댑터 모듈(delivery-webhook-api)은 타 진입점 모듈에 의존해서는 안 되며, 도메인 협력은 core-domain을 통해서만 이루어져야 합니다.")
            .check(importedClasses)

        noClasses()
            .that(resideInPaymentWebhookApi)
            .should().dependOnClassesThat(resideInCoreApi.or(resideInPartnerApi).or(resideInStoreDeviceApi).or(resideInDeliveryWebhookApi))
            .because("결제 웹훅 전용 어댑터 모듈(payment-webhook-api)은 타 진입점 모듈에 의존해서는 안 되며, 도메인 협력은 core-domain을 통해서만 이루어져야 합니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 11] JPA 엔티티(@Entity)는 @ManyToOne, @OneToOne, @OneToMany, @ManyToMany 직접 객체 참조를 금지하고 ID 참조만 사용한다")
    fun jpaEntitiesShouldNotUseDirectAssociationMappings() {
        val forbiddenAnnotations = setOf(
            "jakarta.persistence.ManyToOne",
            "jakarta.persistence.OneToOne",
            "jakarta.persistence.OneToMany",
            "jakarta.persistence.ManyToMany",
        )

        classes()
            .that().areAnnotatedWith("jakarta.persistence.Entity")
            .should(object : ArchCondition<JavaClass>("not use JPA direct association annotations") {
                override fun check(item: JavaClass, events: ConditionEvents) {
                    item.fields.forEach { field ->
                        field.annotations
                            .filter { it.rawType.name in forbiddenAnnotations }
                            .forEach { annotation ->
                                events.add(
                                    SimpleConditionEvent.violated(
                                        field,
                                        "${item.simpleName}.${field.name}에 금지된 연관관계 어노테이션 @${annotation.rawType.simpleName}이 사용되었습니다. ID 참조를 사용하세요.",
                                    ),
                                )
                            }
                    }
                    item.methods.forEach { method ->
                        method.annotations
                            .filter { it.rawType.name in forbiddenAnnotations }
                            .forEach { annotation ->
                                events.add(
                                    SimpleConditionEvent.violated(
                                        method,
                                        "${item.simpleName}.${method.name}()에 금지된 연관관계 어노테이션 @${annotation.rawType.simpleName}이 사용되었습니다. ID 참조를 사용하세요.",
                                    ),
                                )
                            }
                    }
                }
            })
            .because("JPA 엔티티 간 직접 객체 참조(@ManyToOne/@OneToOne/@OneToMany/@ManyToMany) 대신 식별자(ID) 참조를 사용해야 합니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 12] 도메인·API·Repository 계층은 java.util.Optional 대신 Kotlin Nullable(T?) 및 findByIdOrNull을 사용한다")
    fun shouldNotUseJavaOptionalInKotlinModules() {
        noClasses()
            .that(resideInCoreDomain.or(resideInEntryPointModules).or(resideInDbCore))
            .should().dependOnClassesThat().haveFullyQualifiedName("java.util.Optional")
            .because("도메인 모델, Service, Repository 계층에서는 java.util.Optional 대신 Kotlin Nullable(T?)과 findByIdOrNull()을 사용해야 합니다.")
            .check(importedClasses)
    }

    @Test
    @DisplayName("[규칙 13] *Finder, *Manager, *Repository 계층에는 프로덕션 코드에서 호출되지 않는 미사용 public 메서드가 없어야 한다")
    fun finderManagerAndRepositoryShouldNotHaveUnusedPublicMethods() {
        val objectMethodNames = setOf("equals", "hashCode", "toString")
        val frameworkEntryAnnotations = setOf(
            "org.springframework.context.event.EventListener",
            "org.springframework.transaction.event.TransactionalEventListener",
            "org.springframework.kafka.annotation.KafkaListener",
            "org.springframework.scheduling.annotation.Scheduled",
            "jakarta.annotation.PostConstruct",
            "jakarta.annotation.PreDestroy",
        )
        // DIP 준수 하에 core-api 통합 테스트가 마스터 데이터를 적재하기 위해 호출하는 Repository 저장 메서드만 명시 허용
        // (*Finder, *Manager는 예외 0건)
        val testFixtureOnlyRepositoryMethods = setOf(
            "StoreRepository.save",
            "ExternalMenuMappingRepository.saveAll",
            "IngredientRepository.saveAll",
            "MenuRecipeRepository.saveAll",
        )

        val isUnusedMethodAuditTarget = DescribedPredicate.describe<JavaClass>("be a *Finder, *Manager, or domain *Repository") { javaClass ->
            val name = javaClass.simpleName
            val isDomainRepository = javaClass.isInterface &&
                name.endsWith("Repository") &&
                !name.endsWith("JpaRepository") &&
                (resideInCoreDomain.test(javaClass) || javaClass.source.orElse(null)?.uri?.toString()?.contains("support/event") == true)
            val isFinderOrManager = !javaClass.isInterface &&
                (name.endsWith("Finder") || name.endsWith("Manager")) &&
                resideInEntryPointModules.test(javaClass)
            isDomainRepository || isFinderOrManager
        }

        classes()
            .that(isUnusedMethodAuditTarget)
            .should(object : ArchCondition<JavaClass>("have no unused public methods") {
                override fun check(item: JavaClass, events: ConditionEvents) {
                    val superTypeMethodSignatures = collectSuperTypeMethodSignatures(item)

                    item.methods
                        .filter { method ->
                            method.modifiers.contains(JavaModifier.PUBLIC) &&
                                !method.modifiers.contains(JavaModifier.SYNTHETIC) &&
                                !method.modifiers.contains(JavaModifier.BRIDGE) &&
                                !method.name.contains("$") &&
                                method.name !in objectMethodNames &&
                                method.annotations.none { it.rawType.name in frameworkEntryAnnotations } &&
                                "${item.simpleName}.${method.name}" !in testFixtureOnlyRepositoryMethods &&
                                signatureOf(method) !in superTypeMethodSignatures
                        }
                        .forEach { method ->
                            if (!hasProductionCaller(item, method)) {
                                events.add(
                                    SimpleConditionEvent.violated(
                                        method,
                                        "${item.simpleName}.${method.name}(${method.rawParameterTypes.joinToString { it.simpleName }})는 프로덕션 코드에서 호출되지 않는 미사용 메서드입니다.",
                                    ),
                                )
                            }
                        }
                }
            })
            .because("호출자가 없는 *Finder/*Manager/*Repository 메서드는 데드 코드이므로 즉시 삭제해야 합니다.")
            .check(importedClasses)
    }

    private fun collectSuperTypeMethodSignatures(item: JavaClass): Set<String> {
        val signatures = mutableSetOf<String>()
        item.allRawInterfaces.forEach { iface ->
            iface.methods.forEach { signatures.add(signatureOf(it)) }
        }
        item.allRawSuperclasses
            .filter { it.name != Any::class.java.name && it.name != "java.lang.Object" }
            .forEach { superClass ->
                superClass.methods.forEach { signatures.add(signatureOf(it)) }
            }
        return signatures
    }

    private fun signatureOf(method: JavaMethod): String {
        val params = method.rawParameterTypes.joinToString(",") { it.name }
        return "${method.name}($params)"
    }

    private fun hasProductionCaller(owner: JavaClass, method: JavaMethod): Boolean {
        val defaultBridgeName = "${method.name}\$default"
        val directCallers = method.callsOfSelf.filter { call ->
            !(call.originOwner == owner && call.origin.name == defaultBridgeName)
        }
        if (directCallers.isNotEmpty()) return true

        val defaultBridgeCallers = owner.methods
            .filter { it.name == defaultBridgeName }
            .flatMap { it.callsOfSelf }
        if (defaultBridgeCallers.isNotEmpty()) return true

        return owner.subclasses.any { sub ->
            sub.methods
                .filter { signatureOf(it) == signatureOf(method) }
                .any { subMethod -> subMethod.callsOfSelf.isNotEmpty() }
        }
    }
}
