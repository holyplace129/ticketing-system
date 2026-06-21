'use strict';

/* ============================================================
 * State
 * ========================================================== */
const state = {
  baseUrl: localStorage.getItem('tf_baseUrl') || 'http://localhost:8080',
  token: localStorage.getItem('tf_token') || null,
  user: JSON.parse(localStorage.getItem('tf_user') || 'null'),
  currentPerformance: null,
  heldSeat: null,        // { seatId, seatNumber, expiresAt }
  queueActive: false,
  performanceListCache: [],
  timers: { seatPoll: null, queuePoll: null, holdCountdown: null, paymentPoll: null },
};

const el = (id) => document.getElementById(id);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/* ============================================================
 * Low-level HTTP + call log
 * ========================================================== */
async function request(method, path, body, token) {
  const url = state.baseUrl + path;
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers['Authorization'] = 'Bearer ' + token;

  const start = performance.now();
  let res, json;
  try {
    res = await fetch(url, { method, headers, body: body ? JSON.stringify(body) : undefined });
    json = await res.json().catch(() => ({}));
  } catch (e) {
    logCall(method, path, 0, Math.round(performance.now() - start), e.message);
    throw new Error('네트워크 오류 — 서버가 켜져 있는지, API 주소(' + state.baseUrl + ')가 맞는지 확인하세요.');
  }
  const ms = Math.round(performance.now() - start);
  logCall(method, path, res.status, ms, json.message);

  if (!res.ok || json.success === false) {
    const err = new Error(json.message || ('HTTP ' + res.status));
    err.code = json.code;
    err.status = res.status;
    throw err;
  }
  return json.data;
}

function api(method, path, body) {
  return request(method, path, body, state.token);
}

function logCall(method, path, status, ms, message) {
  const body = el('logBody');
  const ok = status >= 200 && status < 300;
  const line = document.createElement('div');
  line.className = 'log-line';
  line.innerHTML =
    `<span class="m-${method}">${method}</span> ${path} ` +
    `<span class="${ok ? 'status-ok' : 'status-err'}">${status || 'ERR'}</span> ` +
    `<span>${ms}ms</span>` + (message ? ` — ${escapeHtml(message)}` : '');
  body.prepend(line);
  while (body.children.length > 80) body.removeChild(body.lastChild);
}

function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

/* ============================================================
 * Toast
 * ========================================================== */
function toast(message, type = 'info') {
  const t = document.createElement('div');
  t.className = 'toast' + (type === 'error' ? ' error' : type === 'success' ? ' success' : '');
  t.textContent = message;
  el('toastContainer').appendChild(t);
  setTimeout(() => t.remove(), 3500);
}

/* ============================================================
 * View switching
 * ========================================================== */
function showView(id) {
  document.querySelectorAll('.view').forEach((v) => v.classList.add('hidden'));
  el(id).classList.remove('hidden');
  document.querySelectorAll('.nav-btn').forEach((b) => b.classList.toggle('active', b.dataset.view === id));
  if (id !== 'view-detail') stopDetailPolling();
}

/* ============================================================
 * Auth
 * ========================================================== */
function persistSession() {
  localStorage.setItem('tf_token', state.token || '');
  localStorage.setItem('tf_user', JSON.stringify(state.user || null));
}

function onLoginSuccess(data) {
  state.token = data.accessToken;
  state.user = { id: data.id, email: data.email, nickname: data.nickname, role: data.role };
  persistSession();
  renderUserBadge();
  el('nav').classList.remove('hidden');
  showView('view-list');
  loadPerformanceList();
}

async function login(email, password) {
  const data = await request('POST', '/api/users/login', { email, password }, null);
  onLoginSuccess(data);
  toast(`${data.nickname}님 환영합니다 (${data.role})`, 'success');
}

async function signup(email, password, nickname) {
  await request('POST', '/api/users/signup', { email, password, nickname }, null);
  toast('회원가입 완료! 로그인합니다.', 'success');
  await login(email, password);
}

function logout() {
  state.token = null;
  state.user = null;
  state.heldSeat = null;
  state.queueActive = false;
  persistSession();
  stopDetailPolling();
  el('nav').classList.add('hidden');
  el('userBadge').classList.add('hidden');
  showView('view-auth');
}

