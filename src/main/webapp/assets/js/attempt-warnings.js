(() => {
    const banner = document.querySelector('#attempt-warning');
    const csrf = document.querySelector('input[name="csrf"]').value;
    async function post(action, fields) {
        return fetch('proctoring/warnings/' + action, {
            method: 'POST', redirect: 'error', cache: 'no-store',
            body: new URLSearchParams({csrf, attempt: banner.dataset.attempt, ...fields})
        });
    }
    async function poll() {
        try {
            if (document.visibilityState !== 'visible') return;
            const start = performance.now();
            const response = await post('claim', {});
            const count=response.headers.get('X-Warning-Count'), limit=response.headers.get('X-Warning-Limit');
            if(count!==null)document.querySelector('#warning-count').textContent='Cảnh báo đã ghi nhận: '+count+(limit?' / '+limit:'');
            if (response.headers.get('X-Attempt-State') === 'FORCED_SUBMITTED') { location.reload(); return; }
            if (response.status !== 200) return;
            const message = await response.text();
            const token = response.headers.get('X-Warning-Claim');
            if (!token || document.hidden || performance.now() - start > 25000) return;
            banner.textContent = message;
            banner.hidden = false;
            await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
            if (!document.hidden && performance.now() - start < 29000) await post('ack', {token});
        } catch {
            // Loss of connectivity leaves the lease to expire on the server.
        } finally {
            setTimeout(poll, 8000);
        }
    }
    poll();
})();
