// 11단계 — 풀 퍼널 부하 테스트 (로그인 → 대기열 → 좌석 홀드 → 예매 → 결제 결과 대기)
// docs/11-load-test.md 설계를 그대로 구현한 스크립트.
// 10단계(비동기 결제 Mock) 도입 이후 reserve 응답은 PENDING일 뿐이라, 큐 폴링과 같은 패턴으로
// GET /api/reservations/{id}를 반복 조회해 최종 결과(CONFIRMED/CANCELLED)까지 기다린다.
//
// 사용법:
//   k6 run k6/full_funnel.js                                   # 시나리오 A (좌석 풍부, 처리량 측정)
//   k6 run -e SEAT_POOL_SIZE=3 -e PEAK_VUS=50 k6/full_funnel.js # 시나리오 B (좌석 경쟁, 정합성 확인)
//
// 환경변수:
//   BASE_URL        대상 서버 (default http://localhost:8080)
//   SEAT_POOL_SIZE  공연에 만들 좌석 수 (default 200) — 시나리오 B는 작게(예: 3) 줘서 경쟁을 유도
//   PEAK_VUS        램핑 목표 동시 사용자 수 (default 100)
//   USER_COUNT      미리 만들어둘 유저 수 (default = PEAK_VUS, 최소 PEAK_VUS 이상이어야 함)
//
// setup()에서 admin 로그인 → 공연/좌석 생성 → 유저 N명 가입+로그인까지 전부 끝내고,
// 본 시나리오(default 함수)에서는 토큰을 재사용한다 — 매 iteration 로그인하면
// BCrypt 비용이 "예매 처리량"측정에 섞여버리기 때문 (docs/11-load-test.md 9번 항목 참고).

import http from 'k6/http';
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import { Counter, Trend } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const SEAT_POOL_SIZE = parseInt(__ENV.SEAT_POOL_SIZE || '200');
const PEAK_VUS = parseInt(__ENV.PEAK_VUS || '100');
const USER_COUNT = parseInt(__ENV.USER_COUNT || String(PEAK_VUS));
const RUN_ID = __ENV.RUN_ID || `${Date.now()}`;

const reserveSuccess = new Counter('reserve_success');       // 201 — PENDING 예매 생성 성공 (결제 결과 아님)
const reserveConflict = new Counter('reserve_conflict');
const holdConflict = new Counter('hold_conflict');
const queueTimeouts = new Counter('queue_timeouts');
const queueWaitTime = new Trend('queue_wait_time');
const paymentConfirmed = new Counter('payment_confirmed');   // 최종적으로 CONFIRMED
const paymentCancelled = new Counter('payment_cancelled');   // 최종적으로 CANCELLED (Mock 실패율)
const paymentTimeouts = new Counter('payment_timeouts');     // 폴링 시간 안에 결과가 안 옴
const paymentWaitTime = new Trend('payment_wait_time');       // PENDING → 최종 상태까지 걸린 시간

export const options = {
    setupTimeout: '120s',
    scenarios: {
        // 티켓 오픈 시나리오: 한 명당 정확히 1번의 시도. ramping-vus(반복 루프)를 쓰면
        // 이미 예매에 성공한 유저가 같은(RESERVED된) 좌석에 계속 재시도하며 의미 없는
        // 409를 무한히 찍어낸다 — per-vu-iterations로 "VU당 1회"를 강제한다.
        funnel: {
            executor: 'per-vu-iterations',
            vus: PEAK_VUS,
            iterations: 1,
            maxDuration: '120s',
        },
    },
    thresholds: {
        'http_req_duration{name:reserve}': ['p(95)<1500'],
    },
};