function renderUserBadge() {
  if (!state.user) return;
  el('userBadge').classList.remove('hidden');
  el('userInfo').textContent = `${state.user.nickname} (${state.user.role})`;
  el('newPerformanceBtn').classList.toggle('hidden', state.user.role !== 'ADMIN');
}

/* ============================================================
 * Performance list
 * ========================================================== */
async function loadPerformanceList() {
  const data = await api('GET', '/api/performances?page=0&size=50');
  state.performanceListCache = data.content;
  renderPerformanceCards(data.content);
}

function renderPerformanceCards(list) {
  const wrap = el('performanceCards');
  if (list.length === 0) {
    wrap.innerHTML = '<p style="color:var(--text-dim)">등록된 공연이 없습니다.</p>';
    return;
  }
  wrap.innerHTML = list.map((p) => `
    <div class="perf-card" data-id="${p.id}">
      <h3>${escapeHtml(p.name)}</h3>
      <div class="perf-meta">📍 ${escapeHtml(p.venue)}</div>
      <div class="perf-meta">🗓 ${formatDate(p.performDate)}</div>
      <div class="perf-meta">🎟 ${p.totalSeats}석</div>
      <span class="badge badge-${p.status}">${p.status}</span>
    </div>`).join('');
  wrap.querySelectorAll('.perf-card').forEach((c) => {
    c.addEventListener('click', () => loadDetail(Number(c.dataset.id)));
  });
}

function formatDate(iso) {
  if (!iso) return '-';
  return iso.replace('T', ' ').slice(0, 16);
}

/* ============================================================
 * Create performance (admin)
 * ========================================================== */
function buildSeatPayload(form) {
  const seats = [];
  const grades = [
    ['rCount', 'rPrice', 'R'],
    ['sCount', 'sPrice', 'S'],
    ['aCount', 'aPrice', 'A'],
  ];
  for (const [countKey, priceKey, grade] of grades) {
    const count = Number(form[countKey].value || 0);
    const price = Number(form[priceKey].value || 0);
    for (let i = 1; i <= count; i++) {
      seats.push({ seatNumber: `${grade}${i}`, grade, price });
    }
  }
  return seats;
}

async function createPerformance(form) {
  const seats = buildSeatPayload(form);
  if (seats.length === 0) throw new Error('좌석을 1개 이상 생성해야 합니다.');
  const performDate = form.performDate.value.length === 16 ? form.performDate.value + ':00' : form.performDate.value;
  await api('POST', '/api/performances', {
    name: form.name.value,
    description: form.description.value,
    venue: form.venue.value,
    performDate,
    seats,
  });
}

/* ============================================================
 * Performance detail + seat grid + queue + hold
 * ========================================================== */
async function loadDetail(id) {
  resetDetailState();
  const perf = await api('GET', `/api/performances/${id}`);
  state.currentPerformance = perf;
  el('performanceInfo').innerHTML = `
    <h2>${escapeHtml(perf.name)}</h2>
    <div class="perf-meta">📍 ${escapeHtml(perf.venue)} · 🗓 ${formatDate(perf.performDate)} · 🎟 ${perf.totalSeats}석</div>
    <span class="badge badge-${perf.status}">${perf.status}</span>`;

  await refreshQueueStatus(true);
  await refreshSeats();
  showView('view-detail');

  state.timers.seatPoll = setInterval(refreshSeats, 2500);
}

function resetDetailState() {
  stopDetailPolling();
  state.heldSeat = null;
  state.queueActive = false;
  el('holdPanel').classList.add('hidden');
  el('paymentPanel').classList.add('hidden');
  el('leaveQueueBtn').classList.add('hidden');
  el('enterQueueBtn').classList.remove('hidden');
  el('queueProgress').classList.add('hidden');
  el('seatSection').classList.add('hidden');
  el('seatLockedHint').classList.remove('hidden');
}

function stopDetailPolling() {
  clearInterval(state.timers.seatPoll);
  clearInterval(state.timers.queuePoll);
  clearInterval(state.timers.holdCountdown);
  clearInterval(state.timers.paymentPoll);
  state.timers.seatPoll = state.timers.queuePoll = state.timers.holdCountdown = state.timers.paymentPoll = null;
}

async function refreshSeats() {
  if (!state.currentPerformance) return;
  const seats = await api('GET', `/api/performances/${state.currentPerformance.id}/seats`);
  renderSeatGrid(seats);
}

