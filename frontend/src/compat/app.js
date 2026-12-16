import { request } from '../api';
import { configureCategories } from '../content-categories';
import { avatarMarkup, createProfile } from './profile.js';
import { createManagement } from './management.js';
import { createLibrary } from './library.js';
import { emptyState, skeleton, initializeShell } from './ui.js';
import { createCommunity } from './community.js';

const $ = (id) => document.getElementById(id);
const form = $('filters');
const date = $('date');
const start = $('start');
const end = $('end');
const firstHandle = $('drag-start');
const lastHandle = $('drag-end');
const seatMessages = {
  available: '可预约', occupied: '已占用', closed: '不可约', unreleased: '尚未放号',
  past: '已过开始时间', invalid: '时段无效', pending: '待更新',
};
const recordMessages = { booked: '已预约', checked_in: '已签到', cancelled: '已取消', missed: '未签到', completed: '已结束' };
const zoneNames = { A区: 'A 区', B区: 'B 区', C区: 'C 区' };
const escapes = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
const escape = (value) => String(value ?? '').replace(/[&<>"']/g, (character) => escapes[character]);
const asMinutes = (clock) => Number(clock.slice(0, 2)) * 60 + Number(clock.slice(3));
const clockText = (value) => String(Math.floor(value / 60)).padStart(2, '0') + ':' + String(value % 60).padStart(2, '0');
const timeFormat = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
const dayFormat = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', month: 'long', day: 'numeric', weekday: 'short' });
const state = { page: 'home', user: null, floors: [], results: null, selected: null, loading: true };
let availabilityRequest;
let queryTimer;
let toastTimer;
let toastHideTimer;
let requestKey;
let requestSignature;
let submitting = false;
let recordsRequest = 0;
let scanRequest = 0;
let recordCache = [];
let showArchived = false;
const shell = initializeShell();


async function api(path, body, options = {}) {
 const user = state.user;
 try { const result = await request(path, body, options.signal, options.headers); if(user && user!==state.user)throw new DOMException('请求已取消','AbortError');return result; }
 catch(error){
   if (error.status === 401 && user && !['TUNNEL_ACCESS_REQUIRED', 'INVALID_API_RESPONSE'].includes(error.code)) {
     endSession('登录已过期，请重新登录。');
   }
   throw error;
 }
}

function message(element, text) {
  if (!element) return;
  element.textContent = text ?? '';
  element.hidden = !text;
}
function toast(text) {
  message($('toast'), text);
  clearTimeout(toastTimer);
  clearTimeout(toastHideTimer);
  $('toast').classList.remove('leaving');
  toastTimer = setTimeout(() => {
    $('toast').classList.add('leaving');
    toastHideTimer = setTimeout(() => message($('toast'), ''), 180);
  }, 3500);
}
function selectedFloor() {
  return state.floors.find((floor) => floor.id === $('floor').value);
}
function normalizeTime(value) {
  const input = value.trim().replace('：', ':');
  const parts = /^(\d{1,2}):(\d{2})$/.exec(input) ?? /^(\d{2})(\d{2})$/.exec(input);
  if (!parts || Number(parts[1]) > 23 || Number(parts[2]) > 59) return '';
  return parts[1].padStart(2, '0') + ':' + parts[2];
}
function readFilters() {
  return { floor: $('floor').value, date: date.value, start: normalizeTime(start.value), end: normalizeTime(end.value) };
}
function queryKey(input) {
  return [input.floor, input.date, input.start, input.end].join('|');
}
function currentResults() {
  return !state.loading && state.results && queryKey(readFilters()) === queryKey({
    floor: state.results.floor.id, date: state.results.date, start: state.results.start, end: state.results.end,
  }) ? state.results : null;
}
function currentItem() {
  if (state.results?.floor.id !== $('floor').value) return null;
  return state.results.items.find((item) => item.id === state.selected && item.kind === kind()) ?? null;
}
function kind() {
  return state.page === 'rooms' ? 'room' : 'seat';
}
function noun() {
  return kind() === 'seat' ? '座位' : '研讨间';
}
function floorOptions(floors) {
  return floors.map((floor) => '<option value="' + floor.id + '">' + escape(floor.floor) + '</option>').join('');
}

function endSession(notice) {
  state.user = null;
  recordCache = [];
  $('record-search').value = '';
  $('record-status').value = '';
  state.results = null;
  state.selected = null;
  requestSignature = null;
  clearTimeout(queryTimer);
  availabilityRequest?.abort();
  recordsRequest++;
  scanRequest++;
  community.clear();
  library.clear();
  showArchived = false;
  $('dialog').close();
  for (const id of ['record-list', 'scan-content', 'dialog-content', 'plan', 'busy-spans']) {
    $(id).replaceChildren();
  }
  message($('booking-message'), '');
  message($('toast'), '');
  renderNavigation();
  message($('auth-error'), notice);
  $('auth-title').focus();
}
function renderNavigation() {
  if(state.page==='manor-admin'&&state.user&&state.user.role!=='admin'){state.page='manor';location.hash='manor';}
  document.body.classList.toggle('island-page',!!state.user&&state.page==='manor');
  window.dispatchEvent(new CustomEvent('space:session',{detail:{page:state.page,user:state.user}}));
  const signedIn = Boolean(state.user);
  document.body.classList.toggle('signed-in', signedIn);
  $('topbar').hidden = !signedIn;
  shell.close();
  shell.sync();
  const titles = { home: '首页', seats: '自习选座', rooms: '预约研讨间', mine: '我的预约', forum: '图书馆论坛', admin: '值班管理', library: '馆藏与借阅', scan: '座位签到', operations:'通知与待办',calendar:'开放日历',circulation:'馆藏运营',service:'候补与工单',reports:'运营报告',manor:'Lib庄园','manor-admin':'庄园管理' };
  $('breadcrumb').textContent = state.bookId && state.page === 'library' ? '图书详情' : titles[state.page];
  document.title = (signedIn ? titles[state.page] : '欢迎回来') + ' · Libflow';
  const isWorkspace = state.page === 'seats' || state.page === 'rooms';
  $('workspace').hidden = !signedIn || !isWorkspace;
  $('records').hidden = !signedIn || (state.page !== 'mine' && state.page !== 'admin');
  $('record-filters').hidden = state.page === 'admin' && !(state.user?.role==='admin'||state.user?.permissions?.includes('space.manage'));
  $('forum').hidden = !signedIn || state.page !== 'forum';
  $('library').hidden = !signedIn || state.page !== 'library';
  $('scan').hidden = !signedIn || state.page !== 'scan';
  $('main-nav').hidden = !signedIn;
  $('workspace-footer').hidden = !signedIn || state.page === 'manor';
  $('account').hidden = !signedIn;
  $('account').innerHTML = signedIn ? avatarMarkup(state.user,escape) + '<span class="account-copy">' + escape(state.user.name) + '<small>' + (state.user.role === 'admin' ? '值班管理员' : '读者账户') + '</small></span>' : '';
  document.querySelector('[data-page="admin"]').hidden = !(state.user?.role==='admin'||state.user?.permissions?.includes('space.manage'));
  for(const [page,permission] of [['circulation','library.manage'],['reports','reports.view']]) document.querySelector('[data-page="'+page+'"]').hidden=!(state.user?.role==='admin'||state.user?.permissions?.includes(permission));
  $('auth-entry').hidden = signedIn;
  if (!signedIn) {
    message($('auth-context'), state.page === 'scan' ? '登录后继续座位签到。' : '登录后使用图书馆预约和论坛。');
    if (state.ready && !$('auth-form')) renderAuth();
    return;
  }
  $('account').setAttribute('aria-label', '账户：' + state.user.name);
  $('auth-content').replaceChildren();
  for (const link of document.querySelectorAll('[data-page]')) {
    link.title = link.querySelector('.nav-label').textContent;
    if (link.dataset.page === state.page) link.setAttribute('aria-current', 'page');
    else link.removeAttribute('aria-current');
  }
  if (isWorkspace) {
    $('page-title').textContent = kind() === 'seat' ? '自习选座' : '预约研讨间';
    renderMap();
    renderInspector();
    if (!currentResults()) scheduleQuery(0);
  } else if (state.page === 'forum') {
    void community.render(state.postId);
  } else if (state.page === 'library') {
    library.navigate(state.bookId, state.catalogQuery, state.catalogTab);
  } else if (state.page === 'scan') {
    void renderScan();
  } else if (['mine','admin'].includes(state.page)) {
    $('records-title').textContent = state.page === 'admin' ? '值班管理' : '我的预约';
    void loadRecords();
  }
}
function route() {
  const [target, search] = location.hash.slice(1).replace(/^\//, '').split('?');
  if (target.startsWith('checkin/')) {
    state.scanToken = target.slice('checkin/'.length);
    state.page = 'scan';
    renderNavigation();
    return;
  }
  const discussion = /^forum\/(\d+)$/.exec(target);
  const book = /^library\/books\/(\d+)$/.exec(target);
  state.postId = discussion ? Number(discussion[1]) : undefined;
  state.bookId = book ? Number(book[1]) : undefined;
  state.catalogQuery = target === 'library' ? new URLSearchParams(search).get('q') : null;
  state.catalogTab = target === 'library/loans' ? 'loans' : (target === 'library/catalog' || state.catalogQuery !== null ? 'catalog' : undefined);
  const page = discussion ? 'forum' : book || state.catalogTab ? 'library' : ['home','seats', 'rooms', 'mine', 'admin', 'forum', 'library','operations','calendar','circulation','service','reports','manor','manor-admin'].includes(target) ? target : 'home';
  const changed = state.page !== page;
  if (state.page !== page) message($('booking-message'), '');
  state.page = page;
  renderNavigation();
  if (changed && page !== 'forum' && state.user) window.scrollTo({ top: 0 });
}
function position(item, pending) {
  const code = escape(item.code);
  const stateName = pending ? 'pending' : item.state;
  const isRoom = item.kind === 'room';
  const detail = stateName === 'available' || stateName === 'pending' ? '' : '<small>' + seatMessages[stateName] + '</small>';
  const body = isRoom ? '<strong>' + code + '</strong><span>2–' + item.capacity + ' 人</span>' + detail : '<span>' + code + '</span>' + detail;
  return '<button type="button" class="position ' + (isRoom ? 'room ' : '') + stateName + '" data-position="' + item.id +
    '" aria-label="' + code + '，' + seatMessages[stateName] + '" aria-pressed="' + (item.id === state.selected) + '">' + body + '</button>';
}
function renderMap() {
  const floor = selectedFloor();
  if (!floor) return;
  const active = currentResults();
  const pending = !active;
  const items = state.results?.floor.id === floor.id ? state.results.items.filter((item) => item.kind === kind()) : [];
  document.querySelector('.mobile-map-help').hidden = kind() !== 'seat';
  $('floor-title').textContent = floor.floor + (kind() === 'seat' ? '座位图' : '研讨间');
  $('floor-hours').textContent = '开放 ' + floor.open + '–' + floor.close + ' · 北京时间';
  $('availability-count').textContent = active ?
    active.items.filter((item) => item.kind === kind() && item.state === 'available').length + ' / ' + items.length + (kind() === 'seat' ? ' 个座位可约' : ' 间可约') :
    state.loading ? '正在查询…' : '待查询';
  const focusedPosition = document.activeElement?.dataset.position;
  if (!items.length) {
    $('plan').innerHTML = skeleton('正在读取楼层位置');
    return;
  }
  if (kind() === 'room') {
    $('plan').innerHTML = '<div class="rooms">' + items.map((item) => position(item, pending)).join('') + '</div>';
  } else {
    const groups = Map.groupBy(items, (item) => item.zone);
    $('plan').innerHTML = '<div class="plan-zones seat-register">' + [...groups].map(([zone, chairs]) =>
      '<section class="zone"><h3>' + escape(zoneNames[zone] || zone) + '</h3><div class="seat-number-grid">' +
      chairs.map((item) => position(item, pending)).join('') + '</div></section>').join('') + '</div>';
  }
  if (focusedPosition) $('plan').querySelector('[data-position="' + focusedPosition + '"]')?.focus({ preventScroll: true });
}
function renderTimeline(floor, item, times) {
  const min = asMinutes(currentResults()?.floor.timelineOpen||floor.open);
  const max = asMinutes(currentResults()?.floor.timelineClose||floor.close);
  const percent = (value) => 100 * (Math.min(max, Math.max(min, value)) - min) / (max - min);
  const a = times.start ? asMinutes(times.start) : min;
  const b = times.end ? asMinutes(times.end) : max;
  for (const [handle, value] of [[firstHandle, a], [lastHandle, b]]) {
    handle.min = min;
    handle.max = max;
    handle.value = value;
    handle.setAttribute('aria-valuetext', clockText(Number(handle.value)));
  }
  $('ticks').innerHTML = [min, Math.round((min + max) / 120) * 60, max].map((time) => '<span>' + clockText(time) + '</span>').join('');
  $('range-fill').style.left = percent(a) + '%';
  $('range-fill').style.width = times.start && times.end ? Math.max(0, percent(b) - percent(a)) + '%' : '0';
  const active = currentResults();
  const busy = active && item ? item.busy : [];
  $('busy-spans').innerHTML = busy.map(({ start: a, end: b }) =>
    '<div class="busy-block" style="left:' + percent(a) + '%;width:' + (percent(b) - percent(a)) + '%"></div>').join('');
  $('busy-caption').textContent = item && active ?
    busy.length ? '当天已约 ' + busy.map((span) => clockText(span.start) + '–' + clockText(span.end)).join('、') : '当天暂无其他预约。' :
    '选中位置后，这里会标出当天已预约的区间。';
}
function renderInspector() {
  const floor = selectedFloor();
  if (!floor) return;
  const item = currentItem();
  const result = currentResults();
  const occupied = item && result && item.state !== 'available';
  $('manage-occupancy').hidden = !((state.user?.role==='admin'||state.user?.permissions?.includes('space.manage')) && item);
  $('choice-title').textContent = item ? (item.kind === 'room' ? '研讨间 ' : '座位 ') + item.code : '选择一个' + noun();
  $('choice-note').textContent = item ? item.zone + (occupied ? ' · ' + seatMessages[item.state] : '') :
    '在平面图上点选' + noun() + '，查看位置和当天占用。';
  const times = readFilters();
  const duration = times.start && times.end ? asMinutes(times.end) - asMinutes(times.start) : 0;
  $('chosen-range').textContent = times.start && times.end ? times.start + '–' + times.end : '—';
  $('duration').textContent = duration > 0 ? duration + ' 分钟' : '—';
  $('people-field').hidden = !(item && item.kind === 'room');
  if (item?.kind === 'room') $('people').max = item.capacity;
  renderTimeline(floor, item, times);
  $('book').disabled = submitting || !result || !item || item.state !== 'available';
  $('book').textContent = submitting ? '正在提交…' : !item ? '请先选择' + noun() :
    !result ? '等待查询结果' : occupied ? seatMessages[item.state] : '确认预约';
  $('booking-hint').textContent = occupied ? item.reason : '点击上方时间，直接输入 14:30 或 1430。';
}
function scheduleQuery(delay = 150) {
  if (!state.user) return;
  clearTimeout(queryTimer);
  availabilityRequest?.abort();
  state.loading = true;
  renderMap();
  renderInspector();
  queryTimer = setTimeout(loadAvailability, delay);
}
async function loadAvailability() {
  const filters = readFilters();
  const key = queryKey(filters);
  const controller = new AbortController();
  availabilityRequest = controller;
  message($('map-message'), '');
  try {
    const validRange = filters.start && filters.end && filters.start < filters.end;
    start.setAttribute('aria-invalid', String(!filters.start));
    end.setAttribute('aria-invalid', String(!filters.end || Boolean(filters.start && !validRange)));
    if (!filters.date) throw new Error('请选择预约日期。');
    if (!filters.start || !filters.end) throw new Error('请输入有效的起止时间，例如 14:30 或 1430。');
    if (filters.start >= filters.end) throw new Error('结束时间需要晚于开始时间。');
    const result = await api('availability?' + new URLSearchParams(filters), undefined, { signal: controller.signal });
    if (key !== queryKey(readFilters()) || controller.signal.aborted) return;
    state.results = result;
    message($('map-message'), result.issue?.reason);
  } catch (error) {
    if (controller.signal.aborted) return;
    message($('map-message'), error.message);
  } finally {
    if (!controller.signal.aborted) {
      state.loading = false;
      renderMap();
      renderInspector();
    }
  }
}
function dateText(value) {
  return dayFormat.format(value);
}
function showDialog(title, content) {
  $('dialog').removeAttribute('data-print');
  $('dialog-title').textContent = title;
  $('dialog-content').innerHTML = content;
  if (!$('dialog').open) $('dialog').showModal();
}
function renderAuth(mode = 'login') {
  const loginMode = mode === 'login';
  const register = mode === 'register';
  const action = loginMode ? '登录' : register ? '注册' : '重设密码';
  const availableChannels = state.codeChannels ?? [];
  const channels = register ? availableChannels.filter(channel => channel === 'email') : availableChannels;
  const channelLabel = register || channels.join(',') === 'email' ? '邮箱' : channels.join(',') === 'sms' ? '手机号' : '邮箱或手机号';
  let challenge;
  message($('auth-context'), loginMode ? (state.page === 'scan' ? '登录后继续座位签到。' : '登录后使用图书馆预约和论坛。') : register ? '验证邮箱后即可创建账号。' : '验证已绑定的联系方式，安全重设密码。');
  $('auth-title').textContent = loginMode ? '欢迎回来' : register ? '创建你的账号' : '找回密码';
  document.title = action + ' · Libflow';
  $('auth-content').innerHTML = '<form id="auth-form" aria-describedby="auth-error">' +
    (loginMode ? '<label>' + (state.demo ? '邮箱、手机号或体验账号' : '邮箱或手机号') + '<input name="account" autocomplete="username" required></label>' :
      '<label>' + channelLabel + '<input id="auth-contact" name="contact" ' + (register ? 'type="email" autocomplete="email"' : 'autocomplete="username"') + ' maxlength="254" required></label>' +
      '<div class="code-input"><label>验证码<input name="code" autocomplete="one-time-code" inputmode="numeric" pattern="[0-9]{6}" maxlength="6" required></label>' +
      '<button type="button" class="glass small-control" id="send-code"' + (channels.length ? '' : ' disabled') + '>发送验证码</button></div>' +
      '<p class="record-meta" id="code-status" aria-live="polite">' + (channels.length ? '' : '验证码发送服务尚未配置。') + '</p>') +
    (register ? '<label>昵称<input name="name" maxlength="30" required></label>' : '') +
    '<label>密码<input name="password" type="password" autocomplete="' + (loginMode ? 'current-password' : 'new-password') + '"' + (loginMode ? '' : ' minlength="8" maxlength="64"') + ' required></label>' +
    (!loginMode ? '<label>确认密码<input name="confirmPassword" type="password" autocomplete="new-password" required></label>' : '') +
    '<p id="auth-error" class="status-message" role="alert" hidden></p><button class="primary">' + action + '</button><div class="actions auth-links">' +
    '<button class="quiet" data-auth-mode="' + (loginMode ? 'register' : 'login') + '" type="button">' + (loginMode ? '注册账号' : '返回登录') + '</button>' +
    (loginMode ? '<button class="quiet" data-auth-mode="reset" type="button">忘记密码</button>' : '') + '</div></form>' +
    (loginMode && state.demo ? '<p class="demo-credentials">本机演示模式</p>' : '');
  for (const button of $('auth-content').querySelectorAll('[data-auth-mode]')) {
    button.addEventListener('click', () => {
      renderAuth(button.dataset.authMode);
      $('auth-title').focus();
    });
  }
  $('auth-contact')?.addEventListener('input', () => {
    challenge = undefined;
    $('code-status').textContent = '';
  });
  $('send-code')?.addEventListener('click', async (event) => {
    const button = event.currentTarget;
    const field = $('auth-contact');
    const contact = field.value.trim();
    if (!contact) return message($('auth-error'), '请先填写' + channelLabel + '。');
    if (register && !field.reportValidity()) return;
    button.disabled = true;
    message($('auth-error'), '');
    try {
      const result = await api('auth/send-code', { contact, purpose: mode });
      if (!button.isConnected) return;
      if ($('auth-contact').value.trim() === contact) {
        challenge = result.challengeId;
        $('code-status').textContent = result.demoCode ? '本地演示验证码：' + result.demoCode : '若该联系方式可用于此操作，验证码已发送。';
      }
      const availableAt = Date.now() + result.retryAfterSeconds * 1000;
      function updateCountdown() {
        if (!button.isConnected) return;
        const seconds = Math.max(0, Math.ceil((availableAt - Date.now()) / 1000));
        button.textContent = seconds ? seconds + ' 秒后重发' : '重新发送';
        button.disabled = Boolean(seconds);
        if (seconds) setTimeout(updateCountdown, 1000);
      }
      updateCountdown();
    } catch (error) {
      if (button.isConnected) message($('auth-error'), error.message);
      button.disabled = false;
    }
  });
  $('auth-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const authForm = event.currentTarget;
    const formButton = authForm.querySelector('button.primary');
    if (formButton.disabled) return;
    const data = Object.fromEntries(new FormData(authForm));
    if (!loginMode && !challenge) return message($('auth-error'), '请先为当前联系方式获取验证码。');
    if (!loginMode && data.password !== data.confirmPassword) return message($('auth-error'), '两次输入的密码不一致。');
    message($('auth-error'), '');
    formButton.disabled = true;
    const modeButtons = authForm.querySelectorAll('[data-auth-mode]');
    modeButtons.forEach((button) => { button.disabled = true; });
    try {
      const result = await api(loginMode ? 'login' : register ? 'register' : 'auth/reset-password', { ...data, challengeId: challenge });
      if (mode === 'reset') {
        renderAuth();
        $('auth-title').focus();
        message($('auth-error'), '密码已重设，请用新密码登录。');
        return;
      }
      state.user = result;
      renderNavigation();
      $('main').focus();
      toast(register ? '注册成功' : '已登录');
    } catch (error) {
      if (formButton.isConnected) message($('auth-error'), error.message);
    } finally {
      formButton.disabled = false;
      modeButtons.forEach((button) => { button.disabled = false; });
    }
  });
}

async function renderScan() {
  const request = ++scanRequest;
  const token = state.scanToken;
  const target = $('scan-content');
  target.textContent = '正在读取座位…';
  if (!/^[a-f0-9]{48}$/.test(token)) {
    target.textContent = '签到码无效，请扫描桌贴上的二维码。';
    return;
  }
  try {
    const seat = await api('check-in/' + token);
    if (request !== scanRequest || state.page !== 'scan') return;
    target.innerHTML = '<h2>' + escape(seat.floor + ' · 座位 ' + seat.code) + '</h2><p>签到时段为预约开始前 5 分钟至开始后 20 分钟。</p>' +
      '<button class="primary" id="confirm-scan" type="button">确认签到</button>' +
      '<p class="status-message" id="scan-message" role="status" hidden></p><a class="quiet" href="#mine">查看我的预约</a>';
    $('confirm-scan').addEventListener('click', async (event) => {
      const button = event.currentTarget;
      button.disabled = true;
      message($('scan-message'), '');
      try {
        const booked = await api('check-in/' + token, {});
        if (!button.isConnected) return;
        button.textContent = '已签到';
        message($('scan-message'), '签到成功 · ' + timeFormat.format(booked.checkedInAt));
      } catch (error) {
        if (!button.isConnected) return;
        message($('scan-message'), error.message);
        button.disabled = false;
      }
    });
  } catch (error) {
    if (request === scanRequest && state.page === 'scan') target.textContent = error.message;
  }
}
function bookingDialog() {
  const selected = currentItem();
  if (!state.user || !selected || !currentResults() || selected.state !== 'available') return;
  const floor = selectedFloor();
  const filters = readFilters();
  const people = selected.kind === 'room' ? Number($('people').value) : 1;
  if (selected.kind === 'room' && (!Number.isInteger(people) || people < 2 || people > selected.capacity)) {
    return message($('booking-message'), '请输入 2–' + selected.capacity + ' 人。');
  }
  showDialog('确认预约', '<p><strong>' + escape(floor.floor + ' · ' + noun() + ' ' + selected.code) +
    '</strong><br>' + escape(filters.date + '  ' + filters.start + '–' + filters.end) + ' · ' + people + ' 人</p>' +
    '<p>开始前 5 分钟可签到。开始后 20 分钟内未签到，位置将释放。</p>' +
    '<button class="primary" id="submit-booking" type="button">提交预约</button><p class="status-message" id="submit-error" role="alert" hidden></p>');
  $('submit-booking').addEventListener('click', async (event) => {
    const button = event.currentTarget;
    if (submitting) return;
    const detail = { ...filters, resourceId: selected.id, people };
    const signature = JSON.stringify(detail);
    if (signature !== requestSignature) requestKey = Array.from(crypto.getRandomValues(new Uint8Array(16)),
      (value) => value.toString(16).padStart(2, '0')).join('');
    requestSignature = signature;
    submitting = true;
    button.disabled = true;
    button.textContent = '正在提交…';
    try {
      const booking = await api('bookings', { ...detail, requestKey });
      requestSignature = null;
      $('dialog').close();
      state.selected = null;
      toast('已预约 ' + booking.resource.code + '，可在「我的预约」查看。');
      location.hash = 'mine';
      scheduleQuery(0);
    } catch (error) {
      if (error.code === 'SEAT_CHANGED') {
        $('dialog').close();
        message($('booking-message'), error.message);
        scheduleQuery(0);
      } else message($('submit-error'), error.message);
    } finally {
      submitting = false;
      button.disabled = false;
      button.textContent = '提交预约';
      renderInspector();
    }
  });
}

function renderRecords(records, staff) {
  if (staff && !(state.user?.role==='admin'||state.user?.permissions?.includes('space.manage'))) return;
  const term = $('record-search').value.trim().toLowerCase();
  const status = $('record-status').value;
  records = records.filter(record => (!status || record.status === status) && (!term || [record.resource.code, record.floor.floor, record.name].join(' ').toLowerCase().includes(term))).sort((a,b) => $('record-sort').value === 'asc' ? a.start - b.start : b.start - a.start);
  const tools = staff ? '<button class="quiet" id="closure" type="button">管理关闭状态</button>' +
    '<button class="quiet" id="seat-tags" type="button">座位二维码</button><button class="quiet" id="forum-reports" type="button">论坛举报</button><button class="quiet" id="deleted-posts" type="button">内容回收站</button><button class="quiet" id="admin-audit" type="button">操作日志</button><button class="quiet" id="archived-records" type="button">' + (showArchived ? '返回有效记录' : '已删除记录') + '</button>' : '';
  const recordTools = '<div class="record record-tools"><div class="actions">' + tools +
    '<button class="quiet" id="feedback-records" type="button">' + (staff ? '预约反馈' : '我的反馈') + '</button></div></div>';
  const list = records.map((record) => {
    const title = (record.resource.kind === 'seat' ? '座位 ' : '研讨间 ') + record.resource.code;
    const times = dateText(record.start) + ' ' + timeFormat.format(record.start) + '–' + timeFormat.format(record.end);
    const cancel = (!staff && record.canCancel ? '<button class="quiet" type="button" data-action="cancel" data-id="' + record.id + '">取消预约</button>' : '') + (!staff&&record.canReschedule?'<button class="quiet" data-action="reschedule" data-id="'+record.id+'">改约</button>':'') + (!staff&&record.canEndEarly?'<button class="quiet" data-action="end-early" data-id="'+record.id+'">提前结束</button>':'');
    const check = !staff && record.canCheckIn && record.resource.kind === 'room' ?
      '<button class="quiet" type="button" data-action="check-in" data-id="' + record.id + '">研讨间签到</button>' : '';
    const hint = !staff && record.resource.kind === 'seat' && record.status === 'booked' ?
      '<p>到座后扫桌贴 · ' + timeFormat.format(record.checkInOpensAt) + '–' + timeFormat.format(record.checkInClosesAt) + ' 可签到</p>' : '';
    const processed = record.management ? '<p class="management-note">管理处理：' + escape(record.management.reason) + '</p>' : '';
    const checkInTime = record.checkedInAt ? ' · 签到 ' + timeFormat.format(record.checkedInAt) : '';
    const feedback = !staff ? '<button class="quiet" type="button" data-action="feedback" data-id="' + record.id + '">报告问题</button>' : '';
    const staffActions = !staff ? '' : showArchived ? '<button class="quiet" data-action="restore" data-id="' + record.id + '">恢复记录</button>' : ['booked','checked_in'].includes(record.status) ? '<button class="quiet danger-text" data-action="release" data-id="' + record.id + '">释放占用</button>' : '<button class="quiet danger-text" data-action="delete" data-id="' + record.id + '">删除记录</button>';
    return '<article class="record"><div><strong>' + escape(title) + '</strong><p>' + escape(record.floor.floor) + ' · ' + escape(times) +
      (staff ? ' · ' + escape(record.name) : '') + '</p>' + hint + processed + '</div><div class="actions"><span class="badge ' + record.status + '">' +
      recordMessages[record.status] + checkInTime + '</span>' + check + cancel + feedback + staffActions + '</div></article>';
  }).join('');
  $('record-list').innerHTML = recordTools + (list || emptyState(term || status ? '没有匹配的预约' : '还没有预约', term || status ? '试试其他关键词或切换状态。' : '选一个喜欢的位置，开始下一段专注时光。', '<a class="secondary" href="#seats">前往选座</a>'));
  $('deleted-posts')?.addEventListener('click', management.deletedPosts);
  for(const id of ['deleted-posts','forum-reports'])if($(id))$(id).hidden=!(state.user?.role==='admin'||state.user?.permissions?.includes('forum.moderate'));
  $('feedback-records').hidden=staff&&!(state.user?.role==='admin'||state.user?.permissions?.includes('support.manage'));
  $('admin-audit')?.addEventListener('click', management.audit);
  $('archived-records')?.addEventListener('click', () => { showArchived = !showArchived; $('record-status').value = ''; void loadRecords(); });
  $('closure')?.addEventListener('click', closureDialog);
  $('seat-tags')?.addEventListener('click', seatTagDialog);
  $('forum-reports')?.addEventListener('click', community.moderation);
  $('feedback-records').addEventListener('click', () => community.feedbackList(staff));
}
async function loadRecords() {
  const sequence = ++recordsRequest;
  recordCache = [];
  const staff = state.page === 'admin';
  if (staff && !(state.user.role==='admin'||state.user.permissions?.includes('space.manage'))) {
    $('record-list').textContent = '此页面仅供值班管理员使用。';
    return;
  }
  $('record-list').innerHTML = skeleton('正在读取预约');
  try {
    const data = await api(staff ? 'admin/bookings?archived=' + (showArchived ? '1' : '0') : 'bookings');
    if (sequence !== recordsRequest) return;

    recordCache = data;
    renderRecords(data, staff);
  } catch (error) {
    if (sequence !== recordsRequest) return;
    $('record-list').innerHTML = '<p role="alert">' + escape(error.message) + '</p><button class="quiet" id="retry-records" type="button">重试</button>';
    $('retry-records').addEventListener('click', loadRecords);
  }
}
function closureDialog() {
  showDialog('管理开放状态', '<form id="closure-form"><label>楼层<select name="floor">' + floorOptions(state.floors) +
    '</select></label><label>位置编号<input name="code" placeholder="如 2-01 或 201" required></label><label>关闭原因<input name="reason" maxlength="100"></label>' +
    '<label class="check-line"><input type="checkbox" name="force">强制关闭：取消或结束该位置全部有效预约</label>' +
    '<p class="status-message" id="closure-error" role="alert" hidden></p><button class="primary" name="action" value="close">关闭位置</button>' +
    '<button class="quiet" name="action" value="open">恢复开放</button></form>');
  $('closure-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const values = Object.fromEntries(new FormData(event.currentTarget));
    const buttons = [...event.currentTarget.querySelectorAll('button')];
    if (event.submitter.disabled) return;
    const closed = event.submitter.value === 'close';
    buttons.forEach(button => button.disabled = true);
    message($('closure-error'), '');
    try {
      const available = await api('availability?' + new URLSearchParams({ floor: values.floor, date: date.value, start: '14:00', end: '15:00' }));
      const item = available.items.find((resource) => resource.code === values.code.trim());
      if (!item) throw new Error('该楼层没有这个位置编号。');
      if (closed && values.force === 'on') {
        if (!values.reason.trim()) throw new Error('请填写关闭原因。');
        const affected = await api('admin/occupancy?' + new URLSearchParams({resourceId:item.id}));
        if (affected.length) {management.forceClose(item,values.reason,affected);return;}
      }
      await api('admin/closure', { resourceId: item.id, reason: values.reason, closed, force: values.force === 'on' });
      $('dialog').close();
      toast(closed ? '位置已关闭' : '位置已恢复开放');
      scheduleQuery(0);
    } catch (error) {
      message($('closure-error'), error.message);
    } finally { buttons.forEach(button => button.disabled = false); }
  });
}
function seatTagDialog() {
  showDialog('座位签到二维码',
    '<form id="tag-form"><label>楼层<select name="floor">' + floorOptions(state.floors) + '</select></label>' +
    '<label>座号<select name="seat" required></select></label><p class="status-message" id="tag-error" role="alert" hidden></p>' +
    '<button class="primary" id="make-tag" disabled>查看桌贴</button></form>');
  const form = $('tag-form');
  let seatRequest = 0;
  async function loadSeatList() {
    const request = ++seatRequest;
    const submit = $('make-tag');
    submit.disabled = true;
    form.elements.seat.replaceChildren();
    try {
      const params = new URLSearchParams({ floor: form.elements.floor.value, date: state.suggestedDate, start: '14:00', end: '15:00' });
      const available = await api('availability?' + params);
      if (request !== seatRequest || !form.isConnected) return;
      form.elements.seat.innerHTML = available.items.filter((item) => item.kind === 'seat')
        .map((item) => '<option value="' + escape(item.id) + '">' + escape(item.code) + '</option>').join('');
      submit.disabled = false;
    } catch (error) {
      if (form.isConnected && request === seatRequest) message($('tag-error'), error.message);
    }
  }
  form.elements.floor.addEventListener('change', loadSeatList);
  void loadSeatList();
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const button = event.submitter;
    const seatId = form.elements.seat.value;
    button.disabled = true;
    try {
      await showSeatTag(seatId, false);
    } catch (error) {
      message($('tag-error'), error.message);
    } finally {
      button.disabled = false;
    }
  });
}
async function showSeatTag(resourceId, rotate) {
  const tag = await api('admin/seat-tag', { resourceId, rotate });
  const label = tag.floor + ' · 座位 ' + tag.code;
  showDialog('打印桌贴', '<div class="qr-card"><strong>' + escape(label) +
    '</strong><img src="' + escape(tag.image) + '" alt="' + escape(label + '签到二维码') + '" width="220" height="220"><span>请用手机相机扫码签到</span></div>' +
    '<div class="actions"><button class="quiet" id="print-tag" type="button">打印桌贴</button>' +
    '<a class="quiet" href="' + escape(tag.href) + '" id="preview-tag">打开签到页</a>' +
    '<button class="quiet" id="replace-tag" type="button">重新制码</button></div>');
  $('dialog').setAttribute('data-print', '');
  $('print-tag').addEventListener('click', () => window.print());
  $('preview-tag').addEventListener('click', () => $('dialog').close());
  $('replace-tag').addEventListener('click', () => {
    showDialog('确认重新制码', '<p>重新生成后，已经贴在座位上的二维码会立即失效。</p>' +
      '<button class="primary" id="rotate-tag" type="button">让旧码失效并重新生成</button><p id="rotate-error" class="status-message" role="alert" hidden></p>');
    $('rotate-tag').addEventListener('click', async (event) => {
      const button = event.currentTarget;
      button.disabled = true;
      try { await showSeatTag(resourceId, true); }
      catch (error) { message($('rotate-error'), error.message); button.disabled = false; }
    });
  });
}
async function recordAction(button) {
  const action = button.dataset.action;
  if (state.page === 'admin' && ['release','delete','restore'].includes(action)) {
    const title = { release: '释放占用', delete: '删除记录', restore: '恢复记录' }[action];
    return management.confirm(title, 'admin/bookings/' + button.dataset.id + '/' + action, action === 'delete' ? '记录将进入可恢复状态，相关反馈与操作痕迹仍会保留。' : action === 'release' ? '提前结束或取消此预约，立即释放位置。' : '恢复这条已删除的历史记录。');
  }
  if (action === 'feedback') return community.feedback(button.dataset.id);
  const text = action === 'cancel' ? '取消预约' : '研讨间签到';
  showDialog(text, '<p>' + (action === 'cancel' ? '取消后，这段时间会立即释放。' : '确认已到达预约的位置。') +
    '</p><button class="primary" type="button" id="confirm-action">' + text + '</button>' +
    '<p class="status-message" id="record-error" role="alert" hidden></p>');
  $('confirm-action').addEventListener('click', async (event) => {
    const confirm = event.currentTarget;
    confirm.disabled = true;
    try {
      await api('bookings/' + button.dataset.id + '/' + action, {});
      $('dialog').close();
      await loadRecords();
      scheduleQuery(0);
      toast(action === 'cancel' ? '预约已取消，位置已释放。' : '签到成功。');
    } catch (error) {
      message($('record-error'), error.message);
    } finally {
      confirm.disabled = false;
    }
  });
}

