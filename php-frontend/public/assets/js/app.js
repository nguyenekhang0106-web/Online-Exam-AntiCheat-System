document.addEventListener('DOMContentLoaded', () => {
  const menuBtn = document.getElementById('mobileMenuBtn');
  const sidebar = document.getElementById('sidebar');
  if (menuBtn && sidebar) {
    menuBtn.addEventListener('click', () => sidebar.classList.toggle('is-open'));
  }

  document.querySelectorAll('[data-confirm]').forEach((el) => {
    el.addEventListener('click', (e) => {
      const msg = el.getAttribute('data-confirm') || 'Bạn có chắc chắn muốn thực hiện thao tác này?';
      if (!window.confirm(msg)) {
        e.preventDefault();
      }
    });
  });

  const selMode = document.getElementById('selectionModeSelect');
  const qCountWrap = document.getElementById('questionCountWrap');
  if (selMode && qCountWrap) {
    const sync = () => {
      qCountWrap.style.display = selMode.value === 'RANDOM_PER_ATTEMPT' ? 'flex' : 'none';
    };
    selMode.addEventListener('change', sync);
    sync();
  }
});