function renderSeatGrid(seats) {
  const grid = el('seatGrid');
  grid.innerHTML = seats.map((s) => {
    const mine = state.heldSeat && state.heldSeat.seatId === s.id;
    let cls = 'seat-available';
    if (mine) cls = 'seat-mine';
    else if (s.status === 'HOLDING') cls = 'seat-holding';
    else if (s.status === 'RESERVED') cls = 'seat-reserved';
    return `<div class="seat ${cls}" data-id="${s.id}" data-number="${s.seatNumber}">
              <div>${escapeHtml(s.seatNumber)}</div>
              <div class="price">${s.price.toLocaleString()}원</div>
            </div>`;
  }).join('');
  grid.querySelectorAll('.seat-available').forEach((s) => {
    s.addEventListener('click', () => holdSeat(Number(s.dataset.id), s.dataset.number));
  });
}

/* ---------- queue ---------- */
async function refreshQueueStatus(silent) {
  const perfId = state.currentPerformance.id;
  const status = await api('GET', `/api/queue/${perfId}/status`);
  applyQueueStatus(status, silent);
  return status;
}

function applyQueueStatus(status, silent) {
  if (status.rank === null) {
    el('queueStatusText').textContent = '대기열에 들어가지 않았습니다.';
    el('enterQueueBtn').classList.remove('hidden');
    el('leaveQueueBtn').classList.add('hidden');
    el('queueProgress').classList.add('hidden');
    el('seatSection').classList.add('hidden');
    el('seatLockedHint').classList.remove('hidden');
    state.queueActive = false;
    return;
  }
  el('leaveQueueBtn').classList.remove('hidden');
  el('queueProgress').classList.remove('hidden');
  if (status.active) {
    state.queueActive = true;
    el('enterQueueBtn').classList.add('hidden');
    el('queueStatusText').textContent = '입장 가능! 좌석을 선택하세요.';
    el('queueProgress').querySelector('.progress-fill').style.width = '100%';
    el('seatLockedHint').classList.add('hidden');
    el('seatSection').classList.remove('hidden');
    clearInterval(state.timers.queuePoll);
    state.timers.queuePoll = null;
  } else {
    state.queueActive = false;
    el('enterQueueBtn').classList.add('hidden');
    el('queueStatusText').textContent =
      `대기 중 — 내 순서 ${status.position}번째 (예상 대기 ${status.estimatedWaitSeconds}초)`;
    el('queueProgress').querySelector('.progress-fill').style.width = '20%';
    el('seatSection').classList.add('hidden');
    el('seatLockedHint').classList.remove('hidden');
    if (!silent) toast('대기열에 입장했습니다.');
  }
}

async function enterQueue() {
  const perfId = state.currentPerformance.id;
  try {
    const status = await api('POST', `/api/queue/${perfId}/enter`);
    applyQueueStatus(status, false);
    if (!status.active && !state.timers.queuePoll) {
      state.timers.queuePoll = setInterval(() => refreshQueueStatus(true), 1500);
    }
  } catch (e) {
    toast(e.message, 'error');
  }
}

async function leaveQueue() {
  const perfId = state.currentPerformance.id;
  try {
    await api('DELETE', `/api/queue/${perfId}/leave`);
    resetDetailState();
    state.timers.seatPoll = setInterval(refreshSeats, 2500);
    refreshSeats();
    toast('대기열에서 나갔습니다.');
  } catch (e) {
    toast(e.message, 'error');
  }
}

/* ---------- seat hold ---------- */
async function holdSeat(seatId, seatNumber) {
  if (!state.queueActive) {
    toast('먼저 "예매하기"로 대기열을 통과해야 좌석을 선택할 수 있습니다.', 'error');
    return;
  }
  if (state.heldSeat) {
    toast('이미 선택한 좌석이 있습니다. 먼저 해제하세요.', 'error');
    return;
  }
  try {
    const data = await api('POST', `/api/seats/${seatId}/hold`);
    state.heldSeat = { seatId: data.seatId, seatNumber: data.seatNumber, expiresAt: Date.now() + data.holdTtlSeconds * 1000 };
    el('holdPanel').classList.remove('hidden');
    el('holdSeatLabel').textContent = `선택한 좌석: ${data.seatNumber}`;
    startHoldCountdown();
    refreshSeats();
  } catch (e) {
    toast(e.message, 'error');
    refreshSeats();
  }
}

