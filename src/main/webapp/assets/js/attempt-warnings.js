(() => {
    const dialog = document.querySelector('#attempt-warning');
    const messages = document.querySelector('#warning-messages');
    const policy = document.querySelector('#warning-policy');
    const notice = document.querySelector('#fullscreen-notice');
    const restore = document.querySelector('#restore-fullscreen');
    const pending = new Map();
    const confirmed = new Set();
    const dismiss = document.querySelector('#dismiss-warning');
    const fullscreenButton = document.querySelector('#enter-fullscreen');
    const reminder = document.querySelector('#attempt-ai-reminder');
    const webcam = document.querySelector('[data-webcam]');
    const reminderText = {
        NO_FACE: 'Camera chưa nhận diện được khuôn mặt trong thời gian quy định. Hãy ngồi trong khung hình và kiểm tra góc camera, ánh sáng.',
        MULTIPLE_FACES: 'Camera nhận diện nhiều khuôn mặt trong thời gian quy định. Hãy điều chỉnh khung hình để chỉ có bạn xuất hiện.',
        WINDOW_BLUR: 'Bạn vừa rời cửa sổ thi. Hãy quay lại cửa sổ thi.',
        COPY_ATTEMPT: 'Đề thi nhắc nhở về thao tác sao chép trong phần câu hỏi.',
        CUT_ATTEMPT: 'Đề thi nhắc nhở về thao tác cắt trong phần câu hỏi.',
        PASTE_ATTEMPT: 'Đề thi nhắc nhở về thao tác dán trong phần câu hỏi.',
        KEYBOARD_SHORTCUT: 'Đề thi giới hạn phím tắt này. Hãy tiếp tục thao tác trong trang thi.',
        PAGE_RELOAD: 'Trang thi vừa tải lại. Hãy kiểm tra các đáp án đã lưu trước khi tiếp tục.',
        CONCURRENT_TAB_DETECTED: 'Một cửa sổ khác đã cố mở lượt thi này. Hãy tiếp tục trong cửa sổ hiện tại.',
        CONCURRENT_SESSION_DETECTED: 'Một phiên đăng nhập khác đã cố mở lượt thi này. Hãy tiếp tục trong cửa sổ hiện tại.'
    };
    const deadline = performance.now() + Number(document.querySelector('#remaining').dataset.seconds) * 1000;
    let queuedReminder;
    const surface = window.frameElement || document.documentElement;
    const isFullscreen = () => surface.ownerDocument.fullscreenElement === surface;
    const confirmLabel = dismiss.textContent;
    let fullscreenWarning = false, fullscreenKey, checkedKey;
    let stopped = false, timer, checking = false, refreshRequested = false, acknowledging = false;
    const csrf = document.querySelector('input[name="csrf"]').value;
    function open() {
        if (stopped || dialog.open) return;
        document.querySelector('#exam-submit-confirm[open]')?.close();
        if (reminder?.open) reminder.close();
        dialog.hidden = false;
        dialog.showModal();
    }
    function close() {
        if (dialog.open) dialog.close();
        dialog.hidden = true;
        messages.replaceChildren();
        notice.hidden = restore.hidden = true;
        fullscreenWarning = false;
        fullscreenKey = checkedKey = undefined;
        render();
    }
    function stop() {
        stopped = true;
        queuedReminder = undefined;
        if (reminder?.open) reminder.close();
        clearTimeout(timer);
        close();
    }
    dialog.addEventListener('cancel', event => event.preventDefault());
    function showReminder() {
        if (!queuedReminder || stopped || document.hidden || performance.now() >= deadline
            || checking || acknowledging || dialog.open || fullscreenKey || document.querySelector('#exam-submit-confirm[open]')) return;
        document.querySelector('#ai-reminder-message').textContent = reminderText[queuedReminder];
        if (!reminder.open) reminder.showModal();
    }
    if (reminder) {
        const queueReminder = code => {
            if (stopped || !Object.hasOwn(reminderText, code)) return;
            queuedReminder = code;
            showReminder();
        };
        window.addEventListener('attempt:policy-reminder', ({detail}) => queueReminder(detail));
        const shownSessions = new Set();
        window.addEventListener('attempt:session-reminder', ({detail}) => {
            if (shownSessions.has(detail)) return;
            shownSessions.add(detail);
            queueReminder(detail);
        });
        document.querySelector('#exam-submit-confirm')?.addEventListener('close',showReminder);
        webcam?.addEventListener('face:state', ({detail}) => {
            if (stopped || detail?.version !== 1) return;
            if (detail.state === 'NORMAL') {
                if (['NO_FACE','MULTIPLE_FACES'].includes(queuedReminder)) queuedReminder = undefined;
                return;
            }
            if (detail.state==='NO_FACE' && reminder.dataset.none==='true' ||
                detail.state==='MULTIPLE_FACES' && reminder.dataset.many==='true') queueReminder(detail.state);
        });
        for (const event of ['webcam:stopped', 'webcam:ai-unavailable']) {
            webcam?.addEventListener(event, () => {
                if (!['NO_FACE','MULTIPLE_FACES'].includes(queuedReminder)) return;
                queuedReminder = undefined;
                if (reminder.open) reminder.close();
            });
        }
        reminder.addEventListener('cancel', event => event.preventDefault());
        document.querySelector('#dismiss-ai-reminder').addEventListener('click', () => {
            queuedReminder = undefined;
            reminder.close();
        });
    }
    function render() {
        const needsFullscreen = fullscreenWarning && fullscreenButton && !isFullscreen();
        dismiss.textContent = needsFullscreen ? 'Xác nhận và trở lại toàn màn hình' : confirmLabel;
        dismiss.disabled = restore.disabled = stopped || acknowledging || Boolean(fullscreenKey);
        if (!needsFullscreen) restore.hidden = true;
    }
    async function confirm() {
        if (acknowledging || stopped || fullscreenKey) return;
        acknowledging = true;
        render();
        try {
            if (fullscreenWarning && fullscreenButton && !isFullscreen()) {
                const request = {};
                // Synchronous dispatch invokes the Fullscreen API while click activation is still available.
                try {
                    window.dispatchEvent(new CustomEvent('attempt:request-fullscreen', {detail:request}));
                    if (!request.result) throw Error('fullscreen unavailable');
                    await request.result;
                    if (!isFullscreen()) throw Error('fullscreen not entered');
                } catch {
                    if (!stopped) {
                        notice.textContent = 'Chưa trở lại toàn màn hình. Trình duyệt chưa cho phép hoặc không hỗ trợ. Hãy bấm Thử lại.';
                        notice.hidden = restore.hidden = false;
                    }
                    return;
                }
            }
            if (stopped || fullscreenKey) return;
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
            render();
            void poll();
        }
    }
    dismiss.addEventListener('click', confirm);
    restore.addEventListener('click', confirm);
    window.addEventListener('attempt:fullscreen-exit', ({detail:key}) => {
        if (stopped || !fullscreenButton) return;
        fullscreenWarning = true;
        if (key) { fullscreenKey = key; checkedKey = undefined; }
        notice.hidden = false;
        restore.hidden = true;
        notice.textContent = 'Bạn vừa thoát toàn màn hình. Máy chủ sẽ kiểm tra tín hiệu theo quy định của đề.';
        render();
        open();
    });
    window.addEventListener('attempt:fullscreen-checked', ({detail:key}) => {
        if (key === fullscreenKey) checkedKey = key;
    });
    window.addEventListener('attempt:fullscreen-restored', () => {
        render();
        notice.hidden = restore.hidden = true;
        if (!messages.childElementCount && dialog.open)
            policy.textContent = 'Đã quay lại toàn màn hình. Bấm xác nhận để tiếp tục.';
    });
    for (const event of ['pagehide','attempt:leaving','attempt:terminal','attempt:contact-ended'])
        window.addEventListener(event, stop);
    document.querySelector('#timeout').addEventListener('submit', stop);
    async function post(action, fields) {
        return fetch('proctoring/warnings/' + action, {
            method: 'POST', redirect: 'error', cache: 'no-store',
            headers: window.examClient ? {'X-Exam-Client':window.examClient.client} : {},
            body: new URLSearchParams({csrf, attempt: dialog.dataset.attempt, ...fields})
        });
    }
    async function poll() {
        if (stopped || document.hidden || acknowledging) return;
        if (checking) { refreshRequested = true; return; }
        clearTimeout(timer);
        checking = true;
        const evaluatedKey = checkedKey;
        let evaluated = false;
        try {
            const start = performance.now();
            const response = await post('claim', {});
            if (stopped) return;
            const count=response.headers.get('X-Warning-Count'), limit=response.headers.get('X-Warning-Limit');
            const penalty=response.headers.get('X-Warning-Penalty');
            if(count!==null)document.querySelector('#warning-count').textContent='Cảnh báo: '+count+(limit?' / '+limit:'');
            else if(response.headers.get('X-Warning-Availability')==='LEGACY_INACTIVE'){
                document.querySelector('#warning-count').textContent='Cảnh báo: chính sách cũ';
                document.querySelector('#warning-count').title='Lượt này ghi nhận tín hiệu giám sát. Cảnh báo chính thức chưa được kích hoạt cho lượt theo chính sách cũ.';
            }
            if (response.headers.get('X-Attempt-State') === 'FORCED_SUBMITTED') {
                window.dispatchEvent(new Event('attempt:terminal'));
                location.reload();
                return;
            }
            evaluated = response.ok && response.status !== 200;
            if (response.status !== 200) return;
            const message = await response.text();
            evaluated = true;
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
                if (response.headers.get('X-Warning-Rule') === 'FULLSCREEN_EXIT' && fullscreenButton) {
                    fullscreenWarning = true;
                    render();
                }
                policy.textContent = limit
                    ? `Cảnh báo ${count}/${limit} · Còn ${Math.max(0, Number(limit) - Number(count))} trước ngưỡng. Đạt ngưỡng sẽ kết thúc lượt thi và trừ ${penalty} điểm, thấp nhất là 0.`
                    : `Đã ghi nhận ${count} cảnh báo. Đề này không tự động kết thúc theo số cảnh báo.`;
                open();
            }
        } catch {
            // Loss of connectivity leaves the lease to expire on the server.
        } finally {
            if (!stopped && evaluated && evaluatedKey && evaluatedKey === fullscreenKey) {
                fullscreenKey = checkedKey = undefined;
                if (!notice.hidden && !isFullscreen())
                    notice.textContent = 'Xác nhận để trở lại toàn màn hình và tiếp tục làm bài.';
                render();
            }
            checking = false;
            showReminder();
            const delay = refreshRequested ? 0 : 8000;
            refreshRequested = false;
            if (!stopped && !document.hidden) timer = setTimeout(poll, delay);
        }
    }
    document.addEventListener('visibilitychange', poll);
    for(const event of ['focus','online','attempt:warning-check']) window.addEventListener(event, poll);
    poll();
})();