$('floor').addEventListener('change', changeFloor);
function changeFloor() {
  state.selected = null;
  message($('booking-message'), '');
  scheduleQuery(0);
}
for (const control of [date, start, end]) {
  control.addEventListener('input', () => {
    message($('booking-message'), '');
    scheduleQuery();
  });
}
for (const field of [start, end]) {
  field.addEventListener('focus', () => field.select());
  function formatTime() {
    const value = normalizeTime(field.value);
    if (value) field.value = value;
  }
  field.addEventListener('blur', formatTime);
  field.addEventListener('keydown', (event) => {
    if (event.key !== 'Enter' || event.isComposing) return;
    event.preventDefault();
    formatTime();
    scheduleQuery(0);
  });
}
for (const [handle, field] of [[firstHandle, start], [lastHandle, end]]) {
  handle.addEventListener('input', () => {
    field.value = clockText(Number(handle.value));
    message($('booking-message'), '');
    scheduleQuery();
  });
}
form.addEventListener('submit', (event) => {
  event.preventDefault();
  scheduleQuery(0);
});
$('refresh').addEventListener('click', () => scheduleQuery(0));
$('plan').addEventListener('click', (event) => {
  const button = event.target.closest('[data-position]');
  if (!button || !currentResults()) return;
  state.selected = button.dataset.position;
  $('people').value = 2;
  message($('booking-message'), '');
  renderMap();
  renderInspector();
  if (matchMedia('(max-width: 790px)').matches) document.querySelector('.inspector').scrollIntoView({ block: 'nearest' });
});
$('book').addEventListener('click', bookingDialog);
$('record-list').addEventListener('click', (event) => {
  const button = event.target.closest('[data-action]');
  if(button?.dataset.action==='reschedule'){void rescheduleDialog(button.dataset.id);return;}
  if(button?.dataset.action==='end-early'){void endBookingDialog(button.dataset.id);return;}
  if (button) recordAction(button);
});
async function rescheduleDialog(id){
 const record=recordCache.find(r=>r.id===id);if(!record)return;
 const resources=await api('space/resources');const day=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(record.start);
 showDialog('修改预约','<form id="reschedule-form"><p>确认成功后更新原预约；目标位置不可用时保留原预约。</p><label>位置<select name="resourceId">'+resources.map(r=>'<option value="'+escape(r.id)+'" '+(r.id===record.resource.id?'selected':'')+'>'+escape(r.floorId+' · '+r.code)+'</option>').join('')+'</select></label><label>日期<input name="day" type="date" value="'+day+'" required></label><label>开始<input name="start" type="time" value="'+timeFormat.format(record.start)+'" required></label><label>结束<input name="end" type="time" value="'+timeFormat.format(record.end)+'" required></label><label>人数（座位忽略）<input name="people" type="number" min="1" value="'+record.people+'" required></label><p role="alert" id="reschedule-error"></p><button class="primary">确认改约</button></form>');
 const key=crypto.randomUUID();$('reschedule-form').addEventListener('submit',async e=>{e.preventDefault();const btn=e.currentTarget.querySelector('button');if(btn.disabled)return;btn.disabled=true;const data=Object.fromEntries(new FormData(e.currentTarget));try{await api('space/bookings/'+id+'/reschedule',{resourceId:data.resourceId,people:Number(data.people),startTime:data.day+'T'+data.start+':00+08:00',endTime:data.day+'T'+data.end+':00+08:00'},{headers:{'Idempotency-Key':key}});$('dialog').close();toast('改约成功');await loadRecords();}catch(err){message($('reschedule-error'),err.message);}finally{btn.disabled=false;}});
}
function endBookingDialog(id){showDialog('提前结束预约','<p>结束后剩余时段会立即释放。</p><p id="end-error" role="alert"></p><button class="primary" id="confirm-end">确认结束</button>');$('confirm-end').addEventListener('click',async e=>{e.currentTarget.disabled=true;try{await api('space/bookings/'+id+'/end',{});$('dialog').close();toast('已结束预约，感谢及时释放位置');await loadRecords();}catch(err){message($('end-error'),err.message);e.target.disabled=false;}});}
async function logoutAccount(event) {
  const button=event.currentTarget;
  button.disabled=true;
  try {
    await api('logout', {});
    if(state.page==='admin') {state.page='seats';location.hash='seats';}
    endSession();
  } catch(error) {message($('profile-error'),error.message);}
  finally {button.disabled=false;}
}
$('account').addEventListener('click', () => openProfile());
$('manage-occupancy').addEventListener('click', () => { const item=currentItem(); if(item) void management.occupancy(item); });