function startHoldCountdown() {
  clearInterval(state.timers.holdCountdown);
  const tick = () => {
    const remain = Math.max(0, Math.round((state.heldSeat.expiresAt - Date.now()) / 1000));
    const mm = String(Math.floor(remain / 60)).padStart(1, '0');
    const ss = String(remain % 60).padStart(2, '0');
    el('holdCountdown').textContent = `${mm}:${ss}`;
    if (remain <= 0) {
      clearInterval(state.timers.holdCountdown);
      state.heldSeat = null;
      el('holdPanel').classList.add('hidden');
      toast('좌석 선택 시간이 만료됐습니다.', 'error');
      refreshSeats();
    }
  };
  tick();
  state.timers.holdCountdown = setInterval(tick, 1000);
}

async function releaseHold() {
  if (!state.heldSeat) return;
  try {
    await api('DELETE', `/api/seats/${state.heldSeat.seatId}/hold`);
    state.heldSeat = null;
    clearInterval(state.timers.holdCountdown);
    el('holdPanel').classList.add('hidden');
    refreshSeats();
    toast('좌석 선택을 취소했습니다.');
  } catch (e) {
    toast(e.message, 'error');
  }
}

// 예매 요청은 결제 대기(PENDING) 상태로 즉시 끝난다 — Mock PG가 2~5초 뒤 비동기로 결과를 알려준다
// (docs/10-payment-mock-sync-vs-async.md). 그래서 여기서 바로 "성공"을 띄우지 않고
// 대기열 폴링과 같은 패턴으로 결제 결과를 폴링해서 PENDING → CONFIRMED/CANCELLED 전환을 기다린다.
async function reserve() {
  if (!state.heldSeat) return;
  try {
    const data = await api('POST', '/api/reservations', {
      performanceId: state.currentPerformance.id,
      seatId: state.heldSeat.seatId,
    });
    clearInterval(state.timers.holdCountdown);
    el('holdPanel').classList.add('hidden');
    el('paymentPanel').classList.remove('hidden');
    el('paymentStatusText').textContent = `좌석 ${data.seatNumber} 결제 확인 중... (보통 2~5초)`;
    await refreshQueueStatus(true); // 서버가 예매 요청 시점에 이미 큐 슬롯을 반납하므로 상태 다시 확인
    pollPaymentResult(data.id);
  } catch (e) {
    // 백엔드가 예매 실패 시 이 좌석의 hold를 자동으로 풀어준다(SEAT_ALREADY_RESERVED 등) — 단,
    // LOCK_ACQUISITION_FAILED("지금 혼잡함")는 hold를 그대로 유지하고 재시도를 유도하는 케이스라
    // 예외로 둔다. 화면도 백엔드 상태와 맞춰야 "선택 취소"를 눌러도 SEAT_HOLD_NOT_FOUND만 또
    // 뜨는 혼란스러운 상태가 안 생긴다.
    if (e.code !== 'LOCK_ACQUISITION_FAILED') {
      clearInterval(state.timers.holdCountdown);
      state.heldSeat = null;
      el('holdPanel').classList.add('hidden');
      refreshSeats();
    }
    toast(e.message, 'error');
  }
}

function pollPaymentResult(reservationId) {
  clearInterval(state.timers.paymentPoll);
  state.timers.paymentPoll = setInterval(async () => {
    try {
      const r = await api('GET', `/api/reservations/${reservationId}`);
      if (r.status === 'CONFIRMED') {
        finishPaymentPolling();
        toast(`결제 성공! 예매가 확정됐습니다. (좌석 ${r.seatNumber})`, 'success');
        refreshSeats();
      } else if (r.status === 'CANCELLED') {
        finishPaymentPolling();
        toast('결제에 실패해서 예매가 취소됐습니다. 다시 시도해주세요.', 'error');
        refreshSeats();
      }
      // PENDING이면 다음 틱에 다시 확인
    } catch (e) {
      finishPaymentPolling();
      toast(e.message, 'error');
    }
  }, 1500);
}

