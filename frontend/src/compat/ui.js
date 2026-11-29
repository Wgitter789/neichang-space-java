const icons = { empty: '▤', discussion: '☷' };
export function emptyState(title, description, action = '', icon = 'empty') {
  // Callers supply fixed interface copy only; API content must be escaped first.
  return `<div class="empty-state"><span class="empty-symbol" aria-hidden="true">${icons[icon] ?? icons.empty}</span><strong>${title}</strong><p>${description}</p>${action}</div>`;
}
export function skeleton(label = '正在加载') {
  return `<div class="skeleton-stack" role="status" aria-label="${label}"><span class="visually-hidden">${label}</span><div class="skeleton"></div><div class="skeleton"></div><div class="skeleton"></div></div>`;
}
export function initializeShell() {
  const toggle = document.getElementById('toggle-sidebar');
  const scrim = document.getElementById('nav-scrim');
  const mobile = matchMedia('(max-width: 900px)');
  try { document.body.classList.toggle('sidebar-collapsed', localStorage.getItem('neichang:sidebar') === 'collapsed'); } catch {}
  function sync() {
    const open = mobile.matches ? document.body.classList.contains('nav-open') : !document.body.classList.contains('sidebar-collapsed');
    toggle.setAttribute('aria-expanded', String(open));
    toggle.setAttribute('aria-label', open ? '收起侧边栏' : '展开侧边栏');
    scrim.hidden = !mobile.matches || !open;
    document.getElementById('sidebar').inert = mobile.matches && !open && document.body.classList.contains('signed-in');
  }
  function close() { document.body.classList.remove('nav-open'); sync(); }
  toggle.addEventListener('click', () => {
    if (mobile.matches) document.body.classList.toggle('nav-open');
    else {
      document.body.classList.toggle('sidebar-collapsed');
      try { localStorage.setItem('neichang:sidebar', document.body.classList.contains('sidebar-collapsed') ? 'collapsed' : 'expanded'); } catch {}
    }
    sync();
    if (mobile.matches && document.body.classList.contains('nav-open')) document.querySelector('#main-nav a[aria-current]')?.focus();
  });
  scrim.addEventListener('click', () => { close(); toggle.focus(); });
  document.addEventListener('keydown', (event) => {
    if (!document.body.classList.contains('nav-open') || !mobile.matches) return;
    if (event.key === 'Escape') { close(); toggle.focus(); }
    if (event.key === 'Tab') {
      const focusable = [...document.querySelectorAll('#sidebar a, #sidebar button')].filter(el => !el.hidden && el.getClientRects().length);
      const first = focusable[0], last = focusable.at(-1);
      if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
      else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
    }
  });
  document.getElementById('main-nav').addEventListener('click', event => { if (event.target.closest('a')) close(); });
  mobile.addEventListener('change', close);
  // Shared busy feedback follows existing request handlers' disabled state.
  new MutationObserver(records => {
    for (const record of records) {
      const button = record.target;
      if (!(button instanceof HTMLButtonElement) || !button.matches('form button.primary')) continue;
      if (button.closest('[data-vue-busy]')) continue;
      button.setAttribute('aria-busy', String(button.disabled && !button.dataset.disabledReason));
      if (button.disabled && !button.dataset.idleLabel) { button.dataset.idleLabel = button.textContent; button.textContent = button.dataset.disabledReason || '正在处理…'; }
      else if (!button.disabled && button.dataset.idleLabel) { button.textContent = button.dataset.idleLabel; delete button.dataset.idleLabel; }
    }
  }).observe(document.body, { subtree: true, attributes: true, attributeFilter: ['disabled'] });
  sync();
  return { sync, close };
}
