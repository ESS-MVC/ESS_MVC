(() => {
  for (const form of document.querySelectorAll('[data-compare-picker]')) {
    const choices = [...form.querySelectorAll('input[name="scheduleIds"]')];
    const submit = form.querySelector('button[type="submit"]');
    const count = form.querySelector('[data-selection-count]');
    const sync = () => {
      const n = choices.filter(c => c.checked).length;
      for (const c of choices) c.disabled = !c.checked && n >= 3;
      if (submit) submit.disabled = n < 2 || n > 3;
      if (count) count.textContent = 'Đã chọn ' + n + '/3 phương án. Cần ít nhất 2.';
    };
    choices.forEach(c => c.addEventListener('change', sync));
    sync();
    window.addEventListener('pageshow', sync);
  }
  for (const form of document.querySelectorAll('[data-generate-form]')) {
    const status = form.querySelector('[data-generate-status]');
    let busy = false;
    form.addEventListener('submit', e => {
      if (busy) { e.preventDefault(); return; }
      busy = true;
      form.setAttribute('aria-busy', 'true');
      if (status) status.textContent = 'Đang gửi yêu cầu, vui lòng chờ…';
    });
    window.addEventListener('pageshow', () => {
      busy = false;
      form.removeAttribute('aria-busy');
      if (status) status.textContent = '';
    });
  }
})();