function finishPaymentPolling() {
  clearInterval(state.timers.paymentPoll);
  state.timers.paymentPoll = null;
  state.heldSeat = null;
  el('paymentPanel').classList.add('hidden');
}

/* ============================================================
 * My reservations
 * ========================================================== */
async function loadMyReservations() {
  const list = await api('GET', '/api/reservations');
  const wrap = el('myReservations');
  if (list.length === 0) {
    wrap.innerHTML = '<p style="color:var(--text-dim)">예매 내역이 없습니다.</p>';
    return;
  }
  wrap.innerHTML = list.map((r) => `
    <div class="resv-card">
      <h3>${escapeHtml(r.performanceName)}</h3>
      <div class="resv-meta">좌석 ${escapeHtml(r.seatNumber)} (${r.grade}) · ${r.price.toLocaleString()}원</div>
      <div class="resv-meta">예매일 ${formatDate(r.reservedAt)}</div>
      <span class="badge badge-${r.status}">${r.status}</span>
      ${r.status === 'CONFIRMED' ? `<div style="margin-top:8px"><button class="btn btn-ghost cancel-btn" data-id="${r.id}">예매 취소</button></div>` : ''}
    </div>`).join('');
  wrap.querySelectorAll('.cancel-btn').forEach((b) => {
    b.addEventListener('click', async () => {
      try {
        await api('PATCH', `/api/reservations/${b.dataset.id}/cancel`);
        toast('예매를 취소했습니다.');
        loadMyReservations();
      } catch (e) {
        toast(e.message, 'error');
      }
    });
  });
}

/* ============================================================
 * Concurrency demo
 * ========================================================== */
async function loadDemoPerformances() {
  const data = await api('GET', '/api/performances?page=0&size=50');
  const sel = el('demoPerformanceSelect');
  sel.innerHTML = data.content.map((p) => `<option value="${p.id}">${escapeHtml(p.name)}</option>`).join('');
  if (data.content.length) await loadDemoSeats(data.content[0].id);
}

async function loadDemoSeats(performanceId) {
  const seats = await api('GET', `/api/performances/${performanceId}/seats?status=AVAILABLE`);
  const sel = el('demoSeatSelect');
  sel.innerHTML = seats.map((s) => `<option value="${s.id}">${s.seatNumber} (${s.grade}, ${s.price.toLocaleString()}원)</option>`).join('');
  if (seats.length === 0) sel.innerHTML = '<option value="">선택 가능한 좌석 없음</option>';
}

// 동시성 데모용 — 짧게 몇 번만 폴링해서 결제 결과(PENDING이 아닌 상태)가 나오면 바로 반환
async function pollOnce(performanceId, reservationId, token) {
  for (let i = 0; i < 8; i++) {
    const r = await request('GET', `/api/reservations/${reservationId}`, null, token);
    if (r.status !== 'PENDING') return r.status;
    await sleep(1000);
  }
  return 'PENDING';
}

async function enterQueueAndWaitActive(token, performanceId) {
  let res = await request('POST', `/api/queue/${performanceId}/enter`, null, token);
  if (res.active) return true;
  for (let i = 0; i < 8; i++) {
    await sleep(400);
    res = await request('GET', `/api/queue/${performanceId}/status`, null, token);
    if (res.active) return true;
  }
  return false;
}

