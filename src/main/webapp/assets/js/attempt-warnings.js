(() => {
    const dialog = document.querySelector('#attempt-warning');
    const messages = document.querySelector('#warning-messages');
    const policy = document.querySelector('#warning-policy');
    const notice = document.querySelector('#fullscreen-notice');
    const restore = document.querySelector('#restore-fullscreen');
    const pending = new Map();
    const confirmed = new Set();
    const dismiss = document.querySelector('#dismiss-warning');
    let stopped = false, timer, checking = false, refreshRequested = false, acknowledging = false;
    const csrf = document.querySelector('input[name="csrf"]').value;
    function open() {
        if (stopped || dialog.open) return;
        dialog.hidden = false;
        dialog.showModal();
    }
    function close() {
        if (dialog.open) dialog.close();
        dialog.hidden = true;
        messages.replaceChildren();
        notice.hidden = restore.hidden = true;
    }
    function stop() {
        stopped = true;
        clearTimeout(timer);
        close();
    }
    dialog.addEventListener('cancel', event => event.preventDefault());
    dismiss.addEventListener('click', async () => {
        if (acknowledging || stopped) return;
        acknowledging = true;
        dismiss.disabled = true;
        try {
            for (const [id, token] of pending) {
                const response = await post('ack', {token});
                if (response.headers.get('X-Attempt-State') === 'FORCED_SUBMITTED') {
                    window.dispatchEvent(new Event('attempt:terminal'));
                    location.reload();
                    return;
                }
                if (!response.ok) throw Error('ack');
                confirmed.add(id);
                pending.delete(id);
            }
            close();
        } catch {
            policy.textContent = 'Chưa gửi được xác nhận. Kiểm tra kết nối rồi bấm xác nhận lại.';
        } finally {
            acknowledging = false;
            dismiss.disabled = false;
            void poll();
        }
    });
    restore.addEventListener('click', () => document.querySelector('#enter-fullscreen')?.click());
    window.addEventListener('attempt:fullscreen-exit', () => {
        if (stopped) return;
        notice.hidden = restore.hidden = false;
        notice.textContent = 'Bạn vừa thoát toàn màn hình. Máy chủ sẽ kiểm tra tín hiệu theo quy định của đề.';
        open();
    });
    window.addEventListener('attempt:fullscreen-restored', () => {
        notice.hidden = restore.hidden = true;
        if (!messages.childElementCount && dialog.open)
            policy.textContent = 'Đã quay lại toàn màn hình. Bấm xác nhận để tiếp tục.';
    });
    for (const event of ['pagehide','attempt:leaving','attempt:terminal'])
        window.addEventListener(event, stop);
    document.querySelector('#timeout').addEventListener('submit', stop);
    async function post(action, fields) {
        return fetch('proctoring/warnings/' + action, {
            method: 'POST', redirect: 'error', cache: 'no-store',
            body: new URLSearchParams({csrf, attempt: dialog.dataset.attempt, ...fields})
        });
    }
    async function poll() {
        if (stopped || document.hidden || acknowledging) return;
        if (checking) { refreshRequested = true; return; }
        clearTimeout(timer);
        checking = true;
        try {
            const start = performance.now();
            const response = await post('claim', {});
            if (stopped) return;
            const count=response.headers.get('X-Warning-Count'), limit=response.headers.get('X-Warning-Limit');
            const penalty=response.headers.get('X-Warning-Penalty');
            if(count!==null)document.querySelector('#warning-count').textContent='Cảnh báo: '+count+(limit?' / '+limit:'');
            else if(response.headers.get('X-Warning-Availability')==='LEGACY_INACTIVE')
                document.querySelector('#warning-count').textContent='Cảnh báo: chính sách cũ';
                document.querySelector('#warning-count').title='Lượt này ghi nhận tín hiệu giám sát. Cảnh báo chính thức chưa được kích hoạt cho lượt theo chính sách cũ.';
            if (response.headers.get('X-Attempt-State') === 'FORCED_SUBMITTED') {
                window.dispatchEvent(new Event('attempt:terminal'));
                location.reload();
                return;
            }
            if (response.status !== 200) return;
            const message = await response.text();
            const token = response.headers.get('X-Warning-Claim');
            const id = response.headers.get('X-Warning-Id');
            if (!token || !id || stopped || document.hidden || performance.now() - start > 25000) return;
            if (confirmed.has(id)) {
                await post('ack', {token});
                return;
            }
            if (acknowledging) return;
            const first = !pending.has(id);
            pending.set(id, token);
            if (first) {
                const item = document.createElement('li');
                item.textContent = message;
                messages.append(item);
                if (response.headers.get('X-Warning-Rule') === 'FULLSCREEN_EXIT') notice.hidden = true;
                policy.textContent = limit
                    ? `Cảnh báo ${count}/${limit} · Còn ${Math.max(0, Number(limit) - Number(count))} trước ngưỡng. Đạt ngưỡng sẽ kết thúc lượt thi và trừ ${penalty} điểm, thấp nhất là 0.`
                    : `Đã ghi nhận ${count} cảnh báo. Đề này áp dụng nhắc nhở, bạn được tiếp tục làm bài.`;
                open();
            }
        } catch {
            // Loss of connectivity leaves the lease to expire on the server.
        } finally {
            checking = false;
            const delay = refreshRequested ? 0 : 8000;
            refreshRequested = false;
            if (!stopped && !document.hidden) timer = setTimeout(poll, delay);
        }
    }
    document.addEventListener('visibilitychange', poll);
    for(const event of ['focus','online','attempt:warning-check']) window.addEventListener(event, poll);
    poll();
})();
