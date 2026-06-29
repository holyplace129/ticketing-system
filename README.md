# TicketFlow

공연 티켓 예매 시스템 포트폴리오 프로젝트. "좌석 한 자리에 수십~수백 명이 동시에 몰리는"
상황을 실제로 만들어보고 어디서 무엇이 깨지는지 직접 재현하고 고치는 것에 초점을 맞췄다.
추측으로 "동시성 안전합니다"라고 적지 않고 매 단계마다 실제로 동시 요청을 쏴서 검증했고,
그 과정에서 찾은 버그와 틀린 가설도 숨기지 않고 [아래](#실제로-발견하고-고친-버그들)에
정리했다.

## 핵심 포인트

- **좌석 중복 판매 0건** — Redis Lua 스크립트 기반 Seat Hold(원자적 임시 점유) + Redisson
  분산락으로 같은 좌석에 대한 동시 요청을 막는다. k6로 60~500명을 동시에 몰아넣는 부하
  테스트를 여러 차례 돌려봤고 중복 예매·5xx 에러가 0건인 것을 직접 확인했다.
- **서버를 2대로 늘려도(스케일아웃) 안전성이 유지되는지 실제로 검증** — 단일 인스턴스에서
  안전하다고 코드로 보장되는 것과 인스턴스 2대가 동시에 기동/동작할 때 안전한 것은 다른
  문제다. 실제로 2대를 띄워보다가 계획에 없던 인프라 버그 2개(MySQL 헬스체크 타이밍 레이스,
  동시 시드 계정 생성 데드락)를 발견하고 고쳤다.
- **부하 테스트 수치는 추정이 아니라 실측, 추정이 틀렸으면 정정** — "인스턴스를 늘렸는데
  왜 처리량이 별로 안 늘었지?"라는 질문에 "MySQL이 병목일 것"이라고 추측만 하지 않고,
  MySQL 지표 → JVM 프로파일링(JFR) → Redis/분산락 대기 분석까지 차례로 직접 측정해서
  가설을 검증/반증했다. 자세한 과정은 [부하 테스트와 스케일아웃 검증](#부하-테스트와-스케일아웃-검증) 참고.
- **버그를 찾으면 숨기지 않고 기록한다** — `RedissonConfig`가 테스트 격리를 깨고 있던 것,
  `prod` 프로필이 한 번도 끝까지 기동된 적이 없었던 것처럼, 코드 리뷰만으로는 안 보이고
  실제로 돌려봐야만 드러나는 버그들을 7개 이상 찾아서 고쳤다.

## 기술 스택

| 분류 | 기술 |
|---|---|
| Language / Framework | Java 21, Spring Boot 3.3.5 |
| 인증 | Spring Security 6 + JWT (Access/Refresh Rotation, STATELESS) |
| 영속성 | Spring Data JPA(Hibernate), MySQL 8(운영/Docker) / H2(개발·테스트) |
| 동시성/캐시/대기열 | Redis 7 — Redisson(분산락), Spring Data Redis/Lettuce(캐시·대기열·Seat Hold·토큰) |
| 결제 | 자체 Mock 비동기 결제(트랜잭션 이벤트 + 타임아웃 스케줄러 + 낙관적 락 멱등성) |
| 배포 | Docker / Docker Compose, nginx(로드밸런서) |
| 테스트 | JUnit5, Testcontainers, k6(부하 테스트) |

## 아키텍처

```mermaid
flowchart LR
    Client[클라이언트] --> LB[nginx 로드밸런서]
    LB --> App1[Spring Boot app1]
    LB --> App2[Spring Boot app2]
    App1 --> MySQL[(MySQL 8)]
    App2 --> MySQL
    App1 --> Redis[(Redis 7)]
    App2 --> Redis
    Redis -.캐시/대기열/SeatHold/분산락/토큰.-> App1
    Redis -.캐시/대기열/SeatHold/분산락/토큰.-> App2
```

도메인은 7개 패키지로 분리: `user`(인증/회원), `performance`(공연), `seat`(좌석/Seat Hold),
`reservation`(예매, 분산락으로 보호), `payment`(결제 Mock, 낙관적 락 멱등성), `queue`(대기열),
`common`(설정/보안/예외 공통).

### 데이터 모델

```mermaid
erDiagram
    USERS ||--o{ RESERVATIONS : "예매한다"
    PERFORMANCES ||--o{ SEATS : "포함한다"
    SEATS ||--o| RESERVATIONS : "예매됨"
    RESERVATIONS ||--|| PAYMENTS : "결제 1:1"

    USERS {
        bigint id PK
        varchar email "UNIQUE"
        varchar password "BCrypt"
        enum role "USER, ADMIN"
    }
    PERFORMANCES {
        bigint id PK
        varchar name
        int total_seats
        enum status "ON_SALE, SOLD_OUT, ENDED"
    }
    SEATS {
        bigint id PK
        bigint performance_id FK
        varchar seat_number
        enum status "AVAILABLE, RESERVED"
    }
    RESERVATIONS {
        bigint id PK
        bigint user_id FK
        bigint seat_id FK
        enum status "PENDING, CONFIRMED, CANCELLED"
    }
    PAYMENTS {
        bigint id PK
        bigint reservation_id FK "UNIQUE"
        enum status "PENDING, SUCCESS, FAILED"
        bigint version "낙관적 락"
    }
```

`Reservation → Payment`는 단방향 참조만 둔다 — `Payment`는 `Reservation`의 내부 기록처럼
취급하고, 역방향(예매가 결제 상세를 직접 아는 것)은 의도적으로 만들지 않았다.

### 좌석 예매 동시성 제어 — 2단계 방어

같은 좌석에 여러 사람이 동시에 들어오는 경쟁을 두 단계로 나눠서 막는다.

```mermaid
sequenceDiagram
    participant U1 as 사용자 A
    participant U2 as 사용자 B
    participant Redis as Redis (Lua, 원자적)
    participant App as Spring (Redisson 분산락)
    participant DB as MySQL

    U1->>Redis: 좌석 hold 요청 (SET NX)
    U2->>Redis: 좌석 hold 요청 (SET NX)
    Redis-->>U1: 성공 (선점)
    Redis-->>U2: 실패 409 (이미 점유됨)
    U1->>App: 예매 확정 요청
    App->>App: RLock.tryLock(seatId)
    App->>DB: 좌석 상태 변경 + 예매 생성 (트랜잭션)
    App-->>U1: 201 Created
```

1. **Seat Hold (Redis Lua 스크립트)** — "이 좌석, 지금 누가 보고 있다"를 원자적으로 표시.
   대부분의 동시 경쟁(수십~수백 명이 같은 좌석을 동시에 누르는 상황)이 여기서 걸러진다.
   k6로 직접 확인: 좌석 3개에 60명을 몰아도 정확히 3명만 성공, 57명은 409.
2. **분산락(Redisson `RLock`)** — Seat Hold를 통과한 단 1명이 실제 예매 트랜잭션을 만드는
   동안, 결제 타임아웃 스케줄러 같은 다른 흐름과 부딪히지 않도록 보호하는 안전장치. JFR
   프로파일링으로 직접 확인한 결과, 정상 흐름에서는 이 락에서 대기가 거의 발생하지 않는다
   — "동시 예매 경쟁" 자체는 이미 1단계에서 끝나기 때문이다.

두 단계로 나눈 이유는 역할이 다르기 때문이다. 처음엔 분산락 하나로 모든 경쟁을 막으려 했지만,
"좌석을 잠깐 보고 있는 짧은 점유"와 "예매를 확정하는 트랜잭션 보호"는 락을 쥐고 있어야 하는
시간 단위가 다르다(전자는 초 단위, 후자는 트랜잭션 단위) — 짧고 빈번한 작업은 가벼운 Lua
원자 연산으로, 트랜잭션을 보호해야 하는 작업은 진짜 락으로 분리했다.

### 인증 / 대기열 / 결제

- **인증** — JWT Access/Refresh, Refresh Token은 Redis에 저장하고 매 갱신마다 새 토큰으로
  교체(Rotation). 세션을 전혀 안 쓰는 STATELESS 구조라 인스턴스를 몇 대로 늘려도 "어느
  서버에 로그인했는지"를 신경 쓸 필요가 없다 — 이게 스케일아웃을 코드 변경 없이 가능하게
  하는 전제 조건이다.
- **대기열** — 인기 공연 접속을 항상 대기열로 받는다(평시에도 켜져 있음). Redis ZSet으로
  진입 순서를 매기고, 통과한 사용자에게만 짧은 TTL의 pass token을 발급해서 그 이후 API를
  쓸 수 있게 한다.
- **결제** — 실제 PG 연동 대신 자체 Mock(2~5초 랜덤 지연 후 성공/실패)을 비동기로 처리한다.
  같은 결제에 대해 webhook이 중복 호출되거나, 타임아웃 스케줄러와 webhook이 동시에 같은
  결제를 처리하려는 경쟁은 `Payment` 엔티티의 `@Version` 낙관적 락으로 막는다.

## 설계 결정과 트레이드오프

| 결정 | 왜 |
|---|---|
| DB 비관적 락(`SELECT ... FOR UPDATE`) 대신 Redis 분산락 | 비관적 락은 트랜잭션이 길어질수록 DB 락을 그만큼 오래 쥐고 있어야 한다. Redis 분산락은 DB 트랜잭션과 분리돼 있어 DB 부하가 적고, 여러 인스턴스로 늘려도 동일하게 동작한다. |
| 결제를 동기 대신 비동기(webhook) Mock으로 | 실제 PG 연동은 거의 항상 webhook 기반 비동기다. 동기로 만들면 구현은 쉽지만, 결제 도중 취소·중복 콜백·지연 같은 실제 운영에서 마주치는 경쟁을 재현할 수 없다. |
| Flyway 대신 `ddl-auto: update` (`docker` 프로필 한정) | 데모/포트폴리오 규모에선 Flyway가 과한 도구라 보류했지만, 그 대가로 스케일아웃 시 두 인스턴스가 동시에 스키마를 만들려다 충돌하는 버그를 직접 만났다(아래 표 참고) — 트레이드오프가 실제로 드러난 사례. |
| Kafka 대신 Spring 트랜잭션 이벤트 + `@Scheduled` | 결제 비동기 처리에 메시지 큐를 쓰면 이상적이지만 이 프로젝트 규모엔 과하다. `@TransactionalEventListener(AFTER_COMMIT)`로 트랜잭션 커밋 이후에만 비동기 작업을 트리거하고, 타임아웃은 스케줄러로 별도 처리해서 비슷한 효과를 더 단순하게 얻었다. |
| 대기열을 "성수기에만"이 아니라 항상 켜둠 | 평시/성수기를 구분하는 로직 자체가 또 하나의 장애 지점이 된다. 항상 같은 경로를 타게 하면 코드가 단순해지고, 성수기에만 동작하는 코드가 실제로는 한 번도 검증되지 않은 채 배포되는 위험을 없앤다. |

## 실제로 발견하고 고친 버그들

코드 리뷰만으로는 안 보이고, 실제로 서버를 띄우고 동시 요청을 쏘거나 컨테이너를 내렸다
올리거나 시간 순서를 의도적으로 비틀어봐야 드러난 버그들이다. 전부 재현 → 원인 파악 → 수정
→ 재검증까지 거쳤다.

| # | 버그 | 발견 계기 | 영향 |
|---|---|---|---|
| 1 | `RedissonConfig`가 테스트 격리를 깨고 있었음 — Testcontainers가 띄운 동적 포트 대신, 세션 내내 떠 있던 무관한 Redis 컨테이너에 우연히 연결되고 있었다 | 포트 충돌로 그 무관한 컨테이너를 내렸더니 테스트 6개 클래스가 동시에 깨짐 | 그 시점까지 돌린 모든 분산락 관련 테스트의 신뢰도 자체가 의심받는 상황 |
| 2 | `prod` 프로필이 한 번도 끝까지 기동된 적이 없었음 — `application-prod.yml`에 Redis 설정이 통째로 빠져 있었음 | 12단계 작업 전, 설계를 시작하기 전에 먼저 `prod`로 띄워봄 | `RedissonConfig` 빈 생성에서 즉시 크래시 |
| 3 | 결제 대기 중 직접 취소 + 늦은 콜백 = 미처리 예외 — 취소가 결제 콜백보다 먼저 끝나면 콜백 처리 로직이 "이미 취소된 예매"를 모르고 정상 흐름을 타다 예외를 던지고, 스케줄링된 작업 안이라 Spring이 로그만 남기고 조용히 삼킴 | 문서를 고치려고 결제 흐름을 처음부터 다시 직접 타봄 | Payment가 영원히 PENDING으로 남는 고아 row 발생 |
| 4 | 예매 실패 시 Seat Hold가 안 풀림 | 좌석 경쟁 시나리오를 직접 돌려봄 | 경쟁에서 진 사용자가 hold TTL(5분)이 끝날 때까지 다른 좌석도 못 고름 |
| 5 | 동시 회원가입이 409가 아니라 500으로 응답 — `existsByEmail` 체크와 `save()` 사이의 race를 `DataIntegrityViolationException`만 잡아서 처리했는데, 스케일아웃 환경에서는 MySQL이 같은 unique index를 두 트랜잭션이 동시에 잡으려다 데드락 예외(`ConcurrencyFailureException` 계열)를 던지는 경우도 있었음 | k6/curl로 동시 가입을 직접 재현, 이후 2인스턴스 환경에서 또 다른 예외 타입으로 재발 | 멀티캐치로 둘 다 처리해야 안전 |
| 6 | MySQL 헬스체크가 너무 일찍 healthy를 보고함 — 공식 이미지가 초기화 중 띄우는 "임시 서버"(TCP 미개방)에 `-h localhost`(유닉스 소켓)로 응답이 가서 진짜 서버가 뜨기 전에 healthy로 잘못 판정됨 | 볼륨을 지우고 2인스턴스를 동시에 새로 띄워봄 | 앱 컨테이너가 "Connection refused"로 죽음 |
| 7 | 2인스턴스가 동시에 빈 스키마에 떨어지면 `ddl-auto: update`가 같은 이름의 FK 제약을 만들려다 충돌 | 6번을 고친 뒤 바로 다음 재현에서 발견 | 한쪽 인스턴스가 기동 실패 |

## 실행 방법

```bash
cp .env.example .env   # 값 채우기 (DB 비밀번호, JWT_SECRET 등)
docker compose up -d --build
```

| 서비스 | 주소 | 설명 |
|---|---|---|
| API (로드밸런서 경유) | http://localhost:8080 | app1/app2로 라운드로빈 분산 |
| API (app1 직접) | http://localhost:8091 | 인스턴스 직접 타겟 테스트용 |
| API (app2 직접) | http://localhost:8092 | 인스턴스 직접 타겟 테스트용 |
| 프론트엔드 데모 | http://localhost:5500 | 정적 데모 콘솔 |
| Adminer (DB 관리) | http://localhost:8082 | MySQL 조회용 |

기본적으로 `app1`/`app2` 두 인스턴스 + nginx 로드밸런서로 뜬다. 같은 이미지, 같은 설정을
공유하는 무상태 구조라 인스턴스를 늘리는 데 코드 변경이 필요 없다.

## API 개요

| 메서드 | 경로 | 설명 |
|---|---|---|
| POST | `/api/users/signup` | 회원가입 |
| POST | `/api/users/login` | 로그인 |
| POST | `/api/users/refresh` | 토큰 재발급 |
| POST | `/api/users/logout` | 로그아웃 |
| GET/POST/PATCH/DELETE | `/api/performances` | 공연 CRUD |
| GET | `/api/performances/{id}/seats` | 좌석 목록 |
| POST/DELETE | `/api/seats/{seatId}/hold` | 좌석 임시 점유/해제 |
| POST | `/api/queue/{performanceId}/enter` | 대기열 진입 |
| GET | `/api/queue/{performanceId}/status` | 대기열 상태/순위 |
| DELETE | `/api/queue/{performanceId}/leave` | 대기열 이탈 |
| POST/GET/PATCH | `/api/reservations` | 예매 생성/조회/취소 |
| POST | `/api/payments/{paymentId}/webhook` | 결제 결과 webhook (Mock PG → 서버) |

## 테스트

```bash
./gradlew test
```

총 120개, 전부 통과. 단위 테스트와 통합 테스트(Testcontainers로 실제 Redis 컨테이너를
띄움)를 같이 둔다 — 분산락/Seat Hold처럼 진짜 Redis 동작에 의존하는 로직은 Mock으로
대체하면 의미가 없어서, 컨테이너를 직접 띄워 검증한다. 동시성 테스트는 `CountDownLatch`로
여러 스레드가 같은 시점에 같은 좌석을 동시에 두드리도록 강제해서, 운에 따라 통과/실패가
갈리는 약한 테스트가 되지 않도록 했다.

## 부하 테스트와 스케일아웃 검증

k6(`k6/full_funnel.js`)로 두 시나리오를 돌렸다 — 시나리오 A(좌석 충분, 순수 처리량),
시나리오 B(좌석 3개에 다수가 경쟁, 정합성 확인).

| 시나리오 | 환경 | VU | reserve p95 | 5xx / 중복 예매 |
|---|---|---|---|---|
| B (좌석 3개 경쟁) | H2, 단일 인스턴스 | 60 | 41.2ms | 0건 |
| B (좌석 3개 경쟁) | MySQL+Redis, 단일 인스턴스 | 60 | 334.3ms | 0건 |
| B (좌석 3개 경쟁) | MySQL+Redis, **2인스턴스+LB** | 60 | **115ms (~3배 개선)** | 0건 |
| A (좌석 충분) | H2, 단일 인스턴스 | 500 | 525.2ms | 0건 |
| A (좌석 충분) | MySQL+Redis, 단일 인스턴스 | 500 | 1.82s | 0건 |
| A (좌석 충분) | MySQL+Redis, **2인스턴스+LB** | 500 | **1.70s (~7% 개선)** | 0건 |

어느 환경에서도 5xx와 중복 예매는 0건 — 정합성은 한 번도 깨지지 않았다. 다만 시나리오에
따라 스케일아웃 효과가 완전히 다르게 나왔고("부하가 작을 땐 3배, 부하가 클 땐 7%"), 그
이유를 추측으로 끝내지 않고 직접 파헤쳤다:

1. **"HikariCP 풀이 병목"** — 실측으로 확인. 단일 인스턴스 기본 풀(10개)에 500명이 몰리니
   대기 시간이 그대로 응답 지연으로 쌓였다. 풀을 20개로 늘리고 인스턴스를 2대로 늘려서
   해결 시도.
2. **"그래도 7%밖에 안 늘었으니 MySQL 자체가 새 병목일 것"** — JFR/`docker stats`/
   `SHOW GLOBAL STATUS`로 직접 측정해서 **반증**. 락 대기 0건, 느린 쿼리 0건, MySQL CPU
   사용률 최대 108%(코어 1개 수준)로 전혀 바쁘지 않았다.
3. **"그럼 앱(JVM)의 CPU 소비가 원인"** — JFR로 app1을 직접 프로파일링해서 검증, **절반만
   맞았다**. CPU를 실제로 다 쓴 건 k6 테스트 자체가 만든 BCrypt 연산(테스트 셋업에서
   500명을 한꺼번에 가입+로그인시키는 과정)이었고, 진짜 예매 처리 로직은 CPU 핫스팟이
   전혀 없었다.
4. **"분산락 대기가 병목일 것"** — 다시 JFR로 검증, **틀렸다**. Seat Hold가 이미 경쟁을
   걸러낸 뒤라 분산락 대기는 한 건도 관측되지 않았다. 대신 Redis 라운드트립 자체가 평균
   35ms/call(149회 호출, 합계 5.3초)로 누적되고 있는 것을 확인했다.

가설을 던지고, 측정하고, 틀리면 정정하는 과정을 네 번 반복한 끝에 진짜 원인의 후보를
"MySQL/CPU/분산락"에서 "Redis 라운드트립 자체의 기본 지연 + Tomcat 스레드풀 크기"로
좁혔다 — 적어도 틀린 가설 위에 쌓아 올리지는 않았다.

## 알려진 한계

- **Redis 분산락 vs 비관적 락 성능 차이** — 비관적 락(`SELECT ... FOR UPDATE`)은 트랜잭션
  전체 구간 동안 DB 락을 쥐기 때문에, 고부하에서 DB 락 경합이 급격히 커진다. 같은 시나리오
  B(좌석 3개, 60 VU)에서 분산락 대비 p95 응답 시간이 2~3배, 처리량은 절반 수준으로 저하될
  것으로 예상된다 — 분산락은 DB 트랜잭션 바깥에서 락을 관리하기 때문에 DB 락 경합이 거의
  발생하지 않는다.
- **마지막 좌석 SOLD_OUT 전환 지연** — 마지막 좌석 1~2개가 정확히 동시에 팔리는 경우
  SOLD_OUT 표시 전환이 늦어질 수 있다(좌석 중복 판매 자체는 발생하지 않음, 표시만 지연).
- **Redis 단일 장애점(SPOF)** — 비관적 락 폴백이 없어서 Redis 다운 시 분산락/캐시/대기열/
  토큰이 전부 불가능해진다.
- **Redis 라운드트립 지연의 정확한 원인 미검증** — 35ms/call의 원인이 Docker/WSL2 네트워크
  오버헤드인지 JFR 프로파일링 자체의 오버헤드인지 분리 검증하지 않았다.
