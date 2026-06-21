# TicketFlow Demo Console (프론트엔드)

백엔드 API를 코드/curl 없이 화면으로 눌러보면서 테스트하기 위한 아주 단순한 정적 SPA.
빌드 도구 없음 (vanilla HTML/CSS/JS), 그냥 정적 서버로 띄우면 됨.

## 실행

1. 백엔드를 `dev` 프로필로 띄운다 (Redis 필요).
   ```
   ./gradlew bootRun --args="--spring.profiles.active=dev"
   ```
2. 이 폴더를 정적 서버로 띄운다 (백엔드와 다른 포트면 충분 — CORS는 `SecurityConfig`에서 모든 origin 허용해둠).
   ```
   cd frontend
   python3 -m http.server 5500
   ```
3. 브라우저에서 `http://localhost:5500` 접속. 상단의 API 주소 입력칸이 `http://localhost:8080`을 가리키는지 확인.

## 시드 계정 (DataInitializer, dev 프로필)

- 일반 유저: `user@test.com` / `password123`
- 관리자: `admin@test.com` / `admin1234`

로그인 화면의 "시드 계정으로 바로 시작" 버튼으로 즉시 로그인 가능.

## 화면 구성

- **공연 목록**: 관리자로 로그인하면 "+ 공연 등록"으로 좌석(R/S/A 등급별 매수·가격)을 일괄 생성해 공연을 만들 수 있음.
- **공연 상세**: "예매하기"로 대기열 입장 → 통과하면 좌석 클릭 → hold(5분 카운트다운) → "예매 확정". 좌석 색상이 선택가능/선택중(타인)/예매완료/내가 선택중으로 구분됨.
- **내 예매**: 예매 내역 조회/취소.
- **동시성 데모**: 가상 유저 N명을 즉석에서 만들어 대기열을 통과시킨 뒤, **같은 좌석**에 정확히 같은 순간 hold 요청을 동시에 쏴서 결과를 실시간으로 보여준다. Seat Hold(Redis Lua 원자 연산)가 1명만 통과시키는 걸 화면으로 직접 확인할 수 있음 — `docs/11-load-test.md`에서 k6로 확인했던 것과 같은 동작을 브라우저에서 재현.
- 화면 하단 "호출 로그"를 펼치면 모든 API 호출(메서드/경로/상태코드/응답시간)이 실시간으로 찍힌다.

## 알아둘 점

- 인증은 Bearer 토큰 방식(쿠키 아님)이라 CORS를 모든 origin에 열어둬도 안전하다고 판단해서
  `SecurityConfig#corsConfigurationSource()`에서 `allowedOriginPatterns("*")`로 설정함 — 로컬 데모 용도.
  운영에 그대로 배포할 거면 특정 origin으로 좁혀야 함.
- 동시성 데모에서 만드는 데모 유저는 실제 DB에 저장되는 일반 유저다 (H2 인메모리라 앱 재시작하면 사라짐).