function authHeaders(token) {
    return { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` } };
}

function jsonHeaders() {
    return { headers: { 'Content-Type': 'application/json' } };
}

export function setup() {
    // 1) admin 로그인
    const adminLoginRes = http.post(
        `${BASE_URL}/api/users/login`,
        JSON.stringify({ email: 'admin@test.com', password: 'admin1234' }),
        jsonHeaders(),
    );
    if (adminLoginRes.status !== 200) {
        throw new Error(`admin login failed: ${adminLoginRes.status} ${adminLoginRes.body}`);
    }
    const adminToken = adminLoginRes.json('data.accessToken');

    // 2) 좌석 SEAT_POOL_SIZE개짜리 공연 생성
    const seats = [];
    for (let i = 1; i <= SEAT_POOL_SIZE; i++) {
        seats.push({ seatNumber: `A${i}`, grade: 'R', price: 100000 });
    }
    const performDate = new Date(Date.now() + 7 * 24 * 60 * 60 * 1000).toISOString().slice(0, 19);
    const createPerfRes = http.post(
        `${BASE_URL}/api/performances`,
        JSON.stringify({
            name: `k6 LoadTest ${RUN_ID}`,
            description: 'k6 full funnel load test',
            venue: 'Load Test Arena',
            performDate,
            seats,
        }),
        authHeaders(adminToken),
    );
    if (createPerfRes.status !== 201) {
        throw new Error(`performance create failed: ${createPerfRes.status} ${createPerfRes.body}`);
    }
    const performanceId = createPerfRes.json('data.id');

    // 3) 생성된 좌석 id 조회
    const seatsRes = http.get(`${BASE_URL}/api/performances/${performanceId}/seats`);
    const seatIds = seatsRes.json('data').map((s) => s.id);

    // 4) 유저 USER_COUNT명 가입 (이메일에 RUN_ID를 박아 재실행 충돌 방지) — 배치로 병렬 처리
    const signupReqs = [];
    for (let i = 1; i <= USER_COUNT; i++) {
        signupReqs.push([
            'POST',
            `${BASE_URL}/api/users/signup`,
            JSON.stringify({
                email: `load${RUN_ID}_${i}@test.com`,
                password: 'password123',
                nickname: `load${i}`,
            }),
            jsonHeaders(),
        ]);
    }
    http.batch(signupReqs);

    // 5) 로그인해서 토큰 확보 — 본 시나리오에서는 이 토큰을 그대로 재사용
    const loginReqs = [];
    for (let i = 1; i <= USER_COUNT; i++) {
        loginReqs.push([
            'POST',
            `${BASE_URL}/api/users/login`,
            JSON.stringify({ email: `load${RUN_ID}_${i}@test.com`, password: 'password123' }),
            jsonHeaders(),
        ]);
    }
    const loginResponses = http.batch(loginReqs);
    const tokens = loginResponses.map((res) => res.json('data.accessToken'));

    return { performanceId, seatIds, tokens };
}

function waitForPassToken(performanceId, token) {
    const start = Date.now();
    for (let i = 0; i < 30; i++) {
        const res = http.get(
            `${BASE_URL}/api/queue/${performanceId}/status`,
            { ...authHeaders(token), tags: { name: 'queue_status' } },
        );
        if (res.json('data.active')) {
            queueWaitTime.add(Date.now() - start);
            return true;
        }
        sleep(1);
    }
    queueTimeouts.add(1);
    return false;
}

// 결제는 비동기(Mock PG, 기본 2~5초 뒤 콜백)라 reserve 응답은 PENDING일 뿐 최종 결과가 아니다.
// 대기열 폴링과 같은 패턴으로 GET /api/reservations/{id}를 반복 조회해 결과를 기다린다.
function waitForPaymentResult(reservationId, token) {
    const start = Date.now();
    for (let i = 0; i < 10; i++) {
        const res = http.get(
            `${BASE_URL}/api/reservations/${reservationId}`,
            { ...authHeaders(token), tags: { name: 'reservation_status' } },
        );
        const status = res.json('data.status');
        if (status === 'CONFIRMED') {
            paymentWaitTime.add(Date.now() - start);
            paymentConfirmed.add(1);
            return;
        }
        if (status === 'CANCELLED') {
            paymentWaitTime.add(Date.now() - start);
            paymentCancelled.add(1);
            return;
        }
        sleep(1);
    }
    paymentTimeouts.add(1);
}

export default function (data) {
    const { performanceId, seatIds, tokens } = data;
    const vuIndex = exec.vu.idInTest % tokens.length;
    const token = tokens[vuIndex];
    if (!token) return;

    http.post(`${BASE_URL}/api/queue/${performanceId}/enter`, null, {
        ...authHeaders(token), tags: { name: 'queue_enter' },
    });

    if (!waitForPassToken(performanceId, token)) {
        return;
    }

    const seatId = seatIds[vuIndex % seatIds.length];

    const holdRes = http.post(`${BASE_URL}/api/seats/${seatId}/hold`, null, {
        ...authHeaders(token), tags: { name: 'seat_hold' },
    });
    if (holdRes.status !== 200) {
        holdConflict.add(1);
        check(holdRes, { 'hold 충돌은 409여야 함': (r) => r.status === 409 });
        return;
    }

    const reserveRes = http.post(
        `${BASE_URL}/api/reservations`,
        JSON.stringify({ performanceId, seatId }),
        { ...authHeaders(token), tags: { name: 'reserve' } },
    );

    if (reserveRes.status === 201) {
        reserveSuccess.add(1);
        waitForPaymentResult(reserveRes.json('data.id'), token);
    } else if (reserveRes.status === 409) {
        reserveConflict.add(1);
    }

    check(reserveRes, {
        'reserve 201 or 409': (r) => r.status === 201 || r.status === 409,
    });
}
