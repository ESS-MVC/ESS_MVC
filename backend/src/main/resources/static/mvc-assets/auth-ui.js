(() => {
  'use strict';
  // Enhancement only. The server's CSRF/authentication/lock/password validation remains authoritative.
  const status = document.querySelector('[data-retry-seconds]');
  const retryForm = document.querySelector('[data-retry-form]');
  let blocked = false;
  if (status && retryForm) {
    const seconds = Number(status.dataset.retrySeconds);
    if (Number.isFinite(seconds) && seconds > 0) {
      const deadline = Date.now() + seconds * 1000;
      const submit = retryForm.querySelector('button[type="submit"]');
      const refresh = () => {
        const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000));
        blocked = left > 0;
        if (submit) submit.disabled = blocked;
        if (blocked) {
          const minutes = String(Math.floor(left / 60)).padStart(2, '0');
          const remaining = String(left % 60).padStart(2, '0');
          // This approximates the backend-reported duration; it never unlocks the account itself.
          status.textContent = 'Thời gian chờ đề xuất: ' + minutes + ':' + remaining + '.';
        } else {
          status.textContent = 'Có thể thử lại; máy chủ sẽ xác minh trạng thái khóa.';
        }
        if (blocked) window.setTimeout(refresh, 500);
      };
      refresh();
      retryForm.addEventListener('submit', event => { if (blocked) event.preventDefault(); });
    }
  }

  document.querySelectorAll('[data-password-toggle]').forEach(toggle => {
    const field = document.getElementById(toggle.dataset.passwordToggle);
    if (!field) return;
    toggle.hidden = false;
    toggle.addEventListener('click', () => {
      const showing = field.type === 'password';
      field.type = showing ? 'text' : 'password';
      toggle.textContent = showing ? 'Ẩn mật khẩu' : 'Hiện mật khẩu';
      toggle.setAttribute('aria-pressed', String(showing));
    });
  });

  document.querySelectorAll('form[data-single-submit]').forEach(form => {
    const buttons = Array.from(form.querySelectorAll('button[type="submit"],button:not([type])'));
    const originals = buttons.map(button => ({ button, label: button.textContent, disabled: button.disabled }));
    let pending = false;

    form.addEventListener('submit', event => {
      if (event.defaultPrevented || pending) { event.preventDefault(); return; }
      const password = form.querySelector('[name="newPassword"]');
      const confirmation = form.querySelector('[name="confirmation"]');
      if (password && confirmation && password.value !== confirmation.value) {
        event.preventDefault();
        confirmation.setCustomValidity('Mật khẩu xác nhận không khớp.');
        confirmation.reportValidity();
        return;
      }
      pending = true;
      form.setAttribute('aria-busy', 'true');
      buttons.forEach(button => {
        button.disabled = true;
        if (button.dataset.pendingLabel) button.textContent = button.dataset.pendingLabel;
      });
    });
    form.querySelectorAll('[name="newPassword"],[name="confirmation"]').forEach(field => {
      field.addEventListener('input', () => form.querySelector('[name="confirmation"]')?.setCustomValidity(''));
    });
    // Browser back-forward cache must not leave a successful form permanently disabled.
    window.addEventListener('pageshow', () => {
      pending = false;
      form.removeAttribute('aria-busy');
      originals.forEach(({ button, label, disabled }) => {
        button.disabled = form === retryForm ? blocked : disabled;
        button.textContent = label;
      });
    });
  });
})();