async function runConcurrencyDemo() {
  const performanceId = Number(el('demoPerformanceSelect').value);
  const seatId = Number(el('demoSeatSelect').value);
  const n = Math.min(30, Math.max(2, Number(el('demoUserCount').value)));
  const autoReserve = el('demoAutoReserve').checked;
  if (!performanceId || !seatId) {
    toast('공연/좌석을 먼저 선택하세요.', 'error');
    return;
  }

  const runBtn = el('runDemoBtn');
  runBtn.disabled = true;
  const summary = el('demoSummary');
  const results = el('demoResults');
  summary.classList.remove('hidden');
  summary.textContent = `데모 유저 ${n}명 생성 중...`;
  results.innerHTML = '';

  const runId = Date.now();
  const users = Array.from({ length: n }, (_, i) => ({
    idx: i + 1,
    email: `demo_${runId}_${i + 1}@test.com`,
    password: 'password123',
    nickname: `데모${i + 1}`,
    token: null,
  }));

  // 카드 미리 렌더 (pending)
  results.innerHTML = users.map((u) => `
    <div class="demo-user-card pending" id="demo-user-${u.idx}">
      <div>${u.nickname}</div>
      <div class="result-line">대기열 통과 중...</div>
    </div>`).join('');

  try {
    await Promise.all(users.map((u) => request('POST', '/api/users/signup', { email: u.email, password: u.password, nickname: u.nickname }, null)));
    summary.textContent = '로그인 중...';
    await Promise.all(users.map(async (u) => {
      const data = await request('POST', '/api/users/login', { email: u.email, password: u.password }, null);
      u.token = data.accessToken;
    }));

    summary.textContent = '전원 대기열 통과 대기 중...';
    await Promise.all(users.map(async (u) => {
      const ok = await enterQueueAndWaitActive(u.token, performanceId);
      const card = el(`demo-user-${u.idx}`);
      if (!ok) {
        card.className = 'demo-user-card fail';
        card.querySelector('.result-line').textContent = '❌ 대기열 통과 실패';
        u.ready = false;
      } else {
        card.querySelector('.result-line').textContent = '대기열 통과 — 발사 대기';
        u.ready = true;
      }
    }));

    const readyUsers = users.filter((u) => u.ready);
    summary.textContent = `🚀 ${readyUsers.length}명이 동시에 같은 좌석(id=${seatId})에 hold 요청을 보냅니다...`;

    const fireStart = performance.now();
    let winner = null;
    const holdPromises = readyUsers.map((u) => {
      const card = el(`demo-user-${u.idx}`);
      const t0 = performance.now();
      return request('POST', `/api/seats/${seatId}/hold`, null, u.token)
        .then((data) => {
          const ms = Math.round(performance.now() - t0);
          card.className = 'demo-user-card success';
          card.querySelector('.result-line').textContent = '✅ 선택 성공';
          card.insertAdjacentHTML('beforeend', `<div class="timing">${ms}ms</div>`);
          if (!winner) winner = u;
        })
        .catch((e) => {
          const ms = Math.round(performance.now() - t0);
          card.className = 'demo-user-card fail';
          card.querySelector('.result-line').textContent = `❌ ${e.code || '실패'}`;
          card.insertAdjacentHTML('beforeend', `<div class="timing">${ms}ms — ${escapeHtml(e.message)}</div>`);
        });
    });

    await Promise.allSettled(holdPromises);
    const totalMs = Math.round(performance.now() - fireStart);
    const successCount = winner ? 1 : 0;

    if (winner && autoReserve) {
      summary.textContent = `홀드 경쟁 종료 (${totalMs}ms) — 성공 1명 / 충돌 ${readyUsers.length - 1}명. 성공한 유저로 예매를 진행합니다...`;
      const winnerCard = el(`demo-user-${winner.idx}`);
      try {
        const resv = await request('POST', '/api/reservations', { performanceId, seatId }, winner.token);
        winnerCard.insertAdjacentHTML('beforeend', `<div class="timing">📨 예매 신청됨 (PENDING) — 결제 확인 중...</div>`);
        // 결제는 비동기(Mock PG)라 바로 CONFIRMED가 아니다 — 짧게 폴링해서 최종 결과까지 보여준다.
        const finalStatus = await pollOnce(performanceId, resv.id, winner.token);
        winnerCard.insertAdjacentHTML('beforeend',
          finalStatus === 'CONFIRMED'
            ? `<div class="timing">🎉 결제 성공 — 예매 확정 (${resv.seatNumber})</div>`
            : `<div class="timing">💳 결제 실패 — 예매 취소됨</div>`);
      } catch (e) {
        winnerCard.insertAdjacentHTML('beforeend', `<div class="timing">예매 실패: ${escapeHtml(e.message)}</div>`);
      }
    }

    summary.textContent =
      `결과 — 동시 시도 ${readyUsers.length}명 중 성공 ${successCount}명 / 충돌 ${readyUsers.length - successCount}명 ` +
      `(hold 요청 발사~전원 응답까지 ${totalMs}ms). 좌석은 정확히 1명에게만 배정됩니다.`;
    loadDemoSeats(performanceId);
  } catch (e) {
    summary.textContent = '데모 실행 중 오류: ' + e.message;
    toast(e.message, 'error');
  } finally {
    runBtn.disabled = false;
  }
}