document.querySelector('.skip').addEventListener('click', (event) => {
  event.preventDefault();
  $(state.user ? 'main' : 'auth-title').focus();
});
$('close-dialog').addEventListener('click', () => $('dialog').close());
$('rules').addEventListener('click', () => showDialog('预约规则',
  '<p>每天 21:00 开放后天的预约，时间按北京时间显示。开始和结束可精确到分钟，每次预约 30 分钟至 4 小时。</p>' +
  '<p>一个账号在同一时段只能保留一条有效预约。个人座位按座号预约，研讨间按整间预约。</p>' +
  '<p>开始前 5 分钟是取消截止，也是签到开放时间。开始后 20 分钟内未签到，位置会自动释放。</p>'));
for (const control of [$('record-search'), $('record-status'), $('record-sort')]) {
  control.addEventListener(control.type === 'search' ? 'input' : 'change', () => renderRecords(recordCache, state.page === 'admin'));
}
$('record-filters').addEventListener('submit', event => event.preventDefault());
$('dialog').addEventListener('click', event => { if (event.target === $('dialog')) { const rect = $('dialog').getBoundingClientRect(); if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) $('dialog').close(); } });
window.addEventListener('hashchange', () => {
  route();
  if (state.user && !(state.page === 'forum' && state.postId)) $('main').focus({ preventScroll: true });
});
window.addEventListener('space:expired',()=>{if(state.user)endSession('登录已过期，请重新登录。');});
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible' && !document.querySelector('#workspace').hidden && state.floors.length) scheduleQuery(0);
});
setInterval(() => {
  if (!state.user || document.visibilityState !== 'visible' || !state.floors.length) return;
  if (state.page === 'seats' || state.page === 'rooms') scheduleQuery(0);
}, 45_000);
async function initialize() {
  $('auth-content').innerHTML = '<p role="status">正在检查登录状态…</p>';
  try {
    const config = await api('config');
    configureCategories(config.contentCategories);
    state.user = config.user;
    state.floors = config.floors;
    state.demo = config.demo;
    state.codeChannels = config.codeChannels;
    state.suggestedDate = config.suggestedDate;
    $('floor').innerHTML = floorOptions(config.floors);
    date.value = config.suggestedDate;
    date.min = config.today;
    start.value = '14:00';
    end.value = '16:00';
    state.ready = true;
    route();
  } catch {
    $('auth-content').innerHTML = '<p role="alert">无法连接预约服务。</p><button class="glass small-control" id="auth-retry" type="button">重试</button>';
    $('auth-retry').addEventListener('click', initialize, { once: true });
  }
}
const management = createManagement({ $, api, escape, showDialog, toast, message, onChanged: async () => { scheduleQuery(0); if (state.page === 'admin') await loadRecords(); } });
const library = createLibrary({ $, api, escape, user: () => state.user, showDialog, toast, message, confirm: management.confirm });
const openProfile = createProfile({ $, api, escape, user: () => state.user, showDialog, toast, message, logout: logoutAccount, onSaved: result => { state.user=result; renderNavigation(); } });
const community = createCommunity({
  $, api, escape, user: () => state.user, showDialog, closeDialog: () => $('dialog').close(),
  toast, message,
});
void initialize();


