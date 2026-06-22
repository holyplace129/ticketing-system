# TicketFlow

공연 티켓 예매 시스템 포트폴리오 프로젝트. "좌석 한 자리에 수십~수백 명이 동시에 몰리는"
상황을 실제로 만들어보고, 어디서 무엇이 깨지는지 직접 재현하고 고치는 것에 초점을 맞췄다.
추측으로 "동시성 안전합니다"라고 적지 않고, 매 단계마다 실제로 동시 요청을 쏴서 검증했다.

## 핵심 포인트

- **좌석 중복 판매 0건** — Redis Lua 스크립트 기반 Seat Hold(원자적 임시 점유) + Redisson
  분산락으로 같은 좌석에 대한 동시 요청을 막는다. k6로 60~500명을 동시에 몰아넣는 부하
  테스트를 여러 차례 돌려봤고, 중복 예매·5xx 에러가 0건인 것을 직접 확인했다.
- **서버를 2대로 늘려도(스케일아웃) 안전성이 유지되는지 실제로 검증** — 단일 인스턴스에서
  안전하다고 코드로 보장되는 것과, 인스턴스 2대가 동시에 기동/동작할 때 안전한 것은 다른
  문제다. 실제로 2대를 띄워보다가 계획에 없던 인프라 버그 2개(MySQL 헬스체크 타이밍 레이스,
  동시 시드 계정 생성 데드락)를 발견하고 고쳤다.
- **부하 테스트 수치는 추정이 아니라 실측, 추정이 틀렸으면 정정** — "인스턴스를 늘렸는데
  왜 처리량이 별로 안 늘었지?"라는 질문에 "MySQL이 병목일 것"이라고 추측만 하지 않고,
  MySQL 지표 → JVM 프로파일링(JFR) → Redis/분산락 대기 분석까지 차례로 직접 측정해서
  가설을 검증/반증했다. 자세한 과정은 아래 [부하 테스트와 스케일아웃 검증](#부하-테스트와-스케일아웃-검증) 참고.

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
   — "동시 예매 경쟁"은 이미 1단계에서 끝나기 때문이다.

### 결제 — 비동기 Mock + 멱등성

실제 PG 연동 대신 자체 Mock(2~5초 랜덤 지연 후 성공/실패)을 비동기로 처리한다. 같은
결제에 대해 webhook이 중복 호출되거나, 타임아웃 스케줄러와 webhook이 동시에 같은 결제를
처리하려는 경쟁은 `Payment` 엔티티의 `@Version` 낙관적 락으로 막는다.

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

테스트 실행: `./gradlew test` (Testcontainers로 실제 Redis 컨테이너를 띄워서 통합 테스트
포함, 총 120개)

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
좁혔다 — 아직 완전히 결론 내지는 못했지만, 적어도 틀린 가설 위에 쌓아 올리지는 않았다.

## 알려진 한계

- 11단계 시나리오 C(비관적 락과의 수치 비교)는 git 히스토리 의존으로 보류 중.
- 마지막 좌석 1~2개가 정확히 동시에 팔리는 경우 SOLD_OUT 표시 전환이 늦어질 수 있다(좌석
  중복 판매 자체는 발생하지 않음, 표시만 지연).
- Redis가 단일 장애점(SPOF) — 비관적 락 폴백이 없어서 Redis 다운 시 분산락/캐시/대기열/
  토큰이 전부 불가능해진다.
- Redis 라운드트립 35ms/call의 정확한 원인(Docker/WSL2 네트워크 오버헤드 vs 프로파일링
  자체의 오버헤드)은 분리 검증하지 않았다.
