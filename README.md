# ☕ GU Coffee (`gu-coffee`)

> Kotlin 2.1 & Spring Boot 4.0 기반의 커피 주문·결제 멀티 모듈 시스템

---

## 📌 목차
- [1. 프로젝트 개요](#1-프로젝트-개요)
- [2. 멀티 모듈 아키텍처](#2-멀티-모듈-아키텍처)
- [3. 핵심 엔지니어링 & 시스템 신뢰성 설계](#3-핵심-엔지니어링--시스템-신뢰성-설계)
- [4. 기술 스택](#4-기술-스택)
- [5. 주요 도메인 기능](#5-주요-도메인-기능)
- [6. API 엔드포인트](#6-api-엔드포인트)
- [7. 빌드 및 실행 가이드](#7-빌드-및-실행-가이드)

---

<a name="1-프로젝트-개요"></a>
## 1. 프로젝트 개요

`gu-coffee`는 프랜차이즈 주문·결제 환경을 기반으로 한 학습 및 아키텍처 탐구 프로젝트입니다.  
도메인 간 물리적 경계를 분리하고 동시성 제어, 분산 환경에서의 장애 격리 및 보상 트랜잭션을 실무 수준의 객관적 엔지니어링 관점에서 설계·검증하는 데 초점을 맞추고 있습니다.

---

<a name="2-멀티-모듈-아키텍처"></a>
## 2. 멀티 모듈 아키텍처

단일 배포 단위로 실행되지만 내부 도메인 간의 물리적·논리적 경계를 엄격히 분리한 **모듈러 모놀리스** 아키텍처를 채택했습니다.  
도메인 모듈을 중앙에 두고 **`API (core-api) ──► Domain (core-domain) ◄── DB (db-core)`** 방향으로 의존성이 수렴하는 의존성 역전 원칙(DIP)을 적용하여, 향후 특정 도메인을 독립 서비스로 분리할 수 있는 구조적 확장성을 확보했습니다.

<details>
<summary><b>모듈 구성 트리 펼치기</b></summary>

```text
gu-coffee
├── 🚀 coffee-server          # 메인 애플리케이션 실행 모듈 (Spring Boot Entry Point)
├── 🛠️ admin-api              # 본사 관리자 REST API (메뉴/옵션 등록 및 매핑)
├── 🏪 partner-api            # 점포 파트너 POS REST API (점주 인증·소유권 인가 및 매장별 원자재 품절 관리)
├── 🛵 delivery-webhook-api   # 외부 배달 플랫폼 B2B 주문 웹훅 어댑터 (IP·HMAC 검증, 외부 메뉴 매핑, 멱등성 보장)
├── 💳 payment-webhook-api    # PG 결제 웹훅 어댑터 (토스페이먼츠 가상계좌 입금 완료 및 상점관리자 직접 취소 상태·재고 동기화)
│
├── 🧠 core                   # 비즈니스 핵심 모듈 그룹
│   ├── core-api              # 사용자 REST API & 오케스트레이션 서비스 (core-domain에만 의존)
│   ├── core-domain           # 순수 비즈니스 모델, 영속성 포트, 도메인 이벤트 (외부 의존성 없음)
│   └── core-enum             # 공통 Enum 및 도메인 상수
│
├── 💾 storage                # 영속성 구현 모듈 그룹
│   └── db-core               # Spring Data JPA, QueryDSL 5.1, Entity, Repository 구현체
│
└── 🔌 support                # 공통 인프라 / 서포트 모듈 그룹
    ├── support-auth          # 인증/인가 주체 모델
    ├── support-error         # 비즈니스 예외 계층 및 공통 에러 타입
    ├── support-event         # 트랜잭셔널 아웃박스 이벤트 디스패처 및 이벤트 로그
    ├── support-lock          # Redisson 기반 분산 락 및 로컬 락 추상화
    ├── support-logging       # 분산 추적 로깅 모듈 (예정)
    ├── support-messaging     # Kafka Producer/Consumer 설정
    ├── support-monitoring    # 프로메테우스 메트릭 모니터링 (예정)
    ├── support-pagination    # 슬라이스/오프셋 페이징 유틸리티
    ├── support-pg            # Toss Payments PG 연동 및 WebClient 클라이언트
    └── support-web           # 공통 응답 포맷, 인증 리졸버, 게이트웨이 내부 토큰 검증 및 Web MVC 설정
```

</details>

---

<a name="3-핵심-엔지니어링--시스템-신뢰성-설계"></a>
## 3. 핵심 엔지니어링 & 시스템 신뢰성 설계

<details>
<summary><b>1. 결제 멱등성 보장 및 DB 커넥션 점유 최소화</b></summary>

- **문제 정의**: 외부 PG 승인 통신(평균 RTT 약 200ms) 구간을 DB 트랜잭션 내부에서 유지할 경우, 동시 요청 증가 시 DB 커넥션 점유 시간이 길어져 커넥션 풀 고갈 및 지연 발생.
- **해결 방안**:
  - `PaymentService.approve` 메서드를 Non-Transactional로 유지.
  - 비관적 락(`SELECT ... FOR UPDATE`)과 상태 전이(`READY -> PENDING_PG`)를 담당하는 `PaymentPreparer.prepare` 구간만 별도 트랜잭션으로 최소화.
  - 외부 PG 네트워크 I/O 호출 전에 커넥션을 즉시 풀에 반환하여 커넥션 점유 시간을 수 ms 단위로 단축.

</details>

<details>
<summary><b>2. 결제 승인 및 후처리 실패 대응 단계적 복구 파이프라인</b></summary>

- **문제 정의**:
  - 외부 PG 승인 요청 중 타임아웃 발생 시 실제 과금 여부를 알 수 없어 고아 결제가 발생할 위험이 존재.
  - 외부 PG 통신 예외와 내부 DB 후처리(`complete`) 예외의 경계가 분리되지 않으면, 미승인 건에 대해 불필요한 망취소나 아웃박스 취소 이벤트가 오발행되거나 일반 후처리 실패 시 동기 망취소가 누락될 수 있음.
- **해결 방안**:
  1. **승인 타임아웃 시 단건 상태 조회 격리**: 승인 API 예외 포착 시 PG 상태 조회(`getPGPayment`)만 단독으로 격리 호출하여 기승인(`DONE`) 여부를 먼저 판별.
  2. **상태별 정합성 분기**:
     - **기승인 확인**: PG에서 이미 승인된 상태라면 내부 완료(`complete`) 로직을 호출하여 정상 결제로 복구.
     - **미승인 확인**: 과금되지 않은 상태이므로 망취소 호출 없이 한정 메뉴 선점만 해제하고 DB 결제를 실패(`failProcess`)로 종결.
  3. **과금 위험 구간의 망취소 및 아웃박스 일원화**: 상태 조회 통신마저 실패한 경우, 선점 만료 시점에 이미 PG 승인이 완료된 경우, 그리고 PG 승인 직후 내부 DB 완료(`complete`) 처리 중 예외가 발생한 경우 모두 동일하게 선점 해제 후 동기 망취소(`cancelPayment`)를 우선 시도하며, 망취소가 성공하면 DB 실패 처리로 즉시 종결하고 망취소마저 실패한 경우에만 트랜잭셔널 아웃박스에 `CancelEvent`를 적재하여 비동기 재시도를 위임.

</details>

<details>
<summary><b>3. FOR UPDATE SKIP LOCKED 기반 분산 복구 파이프라인</b></summary>

- **문제 정의**:
  - ShedLock 기반 단일 인스턴스 배치는 서버 대수와 무관하게 1대만 순차 처리하므로 지연 결제 적체 시 복구 완료까지 오랜 시간 소요.
  - 복구 배치가 일반 고객의 주문/결제와 동일한 DB 커넥션 풀을 공유하므로 커넥션 독점 방지 필요.
- **해결 방안**:
  - 1회 처리량을 20건(`LIMIT = 20`)으로 제한하여 사용자 트래픽 영향도를 최소화.
  - 행 단위 비차단 락인 `FOR UPDATE SKIP LOCKED`를 적용하여, 다중 인스턴스 환경에서 락 경합 없이 각 서버가 잔여 고립 결제(`PENDING_PG`)를 병렬로 즉시 복구하도록 설계.

</details>

<details>
<summary><b>4. Transactional Outbox 및 Kafka 기반 비동기 이벤트 파이프라인</b></summary>

- **문제 정의**:
  - 순수 인메모리 비동기 이벤트(`@Async`)만 사용할 경우, DB 트랜잭션 커밋 직후 비동기 스레드가 작업을 완료하기 전에 프로세스가 종료·재시작되면 메모리에 머물던 이벤트가 증발하여 후속 도메인 처리가 유실됨.
  - 또한 단일 서버 스레드 풀이나 단순 폴링 스케줄러만으로는 다중 스레드 경합 시 동일 유저의 이벤트 처리 순서가 역전될 수 있으며, 트래픽 급증 시 소비 처리량만 독립적으로 수평 확장하기 어려움.
- **해결 방안 (역할 분리)**:
  - **Transactional Outbox (`event_log`)를 통한 유실 방지**:
    - 결제 완료(`PaymentCompleter` $\to$ `PaymentApprovedEvent`)와 스탬프 적립(`StampRewardManager` $\to$ `StampEarnEvent`) 두 구간 모두 도메인 상태 변경과 동일한 DB 트랜잭션 내에서 `event_log` 테이블에 `PENDING`(`is_published = false`) 레코드를 원자적으로 함께 커밋.
    - 평상시에는 `@TransactionalEventListener(phase = AFTER_COMMIT)`와 `@Async`를 통해 지연 없이 즉시 후속 처리를 트리거하고, 메모리에 머무는 동안 프로세스가 종료되거나 예외가 발생하더라도 `InternalEventRecoveryScheduler`가 DB의 미발행 레코드를 조회하여 재발행함으로써 최소 1회 이상 전달 보장. (스케줄러는 단순 재발행만 수행하며, 실제 소비 로직 완료 시점에만 `SUCCESS` 상태로 전이)
  - **Kafka를 통한 순서 보장, 멱등성 방어 및 장애 격리(DLT)**:
    - **유저별 단일 파티션 라우팅**: 유저 식별자(`principal.key`)를 파티션 키로 지정하여, 동일 유저의 스탬프 적립 이벤트가 항상 동일 파티션에 순서대로 적재되도록 보장.
    - **수동 오프셋 제어 및 멀티 파티션 병렬 소비**: `enable.auto.commit = false`와 `AckMode.RECORD`를 설정하여 레코드 단위 비즈니스 로직이 정상 처리된 후에만 오프셋을 커밋하며, 토픽 파티션 3개와 리스너 동시성(`concurrency = 3`)으로 파티션을 1:1 전담 처리.
    - **다중 계층 멱등성 방어**: DB 트랜잭션 커밋 직후 ~ Kafka 오프셋 커밋 직전 장애로 인한 재수신이나 동시성 경합 시 중복 보상이 지급되지 않도록, Outbox 이벤트 ID(`eventId`) 완료 상태 가드, 사용자별 스탬프 비관적 락(`FOR UPDATE`), DB Unique 제약조건으로 중복 처리를 차단.
    - **재시도 및 DLT 격리**: 컨슈머 처리 중 일시적 예외 발생 시 `DefaultErrorHandler`(`FixedBackOff` 1초 간격 최대 3회 재시도)를 수행하고, 최종 실패한 메시지는 `DeadLetterPublishingRecoverer`를 통해 `.dlt` 토픽(`coffee.stamp.earn.v1.dlt`)으로 격리 발행하여 파티션 소비 지연을 방지.
    - **EmbeddedKafka E2E 검증**: 임베디드 카프카 브로커 환경에서 정상 소비, 중복 발행 시 멱등성 처리, 예외 발생 시 3회 재시도 후 DLT 격리 발행까지 E2E 통합 테스트 검증 완료.

```mermaid
sequenceDiagram
    participant Payment as PaymentCompleter
    participant Outbox as DB (event_log)
    participant ApprovedListener as PaymentApprovedEventListener
    participant Reward as StampRewardManager
    participant StampListener as StampEventListener
    participant Kafka as Kafka Broker (Topic)
    participant Consumer as StampMessagingConsumer

    Payment->>Outbox: 1. 결제 완료 및 PaymentApprovedEvent 저장 (PENDING)
    Payment-->>ApprovedListener: 2. AFTER_COMMIT 비동기 호출 (메모리 유실 시 스케줄러가 Outbox 재발행)
    ApprovedListener->>Reward: 3. 스탬프 적립 (orderKey 멱등 검증)
    Reward->>Outbox: 4. PaymentApprovedEvent 완료(SUCCESS) 및 StampEarnEvent 저장 (PENDING)
    Reward-->>StampListener: 5. AFTER_COMMIT 비동기 호출 (메모리 유실 시 스케줄러가 Outbox 재발행)
    StampListener->>Kafka: 6. StampEarnEvent 발행 (Key: principal.key)
    Kafka->>Consumer: 7. 파티션별 전담 스레드 수신 (concurrency = 3)
    Consumer->>Outbox: 8. 리워드 쿠폰 발급 및 StampEarnEvent 완료(SUCCESS)
```

</details>

<details>
<summary><b>5. 도메인 간 트랜잭션 분리 및 장애 격리</b></summary>

- **문제 정의**: 결제 완료 트랜잭션 내부에 부가 기능(스탬프 적립 및 리워드 쿠폰 발급)이 동기로 묶여 있을 경우, 스탬프 테이블 락이나 일시적 장애로 인해 정상 승인된 결제 전체가 롤백되는 결합 문제 발생.
- **해결 방안**:
  - 결제 코어와 마케팅 리워드의 트랜잭션 수명주기를 분리.
  - `PaymentCompleter`는 결제 승인 확정과 `PaymentApprovedEvent` 아웃박스 기록까지만 단일 트랜잭션으로 커밋하고, 실제 스탬프 적립과 카프카 발행은 커밋 이후 별도 비동기 트랜잭션으로 격리.
  - 스탬프 적립 도중 DB 장애가 발생하더라도 결제 성공 상태는 롤백되지 않으며, 실패한 스탬프 적립은 아웃박스 복구 스케줄러를 통해 재시도되도록 구성.
  - ArchUnit 아키텍처 테스트를 통해 모든 `TransactionalEventListener`에 `fallbackExecution = true`가 선언되어 스케줄러 재발행(비-트랜잭션) 환경에서도 누락 없이 동작함을 지속 검증.

</details>

<details>
<summary><b>6. Redis Cache-Aside 및 Fail-Open 설계</b></summary>

- **문제 정의**:
  - 메뉴 상세 조회 시 4단계 연관 데이터 조회(Menu $\to$ MenuOptionGroup $\to$ OptionGroup $\to$ Option)와 매장별 메뉴 목록 조회 시 매번 발생하는 레시피·원자재 조회로 인해 결제·주문과 공유하는 DB 커넥션 풀 부담이 증가.
  - Spring Data Redis 4.0의 기본 `nonLockingRedisCacheWriter`는 `@Cacheable(sync = true)` 경로에서 락을 잡지 않으므로, 캐시 만료 시 다수 요청이 일시에 DB로 몰리는 캐시 스탬피드 발생.
  - Redis 장애나 타임아웃 시 런타임 예외가 전파되어 DB가 정상이어도 조회·관리자·점주 API가 실패할 위험.
  - `@Transactional` 내부에서 `@CacheEvict`가 커밋 전에 먼저 실행되면 커밋 직전 조회 요청이 구 데이터를 DB에서 읽어 캐시에 재적재하거나, 롤백 시에도 캐시가 삭제되는 정합성 문제 발생.
- **해결 방안**:
  - **Cache-Aside 패턴**: 조립된 메뉴 상세(TTL 1시간), 한정 메뉴 정책(TTL 10분), 매장별 품절 메뉴 집합(TTL 5분)을 Redis 기반 Cache-Aside로 서빙하며, `FailOpenCacheManager`가 `InitializingBean` 초기화를 위임해 캐시별 Jackson 3 직렬화기(`JavaType` 포함)와 TTL 설정이 정상 적용되도록 구성.
  - **키별 Lock Striping 스탬피드 방어**: `FailOpenCache.get(key, valueLoader)`에서 캐시 히트는 락 없는 빠른 경로로 반환하고, 미스 시에만 256개 `ReentrantLock` 배열과 이중 검사 잠금으로 동일 키의 동시 DB 조회를 1회로 직렬화하면서 다른 키 조회는 블로킹하지 않음.
  - **Fail-Open 예외 격리**: Redis 조회·저장·삭제·초기화 중 발생한 런타임 예외는 로깅 후 흡수해 DB 우회 또는 무시 처리하고, `valueLoader`에서 발생한 도메인 예외는 `Cache.ValueRetrievalException`으로 감싸 원본 예외가 그대로 전파되도록 유지.
  - **커밋 후 선택 무효화**: `FailOpenCacheManager`가 `TransactionAwareCacheDecorator(FailOpenCache)` 순서로 캐시를 감싸 `afterCommit` 시점에만 삭제를 실행하고, 커밋 후 Redis 장애가 나도 예외가 외부로 전파되지 않도록 방어. 관리자 메뉴-옵션 매핑 변경과 신규 옵션 추가 시 연결된 활성 메뉴 캐시만 무효화하고, 점주 원재료 품절 변경 시 해당 매장 품절 캐시(`storeSoldOutMenus`)만 무효화해 다중 API 노드에 즉시 동기화.

</details>

<details>
<summary><b>7. 선착순 한정 수량 쿠폰의 분산 락 및 DB 비관적 락 2차 방어선</b></summary>

- **문제 정의**:
  - 한정 수량 프로모션 쿠폰의 동시 발급 요청 시, 재고 검사(`issuedQuantity < totalQuantity`)와 차감 간 레이스 컨디션으로 인한 초과 발급 방지 필요.
  - 분산 락의 대여 시간(`leaseTime = 5초`) 만료(GC 지연, DB 지연 등) 또는 Redis 장애 조치 시 락이 조기 해제되어 복수 스레드가 동시 진입할 경우 초과 발급 및 갱신 손실 위험.
- **해결 방안**:
  - **도메인 분리와 합성 구조**: 기존 쿠폰 도메인과의 무리한 상속을 배제하고, 선착순 재고 수명주기를 독립 전담하는 `LimitedCoupon` 모델 및 테이블을 구축. 발급 산출물은 기존 `IssuedCoupon`으로 영속화하여 기존 주문/결제 파이프라인 재사용.
  - **1차 방어선: Redisson 분산 락**:
    - Redis Pub/Sub 기반 `RedissonClient`를 채택하여 락 획득 대기 오버헤드를 낮추고, `LockManager` 인터페이스로 인프라를 추상화.
    - 재고 정합성 보호를 위해 Redis 연결 실패 시 요청을 차단(`COUPON_LOCK_ACQUISITION_FAILED`)하는 Fail-Closed 정책 적용.
    - 비즈니스 로직 정상 완료 후 `finally` 블록의 락 해제 예외가 성공 응답을 훼손하지 않도록 안전 해제 처리.
  - **2차 방어선: DB 비관적 락**:
    - 분산 락 내부 트랜잭션(`LimitedCouponIssueExecutor.execute`)에서 `findByIdForUpdate`(`SELECT ... FOR UPDATE` 비관적 락)를 적용하여, 락 만료나 지연으로 복수 요청이 진입하더라도 DB 레벨에서 행 잠금을 통해 정합성을 보장.
  - **수명주기 분리**: 트랜잭션 커밋 전에 락이 조기 해제되는 현상을 방지하기 위해, 트랜잭션 외부에서 락을 획득/해제하고 내부에서 DB 커밋까지 마치는 수명주기(`LimitedCouponService` $\to$ `LimitedCouponIssueExecutor`) 적용.
  - **1인 1매 정책**: 분산 락 내부 검증 및 DB `issued_coupon`의 `(principal_key, coupon_id)` 복합 유니크 제약조건으로 이중 방어.

</details>

<details>
<summary><b>8. 대규모 트래픽 대비 선착순 쿠폰 발급의 비동기 대기열 및 2중 방어선</b></summary>

- **문제 정의**:
  - 동기식 분산 락(`RedissonLockManager`)은 1개의 락 키를 두고 많은 요청이 경합하므로, 톰캣 워커 스레드가 락 대기에 묶여 스레드 풀 고갈 및 서비스 지연 위험 발생.
  - 외부 인입 속도와 DB 영속화 속도가 직결되어 HikariCP 커넥션 풀 고갈 및 트랜잭션 락 경합 발생.
- **해결 방안**:
  - **1차 인메모리 사전 차단**:
    - 락 대기 없이 단일 RTT로 원자 실행되는 Lua Script(`RedisLimitedCouponClaimer`) 구축.
    - `SISMEMBER`로 1인 1매 중복 여부를 $O(1)$ 확인하고, `DECR` 후 잔여 수량이 0 미만이면 `INCR`로 즉시 원복 후 소진(`SOLD_OUT`) 반환.
    - 정원을 초과한 유입 트래픽은 인메모리 단계에서 즉시 거절하여 데이터베이스 및 메시지 브로커의 부하를 방지.
    - Redis 재고 키가 누락된 환경에서도 `setIfAbsent`를 통해 단 1회만 안전하게 지연 초기화 지원.
  - **2차 비동기 대기열 및 속도 조절**:
    - 정원 내 진입에 성공한 요청만 `coffee.coupon.limited-issue.v1` 토픽으로 비동기 이벤트(`LimitedCouponIssueEvent`) 발행 후 클라이언트에 `202 Accepted` 즉시 응답.
    - 백그라운드 Kafka 컨슈머(`LimitedCouponIssueConsumer`)가 고정된 스레드 수(`concurrency = 3`)로 순차 처리하여 HikariCP 커넥션 풀을 대규모 트래픽으로부터 물리적 격리.
  - **보상 트랜잭션 및 멱등성**:
    - DB 일시 장애 등으로 영구 실패 시 `rollbackClaim`을 호출하여 Redis 재고(`INCR`) 및 발급자 Set(`SREM`)을 원자적으로 환원.
    - 네트워크 재전송 시 DB `issued_coupon`의 `uk_issued_coupon_principal_coupon` 복합 유니크 제약조건을 통해 멱등 차단.
  - **E2E 검증**:
    - 100명 동시 요청(수량 30개) 시 정확히 30건 성공 및 70건 즉시 소진 차단, DB 최종 적재 30건 및 오버이슈 0건 검증 완료.
    - 동일 유저 10회 동시 요청 시 1건만 접수되고 9건은 `COUPON_ALREADY_DOWNLOADED`로 정상 차단됨을 검증.

</details>

<details>
<summary><b>9. 멀티스레드 동시성 회귀 테스트 자동화</b></summary>

- **문제 정의**: 락 획득 타이밍이나 트랜잭션 경계 리팩토링 시 일반 단위 테스트만으로는 동시성 버그 감지 불가.
- **해결 방안**:
  - `CountDownLatch` 기반 통합 동시성 회귀 테스트 스위트 구축:
    - **100명 동시 발급 테스트**: 30개 한정 수량 쿠폰에 100개 스레드가 동시 경합할 때 정확히 30건 성공, 70건 품절 차단(`LIMITED_COUPON_SOLD_OUT`), DB 최종 발급 30건(초과 발급 0건) 검증.
    - **1인 1매 중복 방어 테스트**: 동일 사용자의 10회 동시 요청 시 1건만 성공하고 9건은 `COUPON_ALREADY_DOWNLOADED`로 정상 차단됨을 검증.

</details>

<details>
<summary><b>10. RestDocs 기반 OpenAPI 3.0 스펙 자동화</b></summary>

- **설계**: `com.epages.restdocs-api-spec`을 파이프라인에 연결하여 RestDocs 테스트 통과 시 `openapi3.yaml`이 자동 생성되도록 구성.
- **동기화**: Gradle `copyDocs` 태스크를 통해 빌드 산출물 및 정적 웹 리소스 디렉터리에 Swagger UI 스펙이 자동 동기화되도록 연동.

</details>

<details>
<summary><b>11. 선착순 한정 메뉴의 Redis Lua 스크립트 기반 재고 선점 및 수명주기 설계</b></summary>

- **문제 정의**:
  - **단일 트랜잭션 완결 불가 구조**: 선착순 쿠폰 발급처럼 단일 트랜잭션 내에서 즉시 차감 및 지급이 완결되는 문제와 달리, 한정 메뉴 주문은 외부 PG 결제 승인 대기 시간(수 초~수십 초)이 수반되어 DB 트랜잭션이나 단일 분산 락으로 결제 전 과정을 묶을 수 없음 (커넥션 풀 고갈 및 락 장기 점유 위험).
  - **선점 수명주기 및 정합성 리스크**: 결제 지연 중 실시간 재고 묶임 및 고아 재고 위험 발생, 선점 TTL이 만료된 후 외부 PG 결제가 승인되어 발생하는 초과 판매 불일치 발생.
  - **도메인 요구사항 정의**: 소비자가 여러 한정 품목을 한 번에 주문할 수 있도록 허용하되, 각 품목별로 설정된 구매 제한 수량(`maxPurchasePerUser`) 및 1인 1일 구매 제한을 적용하고, 한 주문 내 복수 한정 품목 처리 중 일부 품절·만료 시 이미 처리된 품목을 즉시 롤백하도록 설계.
- **해결 방안**:
  - **불변 정책 캐싱 및 재고 지연 조회 분리**:
    - 실시간으로 변하는 가변 재고 상태와 불변 정책(`menuId`, `maxPurchasePerUser`)을 분리하여, 경량 도메인 정책 모델(`LimitedMenuPolicy`)만 Redis에 캐싱(`@Cacheable(sync = true)`)함으로써 평상시 주문·선점·확정·취소 흐름에서 DB 조회를 0회로 격리.
    - DB의 잔여 재고(`remainingQuantity`)는 Redis 재고 키가 초기화되지 않은 최초 1회(`NOT_INITIALIZED`)에만 `stockSupplier` 람다를 통해 지연 조회하도록 구성.
  - **다중 품목 정렬 선점 및 부분 실패 보상 롤백**:
    - 한 주문에 복수 한정 메뉴가 포함된 경우 `menuId` 오름차순으로 정렬하여 교차 경합에 의한 불필요한 연쇄 롤백과 순환 대기를 예방하고, 원격 Redis I/O 호출 전에 메모리에서 구매 한도 수량을 사전 검증.
    - 순차 선점이나 확정 전환 도중 특정 품목에서 품절 또는 만료가 발생하면 직전까지 선점·확정된 품목들을 즉시 롤백(`release`)하여 원자적 정합성을 유지.
  - **Redis 해시 태그 및 5대 자료구조 기반 선점 수명주기**:
    - `{menuId}` 해시 태그를 적용하여 단일 메뉴와 관련된 모든 Redis 키가 동일 슬롯에 위치하도록 보장하여 CROSSSLOT 에러 방지.
    - **STRING (`stock`)**: 가용 재고 수량을 관리하며 `DECRBY`/`INCRBY`로 원자적 증감.
    - **ZSET (`reservations:expiry`)**: 만료 시각을 점수로 관리하여, 신규 요청 인입 시 `ZRANGE ... BYSCORE`로 만료된 미결제 주문을 실시간 지연 회수.
    - **HASH (`reservations:qty`, `reservations:user`)**: 주문별 선점 수량 및 유저 매핑을 보관하며, `HEXISTS`를 통해 네트워크 재시도 요청에 대한 멱등성 보장.
    - **SET (`users:$dateString`)**: 일일 파티셔닝 키(`yyyyMMdd`) 기반 `SISMEMBER`를 통해 품목별 1인 1일 구매 여부를 검증하고 48시간 TTL을 부여하며, 선점 만료 또는 주문 취소 시 `SREM`으로 제한 해제.
  - **단계별 검증 및 확정 파이프라인**:
    - **선점 (`reserve`)**: 가용 재고 확인, 동일 주문 멱등성 확인, 품목별 1인 1일 구매 여부 검증, 재고 차감 및 만료 대기열 등록을 단일 Lua 스크립트로 원자적 처리.
    - **확정 전환 (`verifyAndConfirm`)**: 외부 PG 결제 승인 API 호출 직전 선점 TTL 유효성을 원자적으로 검증. 만료 시 `EXPIRED`를 반환하고 즉시 재고를 환원하여 외부 결제를 차단하며, 유효한 경우 만료 대기열에서 제거하여 확정 상태로 전환.
    - **최종 DB 영속화**: PG 승인 성공 후 비관적 락 트랜잭션 내부에서 DB `limited_menu`의 판매 수량을 증가.
    - **취소 복구 (`release`)**: 결제 실패, 망취소, 주문 취소 시 Redis 선점/확정 재고 및 유저 구매 제한을 복구.
  - **독립 스크립트 리소스 분리 및 테스트 계약 검증**:
    - 인라인 문자열 대신 독립된 Lua 스크립트 리소스 파일로 분리하여 IDE 구문 분석 및 문법 검사 환경 구축.
    - 키 인덱스 상수 정의, 스크립트 정적 명령어 계약 검증 단위 테스트, 실제 Redis 기반 통합 테스트를 통해 키 순서 불일치 방어.

</details>

<details>
<summary><b>12. 레시피 기반 매장별 원자재 가용성 검증 및 다중 채널 주문 차단 설계</b></summary>

- **문제 정의**:
  - 판매 단위 메뉴에만 품절 상태를 개별 관리할 경우, 특정 원자재가 소진되었을 때 단품 메뉴만 품절 처리되어 동일 원자재를 공유하는 세트 메뉴나 다른 제조 메뉴로 주문이 유입되고 결제 후 주방에서 수동 취소해야 하는 문제 발생.
  - 품절 처리 이전에 장바구니에 미리 담아둔 품목을 주문하거나, 메뉴판 캐시 동기화가 지연된 외부 배달 플랫폼 및 매장 키오스크 등 다른 경로로 주문이 인입될 때 품절 메뉴가 통과하는 정합성 공백 발생.
- **해결 방안**:
  - **점주 전용 모듈 분리, 매장 소유권 인가 및 게이트웨이 신뢰 경계**:
    - 일반 고객용 API 및 본사 카탈로그 관리 모듈과 물리적으로 분리된 점포 파트너 전용 `partner-api` 모듈을 구성하고 도메인 계층을 공유하도록 설계.
    - 점주 인증 리졸버에서 요청 매장에 대한 소유권을 검증해 타 매장의 원자재 품절 상태를 임의로 변경할 수 없도록 차단.
    - 일반 사용자와 점주 리졸버 모두 앞단 게이트웨이나 인증 서버가 전달하는 내부 시크릿 토큰을 상수 시간 비교로 검증해, 운영 환경에서 게이트웨이를 우회한 직접 호출을 차단.
  - **메뉴 레시피와 매장별 원자재 가용 상태 격리**:
    - 메뉴별 레시피는 추후 발주 연동 등을 고려해 필요 수량 메타데이터를 유지하고, 매장별 원자재는 수기 수량 관리 없이 가용 여부 중심으로 단순화.
    - 점포 파트너 API를 통해 특정 매장의 원자재를 품절로 전환하더라도 타 매장의 주문 처리에는 영향을 주지 않도록 매장 단위로 격리.
  - **조회 시점 매장별 품절 캐싱 및 주문 인입 시점 DB 검증**:
    - 메뉴 목록 조회 시 매장 식별자가 전달되면 매장 단위로 캐싱된 품절 메뉴 집합(`storeSoldOutMenus`)을 조회해 품절 상태를 반환하며, 점포 파트너 API에서 원재료 가용 상태가 변경되면 커밋 후 해당 매장 캐시만 즉시 무효화.
    - 주문 생성 진입 시점에는 캐시를 거치지 않고 DB 원본으로 원자재 가용성 검증을 선행 호출해, Redis 장애나 캐시 무효화 지연 상황에서도 매장별 품절 주문을 차단.
  - **다중 주문 유입 경로 단일 파이프라인 통합**:
    - 주문 채널 구분을 도입해 자체 앱 즉시 주문, 장바구니 주문, 외부 배달 플랫폼 및 키오스크 주문이 모두 동일한 주문 생성 검증 관문을 통과하도록 구성.

</details>

<details>
<summary><b>13. 외부 배달 플랫폼 웹훅 어댑터 분리 및 B2B 수신 검증 설계</b></summary>

- **문제 정의**:
  - 외부 배달 플랫폼 웹훅은 일반 고객 인증 체계가 아닌 플랫폼별 IP 대역 제한과 페이로드 원문 기반 서명 검증이 필요하며, 플랫폼마다 상이한 JSON 스키마와 자체 상품 코드를 전송하므로 핵심 주문 도메인이 외부 스펙에 결합될 위험이 존재.
  - 또한 네트워크 지연이나 타임아웃 발생 시 배달 플랫폼이 동일한 주문 웹훅을 반복 재전송하므로 중복 주문 생성을 방지할 장치가 필요.
- **해결 방안**:
  - **웹훅 전용 모듈 분리 및 도메인 포트 연결**:
    - 고객용 API 및 점주용 파트너 API와 물리적으로 분리된 `delivery-webhook-api` 모듈을 구성하고, 도메인 계층의 주문 생성 포트 인터페이스를 통해 핵심 주문 파이프라인과 약결합으로 연동.
  - **IP 화이트리스트 및 원문 기반 HMAC 서명 검증**:
    - 플랫폼별 허용 단일 IP 및 CIDR 대역을 검증하여 비인가 발신지의 접근을 차단.
    - JSON 역직렬화 이전의 요청 바디 원문을 기준으로 플랫폼별 시크릿 키 기반 `HmacSHA256` 서명을 생성하고 상수 시간 비교로 위변조 여부를 검증.
  - **플랫폼별 페이로드 변환 및 외부 메뉴 코드 매핑**:
    - 플랫폼마다 상이한 JSON 스키마를 가정한 모의 페이로드 기반 어댑터로 설계.
    - 각 어댑터에서 플랫폼별 JSON 구조를 파싱하고 외부 메뉴 매핑 테이블을 조회해 상품 코드를 내부 메뉴 식별자로 변환한 뒤 표준 주문 명령으로 조합.
  - **웹훅 멱등성 보장**:
    - 플랫폼과 웹훅 멱등성 키의 복합 유니크 제약조건을 가진 멱등성 테이블을 통해, 동일 웹훅이 재전송되거나 동시 유입되더라도 중복 주문을 생성하지 않고 기존 주문 키를 반환.

</details>

<details>
<summary><b>14. PG 결제 웹훅 어댑터 분리 및 비동기 상태·재고 동기화 설계</b></summary>

- **문제 정의**:
  - 가상계좌 입금 완료나 PG 상점관리자 대시보드에서의 직접 결제 취소는 고객 브라우저를 거치지 않고 PG 서버에서 인바운드 웹훅으로 통보되므로, 이를 수신해 내부 주문·결제 상태 및 한정 수량 재고를 일관되게 동기화해야 함.
- **해결 방안**:
  - **결제 웹훅 전용 모듈 분리**:
    - 배달 주문 유입 어댑터와 역할을 구분하기 위해 `payment-webhook-api` 모듈을 별도 분리하고, 도메인 계층의 결제 상태 동기화 포트 인터페이스를 통해 핵심 결제·취소 파이프라인과 연결.
  - **상태별 원자적 동기화 및 멱등 처리**:
    - 비관적 락으로 대상 결제를 조회한 뒤, 입금 완료 통보 시에는 기존 결제 완료 파이프라인을 통해 주문 완료 및 한정 수량 DB 판매량을 확정.
    - 상점관리자 직접 취소 통보 시에는 PG 취소 API 재호출 없이 결제·주문 취소, 한정 수량 Redis 및 DB 재고 복구, 쿠폰·스탬프 원복을 수행하며, 이미 처리된 웹훅 재전송은 상태 가드로 무시.

</details>

---

<a name="4-기술-스택"></a>
## 4. 기술 스택

### Core & Framework
- **Kotlin 2.2.21** (admin-api 모듈 제외 Java 21)
- **Spring Boot 4.0.5**
- **Spring Data JPA**, **QueryDSL 5.1.0 (KAPT)**
- **Spring Data Redis 4.0.4**, **Redisson 3.45.0**
- **Spring for Apache Kafka 4.0.4** (Apache Kafka 3.8 KRaft)
- **Hypersistence TSID 2.1.4** (시간순 정렬 고유 식별자 PK)

### Testing & Build
- **Gradle 9.x** (Kotlin DSL Multi-Module)
- **GitHub Actions** (CI 자동화: 테스트 검증, RestDocs/OpenAPI 스펙 생성, 빌드 패키징)
- **JUnit 5**, **Mockito-Kotlin 5.4.0**, **AssertJ**
- **Spring RestDocs** (Asciidoctor 4.0.2)
- **restdocs-api-spec 0.20.1** (OpenAPI 3.0 / Swagger UI)
- **ArchUnit 1.4.0** (멀티 모듈 DIP 및 아키텍처 규칙 검증)

---

<a name="5-주요-도메인-기능"></a>
## 5. 주요 도메인 기능

- **메뉴**: 카테고리별 메뉴 목록, 상세 정보(영양성분, 알레르기 유발물질) 조회 및 관리자 메뉴/옵션 매핑
- **매장별 원자재 및 레시피**: 메뉴별 레시피 구성, 매장별 원자재 품절 상태 관리 및 주문 시점 가용성 검증
- **장바구니**: 사용자/게스트별 장바구니 생성, 옵션별 메뉴 담기, 수량 변경 및 삭제
- **주문**: 자체 앱 즉시 주문, 장바구니 주문, 외부 배달 플랫폼 및 키오스크 채널별 주문서 생성 (TSID 고유 식별자 발급)
- **결제 및 PG 연동**: Toss Payments 결제 승인, 쿠폰 할인 금액 검증 및 멱등 결제 처리
- **주문 및 결제 취소**: 주문 취소 요청 시 PG사 결제 취소 연동 및 쿠폰/스탬프 롤백
- **스탬프 & 리워드 쿠폰**: 결제 완료 이벤트 기반 스탬프 자동 적립, 10개 적립 시 무료 음료 쿠폰 발급
- **선착순 한정 수량 쿠폰**: Redisson 분산 락 하에 1인 1매 검증, 원자적 재고 차감 및 실시간 소진 처리
- **선착순 한정 메뉴**: Redis Lua 스크립트 기반 원자적 재고 선점, TTL 지연 회수, 외부 PG 결제 직전 만료 검증 및 품목별 구매 한도 정책 적용
- **매장**: Haversine 공식 기반 사용자 위치 반경 매장 검색 및 영업 정보 조회

---

<a name="6-api-엔드포인트"></a>
## 6. API 엔드포인트

<details>
<summary><b>사용자 API 목록 보기 (v1)</b></summary>

| 도메인 | HTTP Method | Endpoint | 설명 |
| :--- | :--- | :--- | :--- |
| **Health** | `GET` | `/health` | 서버 헬스 체크 |
| **Menu** | `GET` | `/v1/menus` | 카테고리별 메뉴 목록 조회 |
| | `GET` | `/v1/menus/{menuId}` | 메뉴 상세 및 옵션 목록 조회 |
| **Limited Menu** | `GET` | `/v1/limited-menus/{menuId}` | 한정 메뉴 상세 및 잔여 가용 재고 조회 |
| **Cart** | `GET` | `/v1/cart` | 장바구니 조회 |
| | `POST` | `/v1/cart/items` | 장바구니 아이템 담기 |
| | `PUT` | `/v1/cart/items/{cartItemId}` | 장바구니 아이템 수량 변경 |
| | `DELETE` | `/v1/cart/items/{cartItemId}` | 장바구니 아이템 삭제 |
| **Order** | `POST` | `/v1/orders` | 앱 즉시 주문서 생성 (`APP`) |
| | `POST` | `/v1/cart-orders` | 장바구니 기반 주문서 생성 (`CART`) |
| | `GET` | `/v1/orders` | 주문 목록 조회 |
| | `GET` | `/v1/orders/{orderKey}` | 단건 주문 상세 조회 |
| **Store Device** | `POST` | `/v1/devices/orders` | 매장 고정 기기(키오스크·POS) 주문 생성 (`Gu-Coffee-Device-Api-Key` 인증) |
| | `GET` | `/v1/devices/pos/orders` | POS 매장 주문 목록 조회 (`POS` 기기 전용) |
| | `POST` | `/v1/devices/pos/orders/{orderKey}/cancel` | POS 매장 주문 취소 (`POS` 기기 전용, 결제 완료 건은 PG 환불·롤백 연계) |
| **Payment** | `POST` | `/v1/payment/prepare` | 결제 사전 준비 및 금액 검증 |
| | `POST` | `/v1/payment/approve` | PG 결제 승인 요청 |
| **Cancel** | `POST` | `/v1/cancel` | 주문 및 결제 취소 요청 |
| **Coupon** | `GET` | `/v1/issued-coupons` | 보유 발급 쿠폰 목록 조회 |
| | `POST` | `/v1/coupons/{couponId}/download` | 일반 쿠폰 다운로드 |
| **Limited Coupon** | `GET` | `/v1/limited-coupons/{limitedCouponId}` | 선착순 쿠폰 정보 및 잔여 수량 조회 |
| | `POST` | `/v1/limited-coupons/{limitedCouponId}/issue` | 선착순 쿠폰 동기 발급 (분산 락) |
| | `POST` | `/v2/limited-coupons/{limitedCouponId}/issue` | 선착순 쿠폰 비동기 대기열 발급 접수 (`202 Accepted`) |
| **Stamp** | `GET` | `/v1/stamps` | 사용자 스탬프 적립 현황 조회 |
| | `GET` | `/v1/stamps/histories` | 스탬프 히스토리 내역 조회 |
| **Store** | `GET` | `/v1/stores` | 위치 반경 기반 매장 검색 |

</details>

<details>
<summary><b>관리자·파트너 API & 문서 스펙 엔드포인트 보기</b></summary>

#### 본사 관리자 API (`/admin/v1`)
| 도메인 | HTTP Method | Endpoint | 설명 |
| :--- | :--- | :--- | :--- |
| **Menu** | `POST` | `/admin/v1/menu` | 신규 메뉴 등록 |
| **Option Group** | `POST` | `/admin/v1/menu/option-group` | 옵션 그룹(온도, 사이즈 등) 등록 |
| **Option** | `POST` | `/admin/v1/menu/option` | 세부 옵션(HOT/ICE, 샷 추가 등) 등록 (연결 메뉴 캐시 무효화) |
| **Mapping** | `POST` | `/admin/v1/menu/menu-option-group` | 메뉴에 옵션 그룹 매핑 (`@CacheEvict`) |
| | `PUT` | `/admin/v1/menu/{menuId}/option-groups` | 메뉴-옵션 그룹 매핑 일괄 변경 (`@CacheEvict`) |

#### 점포 파트너 API (`/v1/partner`)
| 도메인 | HTTP Method | Endpoint | 설명 |
| :--- | :--- | :--- | :--- |
| **Ingredient** | `GET` | `/v1/partner/stores/{storeId}/ingredients` | 매장별 원자재 품절 상태 목록 조회 |
| | `PATCH` | `/v1/partner/stores/{storeId}/ingredients/{ingredientId}/availability` | 매장 특정 원자재 품절 및 판매 가능 상태 변경 |

#### 외부 배달 플랫폼 웹훅 API (`/v1/webhooks/orders`)
| 플랫폼 | HTTP Method | Endpoint | 설명 |
| :--- | :--- | :--- | :--- |
| **Baemin** | `POST` | `/v1/webhooks/orders/baemin` | 모의 배달의민족 주문 웹훅 수신 및 변환 |
| **Coupang Eats** | `POST` | `/v1/webhooks/orders/coupang-eats` | 모의 쿠팡이츠 주문 웹훅 수신 및 변환 |

#### PG 결제 웹훅 API (`/v1/webhooks/payments`)
| PG사 | HTTP Method | Endpoint | 설명 |
| :--- | :--- | :--- | :--- |
| **Toss Payments** | `POST` | `/v1/webhooks/payments/toss` | 토스페이먼츠 결제 상태 변경 웹훅 수신 및 주문·결제·한정재고 동기화 |

#### 문서 스펙
| 문서 종류 | HTTP Method | Endpoint | 설명 |
| :--- | :--- | :--- | :--- |
| **Swagger UI / Spec** | `GET` | `/docs/openapi3.yaml` | RestDocs 기반 자동 추출 OpenAPI 3.0 스펙 |
| **RestDocs HTML** | `GET` | `/docs/index.html` | Spring RestDocs 정적 HTML 문서 |

</details>

---

<a name="7-빌드-및-실행-가이드"></a>
## 7. 빌드 및 실행 가이드

### 로컬 개발 인프라 및 서버 실행
MySQL 8.0, Redis 7.x, Kafka 3.8(KRaft) 컨테이너를 기동하고 `local-dev` 프로파일로 서버를 실행합니다.

```bash
# 1. 인프라 기동 + 헬스체크 대기 + 로컬 서버 원클릭 실행 (profile: local-dev)
./local-run.sh
# (또는 make run)

# 2. 인프라 컨테이너(MySQL, Redis, Kafka)만 실행할 때
./local-run.sh --infra-only
# (또는 make up / ./gradlew composeUp)

# 3. 로컬 인프라 컨테이너 종료
./local-stop.sh
# (또는 make down / ./gradlew composeDown)

# 4. 볼륨 데이터를 포함하여 인프라 초기화 종료
./local-stop.sh --clean
# (또는 make clean)
```

### 테스트 실행
```bash
# 전체 테스트 실행
./gradlew test

# Kafka 메시징 파이프라인 및 DLT E2E 통합 테스트
./gradlew :core:core-api:test --tests "com.coffee.gu.stamp.messaging.*"

# 선착순 쿠폰 분산 락, DB 비관적 락 2차 방어선 및 동시성 테스트
./gradlew :core:core-api:test --tests "*LimitedCoupon*"

# 메뉴 캐시 및 Fail-Open 테스트
./gradlew :core:core-api:test --tests "com.coffee.gu.menu.*"

# 레시피 기반 매장별 원자재 가용성 및 다중 채널 주문 차단 테스트
./gradlew :core:core-api:test --tests "com.coffee.gu.order.*"

# 결제 FOR UPDATE SKIP LOCKED 복구 파이프라인 테스트
./gradlew :core:core-api:test --tests "com.coffee.gu.payment.*"

# ArchUnit 아키텍처 규칙 검증
./gradlew :coffee-server:test
```

### 로컬 결제(Toss PG) 및 Kafka 파이프라인 수동 검증

<details>
<summary><b>Toss 결제창 연동 및 스탬프·쿠폰 비동기 발급 확인 방법</b></summary>
<br>

외부 PG(토스페이먼츠)는 프론트엔드 결제창 인증이 선행되어야 백엔드 결제 승인(`POST /v1/payments/confirm`)이 가능합니다. 로컬 환경에서 주문 생성부터 PG 결제 승인, Outbox 기록, Kafka 메시지 발행·소비, 리워드 쿠폰 자동 발급까지의 전체 흐름은 내장된 테스트 페이지(`/payment-test`)와 Swagger UI를 통해 검증할 수 있습니다.

#### 1. 사전 준비 (인프라 기동 및 Kafka 토픽 실시간 모니터링)
`./local-run.sh`로 서버를 실행한 뒤, 별도 터미널에서 아래 명령어를 실행해 두면 `coffee.stamp.earn.v1` 토픽으로 유입되는 파티션 키(`userKey`)와 JSON 페이로드를 실시간으로 확인할 수 있습니다.

```bash
docker exec -it gu-coffee-kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 \
  --topic coffee.stamp.earn.v1 \
  --from-beginning \
  --property print.key=true \
  --property key.separator=" : "
```

#### 2. 주문·결제 생성 및 토스 결제창 인증 (`http://localhost:8080/payment-test`)
브라우저에서 `http://localhost:8080/payment-test`에 접속한 뒤 아래 두 가지 방식 중 하나로 진행합니다.

- **방식 1 (화면 내 자동 생성)**:
  1. 사용자 ID(`U1`)와 주문 수량(`10`잔, 45,000원)을 확인하고 **`[① 백엔드 주문 + 결제 자동 생성]`** 버튼을 클릭합니다.
  2. 내부적으로 `POST /v1/orders` $\to$ `GET /v1/orders/{orderKey}/checkout` $\to$ `POST /v1/payments`가 호출되며 하단 입력란에 생성된 `orderKey`와 결제 금액이 자동으로 채워집니다.
  3. **`[② 토스 결제창 열기 (카드 결제)]`** 버튼을 눌러 테스트 카드 인증을 진행합니다.
- **방식 2 (Swagger UI 직접 호출 후 연동)**:
  1. Swagger UI에서 인증 헤더(`Gu-Coffee-Principal-Id: U1`, `Gu-Coffee-Principal-Type: USER`)를 포함하여 `POST /v1/orders`와 `POST /v1/payments`를 호출합니다.
  2. 응답받은 `orderKey`를 `/payment-test` 화면의 주문 키 입력란에 붙여넣으면 체크아웃 금액이 자동으로 동기화됩니다.
  3. **`[② 토스 결제창 열기 (카드 결제)]`** 버튼을 눌러 테스트 카드 인증을 진행합니다.

#### 3. 결제 최종 승인 및 Kafka 이벤트 발행 (`/payment-success.html` 또는 Swagger UI)
토스 결제창 인증이 완료되면 `/payment-success.html?paymentKey=...&orderId=...&amount=...`로 리다이렉트됩니다.

- 화면의 **`[① 결제 최종 승인 요청 (POST /v1/payments/confirm)]`** 버튼을 클릭하거나, 화면에 표시된 `orderId`(`orderKey`)를 복사하여 Swagger UI의 `POST /v1/payments/confirm` API를 호출합니다.
- 승인 완료 시 백엔드에서 다음 작업이 순차 실행됩니다:
  1. `PaymentCompleter`: 결제 상태를 `SUCCESS`, 주문 상태를 `PAID`로 변경하고 `PaymentApprovedEvent` 발행
  2. `StampRewardManager`: 음료 수량(10잔)만큼 스탬프를 적립하고 `event_log` 테이블에 `StampEarnEvent` 기록 (`PUBLISHED`)
  3. `StampMessagingProducer`: `AFTER_COMMIT` 단계에서 Kafka `coffee.stamp.earn.v1` 토픽으로 메시지 비동기 전송
  4. `StampMessagingConsumer`: 메시지 수신 후 멱등성(`eventId`) 검증 $\to$ 누적 스탬프 10개 차감(`USE`) $\to$ 무료 음료 쿠폰(`couponId = 3`) 자동 발급 $\to$ Outbox 상태를 `SUCCESS`로 갱신

#### 4. 결과 확인 방법

1. **웹 화면 또는 API 응답으로 확인**:
   - `/payment-success.html` 화면의 **`[② 스탬프 잔여 개수 & 발급된 쿠폰 조회]`** 버튼을 클릭합니다. (또는 Swagger에서 `GET /v1/stamps`, `GET /v1/stamps/history`, `GET /v1/issued-coupons`를 호출합니다.)
   - **기대 결과**:
     - `currentStampCount`: `{"count": 0}` (10개 적립 직후 리워드 전환으로 10개 차감 완료)
     - `stampHistory`: `+10 (EARN)` 적립 이력과 `-10 (USE)` 사용 이력 총 2건 조회
     - `issuedCoupons`: `[스탬프완성] 아메리카노 1잔 무료 교환권` (`FREE_DRINK`, `ACTIVE`) 발급 확인
2. **Kafka 콘솔 컨슈머 터미널 확인**:
   - 1번 단계에서 띄워둔 터미널에 `U1 : {"userKey":"user-100","storeId":1,"earnedCount":10,"eventId":"..."}` 형태의 메시지가 출력되었는지 확인합니다.
3. **MySQL Outbox 테이블(`event_log`) 상태 확인**:
   - `SELECT event_id, event_type, is_published, status, retry_count FROM event_log WHERE event_type = 'STAMP_EARN';` 조회 시 `is_published = 1`, `status = 'SUCCESS'`로 최종 전이되었는지 확인합니다.

</details>

### GitHub Actions CI 파이프라인
`main` 브랜치 푸시 및 `main` 대상 풀 리퀘스트 생성 시 자동으로 다음 파이프라인이 실행됩니다:
1. **JDK 21 & Gradle 캐싱 환경 구성**
2. **전체 단위·통합·ArchUnit 테스트 검증** (`./gradlew test --continue`)
3. **RestDocs HTML & OpenAPI 3.0 스펙 생성 검증** (`./gradlew :core:core-api:asciidoctor :core:core-api:openapi3`)
4. **BootJar 최종 패키징 검증** (`./gradlew :coffee-server:bootJar`)
5. **실패 시 테스트 리포트, 성공 시 API 문서 아티팩트 자동 보관**

