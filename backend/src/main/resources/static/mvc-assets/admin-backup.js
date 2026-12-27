(() => {
  const forms = [...document.querySelectorAll('form[data-busy-label]')];
  const status = document.getElementById('backup-busy-status');
  let submitting = false;
  for (const form of forms) {
    form.addEventListener('submit', (event) => {
      if (submitting) { event.preventDefault(); return; }
      submitting = true;
      form.setAttribute('aria-busy', 'true');
      if (status) { status.hidden = false; status.textContent = form.dataset.busyLabel; }
      // Do not disable fields or the generated CSRF token. Prevent repeat submits
      // while the native POST is pending, including submissions by Enter.
      for (const item of forms) {
        for (const button of item.querySelectorAll('button[type="submit"]')) {
          if (!button.disabled) { button.disabled = true; button.dataset.busyDisabled = '1'; }
        }
      }
    });
  }
  // BFCache/back navigation must not leave valid forms disabled.
  window.addEventListener('pageshow', (event) => {
    if (!event.persisted) return;
    submitting = false;
    if (status) { status.hidden = true; status.textContent = ''; }
    for (const form of forms) form.removeAttribute('aria-busy');
    for (const button of document.querySelectorAll('button[data-busy-disabled]')) {
      button.disabled = false; delete button.dataset.busyDisabled;
    }
  });
})();
