(() => {
  for (const slider of document.querySelectorAll('input[data-soft-weight]')) {
    const output = slider.closest('.soft-weight-field')?.querySelector('output');
    const sync = () => { if (output) output.value = slider.value; };
    slider.addEventListener('input', sync);
    window.addEventListener('pageshow', sync);
    sync();
  }

  const pending = document.querySelector('[data-poll="true"]');
  if (pending) {
    const refresh = () => { if (document.visibilityState === 'visible') window.location.reload(); };
    window.setTimeout(refresh, 2800);
    document.addEventListener('visibilitychange', refresh);
  }
  document.addEventListener('submit', (event) => {
    const button = event.submitter;
    if (button?.dataset.confirm && !window.confirm(button.dataset.confirm)) event.preventDefault();
  });

  const focus = document.querySelector('[data-focus="true"]') || document.querySelector('[data-focus-cell="true"]');
  if (focus) focus.scrollIntoView({block: 'nearest', inline: 'center'});
  else {
    const target = new URL(window.location.href).searchParams;
    if (target.has('slot') && target.get('subject')) {
      const matching = [...document.querySelectorAll('.session-card')];
      matching.forEach(card => card.classList.add('session-focus'));
      matching[0]?.scrollIntoView({block: 'nearest', inline: 'center'});
    }
  }

  const form = document.querySelector('#schedule-move');
  const feedback = document.querySelector('#drag-feedback');
  const table = document.querySelector('.matrix');
  if (!form || !feedback || !table || !form.dataset.moveUrl) return;
  const dialog = document.querySelector('#conflict-dialog');
  const submit = form.querySelector('button[type="submit"]');
  let selected = null;
  let running = false;
  let uncertain = false;
  function show(message, failure) {
    feedback.hidden = false;
    feedback.className = failure ? 'alert' : 'notice';
    feedback.textContent = message;
    if (failure) feedback.scrollIntoView({block: 'nearest'});
  }
  function sessionUrl(id) {
    const url = new URL(form.dataset.matrixUrl, window.location.href);
    // Ids are strings produced by the MVC controller. Never round a Java Long in JS.
    url.searchParams.set('focusSession', id);
    return url.href;
  }
  function rejection(message, conflicts, context, sourceId) {
    show(message, true);
    if (!dialog || typeof dialog.showModal !== 'function') return;
    document.querySelector('#conflict-outcome').textContent =
      'Máy chủ từ chối thao tác. Ca thi không thay đổi vị trí bởi thao tác này.';
    document.querySelector('#conflict-move-context').textContent = context;
    document.querySelector('#conflict-message').textContent = message;
    const list = document.querySelector('#conflict-list');
    list.replaceChildren();
    const items = Array.isArray(conflicts) ? conflicts : [];
    for (const conflict of items) {
      const item = document.createElement('li');
      item.dataset.conflictCode = conflict.conflictType || '';
      const title = document.createElement('strong');
      title.textContent = conflict.title || 'Vi phạm ràng buộc xếp lịch';
      const code = document.createElement('small');
      code.textContent = conflict.conflictType || '';
      const description = document.createElement('p');
      description.textContent = conflict.description || '';
      const links = document.createElement('div');
      links.className = 'conflict-links';
      const ids = [...new Set([conflict.sessionId1, conflict.sessionId2])];
      for (const id of ids) {
        if (typeof id !== 'string' || !/^\d+$/.test(id)) continue;
        const link = document.createElement('a');
        link.href = sessionUrl(id);
        link.textContent = 'Xem ca #' + id;
        links.append(link);
      }
      item.append(title, code, description, links);
      list.append(item);
    }
    // Even a rejection without structured conflict rows can navigate back to its source.
    if (/^\d+$/.test(sourceId)) {
      const item = document.createElement('li');
      const link = document.createElement('a');
      link.href = sessionUrl(sourceId);
      link.textContent = 'Về ca cần chuyển #' + sourceId;
      item.append(link);
      list.append(item);
    }
    if (!dialog.open) dialog.showModal();
  }
  function unknown() {
    uncertain = true;
    show('Không xác nhận được kết quả. Hãy tải lại trang để kiểm tra lịch hiện tại trước khi thử lại.', true);
    const link = document.createElement('a');
    link.href = window.location.href;
    link.textContent = 'Tải lại trang';
    feedback.append(document.createElement('br'), link);
  }
  function clearTargets() {
    table.querySelectorAll('.drag-target').forEach(cell => cell.classList.remove('drag-target'));
  }
  function selectedLabel(name) {
    const input = form.elements.namedItem(name);
    return input?.selectedOptions?.[0]?.textContent || input?.value || '';
  }
  async function move(payload, context) {
    if (running || uncertain) return;
    running = true;
    if (submit) submit.disabled = true;
    const sourceId = payload.get('sessionId');
    show('Đang kiểm tra ràng buộc...', false);
    try {
      const response = await fetch(form.dataset.moveUrl, {
        method: 'POST', credentials: 'same-origin', cache: 'no-store', redirect: 'error',
        headers: {'Accept': 'application/json'}, body: payload
      });
      if (!response.headers.get('content-type')?.includes('application/json')) {
        unknown();
        return;
      }
      const result = await response.json();
      if (!response.ok) {
        if (response.status >= 500 || result.moved !== false) unknown();
        else rejection(result.message || 'Máy chủ không chấp nhận chuyển ca.', result.conflicts, context, sourceId);
        return;
      }
      if (result.moved !== true) { unknown(); return; }
      // A committed result triggers a fresh server GET, never a speculative DOM move.
      uncertain = true; // Do not allow a repeat while the committed state reloads.
      window.location.assign(sessionUrl(sourceId));
    } catch (_) {
      // The server may have received the request; an absent response does not establish rollback.
      unknown();
    } finally {
      running = false;
      if (submit) submit.disabled = uncertain;
    }
  }
  form.addEventListener('submit', (event) => {
    event.preventDefault();
    if (running || uncertain) return;
    const payload = new URLSearchParams(new FormData(form));
    const context = selectedLabel('sessionId') + ' → ' + payload.get('targetDate')
      + ' · ca ' + payload.get('targetTimeSlot') + ' · ' + selectedLabel('targetRoomId');
    void move(payload, context);
  });
  table.addEventListener('dragstart', (event) => {
    const card = event.target.closest('.session-card[draggable="true"]');
    if (!card || !event.dataTransfer || running || uncertain) {
      event.preventDefault();
      return;
    }
    selected = {id: card.dataset.sessionId, label: card.dataset.sessionLabel};
    event.dataTransfer.setData('text/plain', selected.id);
    event.dataTransfer.effectAllowed = 'move';
  });
  table.addEventListener('dragover', (event) => {
    const cell = event.target.closest('td[data-drop-room]');
    if (!cell || !selected || running || uncertain) return;
    event.preventDefault();
    clearTargets();
    cell.classList.add('drag-target');
  });
  table.addEventListener('dragleave', (event) => {
    const cell = event.target.closest('td[data-drop-room]');
    if (cell && !cell.contains(event.relatedTarget)) cell.classList.remove('drag-target');
  });
  table.addEventListener('dragend', () => { selected = null; clearTargets(); });
  table.addEventListener('drop', (event) => {
    const cell = event.target.closest('td[data-drop-room]');
    if (!cell || !selected || running || uncertain) return;
    event.preventDefault();
    clearTargets();
    const session = selected;
    selected = null;
    const payload = new URLSearchParams(new FormData(form));
    payload.set('sessionId', session.id);
    payload.set('targetDate', cell.dataset.dropDate);
    payload.set('targetTimeSlot', cell.dataset.dropSlot);
    payload.set('targetRoomId', cell.dataset.dropRoom);
    const room = [...form.elements.namedItem('targetRoomId').options].find(o => o.value === cell.dataset.dropRoom)?.textContent || cell.dataset.dropRoom;
    const context = session.label + ' → ' + cell.dataset.dropDate + ' · ca ' + cell.dataset.dropSlot + ' · ' + room;
    void move(payload, context);
  });
})();