/* ============================================================
 * Wiring
 * ========================================================== */
function wireAuth() {
  document.querySelectorAll('.auth-tab').forEach((tab) => {
    tab.addEventListener('click', () => {
      document.querySelectorAll('.auth-tab').forEach((t) => t.classList.remove('active'));
      tab.classList.add('active');
      el('loginForm').classList.toggle('hidden', tab.dataset.tab !== 'login');
      el('signupForm').classList.toggle('hidden', tab.dataset.tab !== 'signup');
    });
  });

  el('loginForm').addEventListener('submit', async (ev) => {
    ev.preventDefault();
    const f = ev.target;
    try { await login(f.email.value, f.password.value); } catch (e) { toast(e.message, 'error'); }
  });

  el('signupForm').addEventListener('submit', async (ev) => {
    ev.preventDefault();
    const f = ev.target;
    try { await signup(f.email.value, f.password.value, f.nickname.value); } catch (e) { toast(e.message, 'error'); }
  });

  document.querySelectorAll('[data-quick]').forEach((b) => {
    b.addEventListener('click', async () => {
      const creds = b.dataset.quick === 'admin'
        ? { email: 'admin@test.com', password: 'admin1234' }
        : { email: 'user@test.com', password: 'password123' };
      try { await login(creds.email, creds.password); } catch (e) { toast(e.message, 'error'); }
    });
  });

  el('logoutBtn').addEventListener('click', logout);
}

function wireNav() {
  document.querySelectorAll('.nav-btn').forEach((b) => {
    b.addEventListener('click', () => {
      showView(b.dataset.view);
      if (b.dataset.view === 'view-list') loadPerformanceList();
      if (b.dataset.view === 'view-my') loadMyReservations();
      if (b.dataset.view === 'view-demo') loadDemoPerformances();
    });
  });
}

function wireList() {
  el('refreshListBtn').addEventListener('click', loadPerformanceList);
  el('newPerformanceBtn').addEventListener('click', () => el('createModal').classList.remove('hidden'));
  el('cancelCreateBtn').addEventListener('click', () => el('createModal').classList.add('hidden'));
  el('createPerformanceForm').addEventListener('submit', async (ev) => {
    ev.preventDefault();
    try {
      await createPerformance(ev.target);
      el('createModal').classList.add('hidden');
      ev.target.reset();
      toast('공연을 등록했습니다.', 'success');
      loadPerformanceList();
    } catch (e) {
      toast(e.message, 'error');
    }
  });
}

function wireDetail() {
  el('backToListBtn').addEventListener('click', () => { showView('view-list'); loadPerformanceList(); });
  el('enterQueueBtn').addEventListener('click', enterQueue);
  el('leaveQueueBtn').addEventListener('click', leaveQueue);
  el('reserveBtn').addEventListener('click', reserve);
  el('releaseHoldBtn').addEventListener('click', releaseHold);
}

function wireMy() {
  el('refreshMyBtn').addEventListener('click', loadMyReservations);
}

function wireDemo() {
  el('demoPerformanceSelect').addEventListener('change', (ev) => loadDemoSeats(Number(ev.target.value)));
  el('runDemoBtn').addEventListener('click', runConcurrencyDemo);
}

function wireMisc() {
  el('baseUrlInput').value = state.baseUrl;
  el('baseUrlInput').addEventListener('change', (ev) => {
    state.baseUrl = ev.target.value.trim().replace(/\/$/, '');
    localStorage.setItem('tf_baseUrl', state.baseUrl);
    toast('API 주소를 변경했습니다: ' + state.baseUrl);
  });

  const logPanel = document.querySelector('.log-panel');
  el('logToggle').addEventListener('click', () => logPanel.classList.toggle('open'));
}

/* ============================================================
 * Bootstrap
 * ========================================================== */
async function bootstrap() {
  wireAuth(); wireNav(); wireList(); wireDetail(); wireMy(); wireDemo(); wireMisc();

  if (state.token && state.user) {
    try {
      await api('GET', '/api/reservations'); // 토큰 유효성 확인용 호출
      renderUserBadge();
      el('nav').classList.remove('hidden');
      showView('view-list');
      loadPerformanceList();
      return;
    } catch (e) {
      logout();
    }
  }
  showView('view-auth');
}

bootstrap();
