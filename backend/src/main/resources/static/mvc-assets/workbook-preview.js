document.addEventListener('dblclick', event => {
  const cell = event.target.closest('td');
  if (!cell) return;
  const editor = cell.querySelector('details[data-workbook-cell]');
  if (editor) {
    editor.open = true;
    editor.querySelector('input[name="value"]')?.focus();
  }
});
