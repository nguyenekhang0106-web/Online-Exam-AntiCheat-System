(() => {
  const selector = "form[data-exam-write],form[data-crud-write]";
  const main = document.querySelector("main");
  if (!main) return;
  let busy = false;
  let blocked = false;
  let warning;
  let leaving = false;
  let toastTimer = 0;
  const toast = document.createElement("aside");
  toast.className = "exam-toast";
  toast.hidden = true;
  const message = document.createElement("span");
  message.setAttribute("role", "status");
  const close = document.createElement("button");
  close.type = "button";
  close.textContent = "Đóng";
  const clearToastTimer = () => { if (toastTimer) { clearTimeout(toastTimer); toastTimer = 0; } };
  const hideToast = () => { clearToastTimer(); toast.hidden = true; };
  const scheduleToastHide = () => {
    clearToastTimer();
    if (!toast.hidden && toast.dataset.tone === "success") toastTimer = setTimeout(hideToast, 4500);
  };
  close.onclick = hideToast;
  toast.addEventListener("pointerenter", clearToastTimer);
  toast.addEventListener("focusin", clearToastTimer);
  toast.addEventListener("pointerleave", scheduleToastHide);
  toast.addEventListener("focusout", scheduleToastHide);
  document.addEventListener("keydown", e => { if (e.key === "Escape" && !toast.hidden) hideToast(); });
  toast.append(message, close);
  document.body.append(toast);
  function notify(text, tone = "info") {
    toast.dataset.tone = tone;
    toast.className = "exam-toast is-" + tone;
    const assertive = tone === "error" || tone === "warning";
    message.setAttribute("role", assertive ? "alert" : "status");
    toast.setAttribute("aria-live", assertive ? "assertive" : "polite");
    message.textContent = text;
    toast.hidden = false;
    scheduleToastHide();
  }
  const controls = form => [...form.elements].filter(el =>
    el.name && !["hidden", "submit", "button"].includes(el.type));
  const value = el => el.type === "password" ? !!el.value : el.type === "checkbox" ? el.checked : el.value;
  const baseline = new WeakMap();
  function remember(root) {
    for (const form of root.querySelectorAll(selector)) {
      for (const el of controls(form)) if (!baseline.has(el)) baseline.set(el, value(el));
    }
  }
  remember(main);
  const dirty = form => controls(form).some(el => value(el) !== baseline.get(el));
  window.addEventListener("beforeunload", event => {
    if (!leaving && [...main.querySelectorAll(selector)].some(dirty)) {
      event.preventDefault();
      event.returnValue = "";
    }
  });
  const actionOf = form => form.querySelector("button[name=action]")?.value;
  function key(form) {
    const action = actionOf(form);
    return [action, form.elements.scope?.value, action === "revise" && form.elements.version.value,
      action === "cancel" && form.elements.target.value].join(":");
  }
  function feedback(form, text, reload = false, tone = "error") {
    let node = form.querySelector(".exam-feedback");
    if (!node) {
      node = document.createElement("p");
      node.setAttribute("role", "alert");
      form.append(node);
    }
    node.className = tone === "warning" ? "exam-feedback is-warning" : "exam-feedback";
    delete node.dataset.validation;
    node.textContent = text;
    if (reload) {
      const link = document.createElement("a");
      link.href = location.href;
      link.textContent = "Mở dữ liệu mới trong tab khác";
      link.target = "_blank";
      link.rel = "noopener";
      node.append(" ", link);
    }
    return node;
  }
  const createForm = main.querySelector("form[data-exam-create]");
  if (createForm) createForm.noValidate = true;
  function clearFieldError(el) {
    const id = "exam-create-error-" + el.name;
    document.getElementById(id)?.remove();
    if (el.getAttribute("aria-describedby") === id) el.removeAttribute("aria-describedby");
    el.removeAttribute("aria-invalid");
  }
  function showCreateErrors(form, errors) {
    let first;
    for (const [name, text] of errors) {
      const el = form.elements.namedItem(name);
      if (!el || !el.matches("input, select, textarea")) continue;
      const id = "exam-create-error-" + name;
      const node = document.getElementById(id) || document.createElement("span");
      node.id = id;
      node.className = "exam-field-error";
      node.textContent = text;
      el.after(node);
      el.setAttribute("aria-invalid", "true");
      el.setAttribute("aria-describedby", id);
      first ??= el;
    }
    form.inert = false;
    first?.focus();
  }
  function validateCreate(form) {
    const fields = form.elements;
    const messages = {
      subject: "Hãy chọn môn học.",
      title: "Hãy nhập tên đề, tối đa 200 ký tự.",
      duration: "Thời lượng phải là số nguyên từ 1 đến 32767 phút.",
      attempts: "Số lượt tối đa phải là số nguyên từ 1 đến 32767.",
      pass: "Điểm đạt phải từ 0 đến 100 và có tối đa 2 chữ số thập phân."
    };
    const errors = Object.entries(messages).filter(([name]) => !fields[name].validity.valid ||
      (name === "title" && !fields.title.value.trim()));
    const count = fields.count;
    if (fields.mode.value === "RANDOM_PER_ATTEMPT" && (!count.value || !count.validity.valid))
      errors.push(["count", "Hãy nhập số câu cần rút là số nguyên dương."]);
    if (fields.mode.value === "FIXED" && (count.value || count.validity.badInput))
      errors.push(["count", "Để trống số câu cần rút khi chọn Cố định."]);
    if (new TextEncoder().encode(fields.instructions.value).length > 65535)
      errors.push(["instructions", "Hướng dẫn vượt giới hạn 65.535 byte. Hãy rút ngắn nội dung."]);
    return errors;
  }
  main.addEventListener("invalid", event => {
    const el = event.target;
    const form = el.form;
    if (!form?.matches(selector)) return;
    el.setAttribute("aria-invalid", "true");
    if (form.querySelector(":invalid") === el) {
      const text = el.validationMessage || "Kiểm tra lại dữ liệu nhập.";
      const node = feedback(form, text, false, "error");
      node.dataset.validation = "true";
      notify(text, "error");
    }
  }, true);
  const clearValidity = event => {
    const el = event.target;
    if (el.form === createForm && createForm) {
      clearFieldError(el);
      if (el.name === "mode") clearFieldError(createForm.elements.count);
      return;
    }
    if (!el.hasAttribute?.("aria-invalid") || !el.checkValidity?.()) return;
    el.removeAttribute("aria-invalid");
    const node = el.form?.querySelector(".exam-feedback[data-validation]");
    if (node && !el.form.querySelector(":invalid")) node.remove();
  };
  main.addEventListener("input", clearValidity);
  createForm?.addEventListener("change", clearValidity);
  function checkMediaSize(input) {
    const tooLarge=[...input.files].some(file=>file.size>Number(input.dataset.maxBytes));
    input.setCustomValidity(tooLarge?input.dataset.sizeError:"");
    if(tooLarge)input.reportValidity();
    return !tooLarge;
  }
  main.addEventListener("change", event=>{
    if(event.target.matches('input[type="file"][data-max-bytes]'))checkMediaSize(event.target);
  });
  main.addEventListener("change", clearValidity);
  const headers = {"X-Partial-Update":"exam-form"};
  async function request(url, options, timeout=30000) {
    const response = await fetch(url, {headers, ...options, cache:"no-store", signal:AbortSignal.timeout(timeout)});
    if (response.status === 401 || response.redirected && new URL(response.url).pathname.endsWith("/login")) {
      blocked = true;
      leaving = true;
      main.hidden = true;
      location.replace(response.redirected ? response.url : new URL(document.querySelector('script[src*="/assets/js/async-form.js"]').src).pathname.replace(/\/assets\/js\/async-form\.js$/, "/login"));
      throw Error("Phiên đăng nhập đã hết hạn.");
    }
    if (response.redirected) throw Error("Phản hồi chuyển hướng ngoài dự kiến.");
    return response;
  }
  function openSaved(destination) {
    const url=new URL(destination,location.href);
    if(url.origin!==location.origin)throw Error();
    leaving=true;
    location.assign(url);
  }
  async function checkQuestionSave(endpoint, saveKey, checks=1) {
    const url=new URL(endpoint,location.href);
    url.searchParams.set("saveKey",saveKey);
    for(let i=0;i<checks && !leaving;i++){
      if(i>0)await new Promise(resolve=>setTimeout(resolve,1500));
      try{
        const response=await request(url,{headers:{}},3500);
        const destination=response.headers.get("X-CRUD-Location");
        if(response.status===204 && destination){openSaved(destination);return true;}
        if(![404,503].includes(response.status))return false;
      }catch{
        if(leaving)return true;
      }
    }
    return leaving;
  }
  function preserve(form, next) {
    const changed = controls(form).filter(el => value(el) !== baseline.get(el));
    if (!changed.length) return;
    const oldBaseChanged = controls(form).some(el => {
      const fresh = next.elements.namedItem(el.name);
      return !fresh || baseline.get(el) !== value(fresh) || fresh.disabled !== el.disabled;
    });
    const missingChoice = changed.some(el => el.tagName === "SELECT" &&
      ![...(next.elements.namedItem(el.name)?.options || [])].some(option => option.value === el.value));
    if (oldBaseChanged || missingChoice || form.dataset.conflict) {
      next.replaceWith(form);
      form.dataset.conflict = "true";
      feedback(form, "Dữ liệu gốc của form đã thay đổi. Đối chiếu bản mới trước khi lưu.", true, "warning");
      return;
    }
    for (const el of changed) {
      const fresh = next.elements.namedItem(el.name);
      if (el.type === "checkbox") fresh.checked = el.checked;
      else if (el.type === "file") fresh.files = el.files;
      else fresh.value = el.value;
    }
  }
  function update(doc, submitted, button, stamp) {
    const regions = [...doc.querySelectorAll("[data-exam-region]")];
    if (!regions.length) throw Error("Thiếu nội dung cập nhật.");
    const focused = document.activeElement === document.body ? button : document.activeElement;
    const focusedForm = focused?.form;
    const focusKey = focusedForm && key(focusedForm);
    const focusName = focused?.name, focusValue = focused?.value;
    const caret = focused?.selectionStart;
    const selectionEnd = focused?.selectionEnd;
    const anchor = focusedForm && focusedForm !== submitted ? focused : (button.isConnected ? button : submitted);
    const top = anchor.getBoundingClientRect().top;
    const targets = regions.map(region => {
      const old = main.querySelector('[data-exam-region="'+CSS.escape(region.dataset.examRegion)+'"]');
      if (!old) throw Error("Thiếu vùng cập nhật.");
      return old;
    });
    regions.forEach((region,i) => {
      const old = targets[i];
      remember(region);
      // Key rows by question version so editing one question keeps the others intact.
      if (region.dataset.examRegion === "questions") {
        const rows = new Map([...old.querySelectorAll(".exam-item-form")].map(f => [key(f),f]));
        for (const next of region.querySelectorAll(".exam-item-form")) {
          const prior = rows.get(key(next));
          if (prior && prior !== submitted && controls(prior).every(el =>
              baseline.get(el) === value(next.elements.namedItem(el.name)))) {
            next.closest("article").replaceWith(prior.closest("article"));
          }
        }
      }
      const freshForms = [...region.querySelectorAll(selector)];
      for (const form of old.querySelectorAll(selector)) {
        if (form === submitted) continue;
        const next = freshForms.find(f => key(f) === key(form));
        if (next) preserve(form,next);
      }
      old.replaceWith(region);
    });
    for (const form of main.querySelectorAll(selector)) {
      if (form.elements.stamp && !form.dataset.conflict) form.elements.stamp.value = stamp;
    }
    document.dispatchEvent(new Event("crud:updated"));
    if ((!focused?.isConnected || document.activeElement === document.body) && focusedForm) {
      const newForm = [...main.querySelectorAll(selector)].find(f => key(f) === focusKey);
      const next = [...(newForm?.elements || [])].find(el => el.name === focusName &&
        (el.type !== "submit" || el.value === focusValue)) || main.querySelector("button[value=add]");
      next?.focus({preventScroll:true});
      if (caret != null && next?.setSelectionRange) next.setSelectionRange(caret,selectionEnd);
    }
    const nextAnchor = anchor.isConnected ? anchor : document.activeElement;
    if (nextAnchor && nextAnchor !== document.body)
      window.scrollBy({top:nextAnchor.getBoundingClientRect().top-top,behavior:"instant"});
  }
  async function synchronize(action, result, submitted, button) {
    if(submitted.hasAttribute("data-crud-write")){
      const current = submitted.closest("[data-crud-region]");
      const region = current.dataset.crudRegion;
      const response = await request(location.href,{headers:{"X-Partial-Update":"crud-form"}});
      if(!response.ok || response.headers.get("X-CRUD-Region") !== region) throw Error();
      const doc=new DOMParser().parseFromString(await response.text(),"text/html");
      const freshRegions=[...doc.querySelectorAll('[data-crud-region="'+CSS.escape(region)+'"]')];
      if(!freshRegions.length || freshRegions.some(r=>r.querySelector("script")))throw Error();
      const oldRegions=freshRegions.length===1 && !freshRegions[0].dataset.crudPart ? [current] : freshRegions.map(r=>{
        const part=r.dataset.crudPart;
        const old=part ? main.querySelector('[data-crud-region="'+CSS.escape(region)+'"][data-crud-part="'+CSS.escape(part)+'"]') : null;
        if(!old)throw Error();
        return old;
      });
      const formKey=f=>f.dataset.formKey || [f.getAttribute("action"),f.elements.id?.value,f.elements.role?.value,
        f.elements.student?.value,f.elements.offering?.value,f.elements.event?.value,actionOf(f)].join(":");
      const otherForms=freshRegions.flatMap(r=>[...r.querySelectorAll(selector)]);
      freshRegions.forEach(remember);
      for(const old of oldRegions){
        for(const form of old.querySelectorAll(selector)){
          if(form===submitted || !dirty(form))continue;
          const next=otherForms.find(f=>formKey(f)===formKey(form));
          if(next) preserve(form,next);
        }
      }
      const previousRow = submitted.closest("[data-row-key]");
      const previousKey = previousRow?.dataset.rowKey;
      const rowTop = previousRow?.getBoundingClientRect().top;
      for (const old of oldRegions) {
        for (const details of old.querySelectorAll("details[open]")) {
          if (details.contains(submitted)) continue;
          const rowKey = details.closest("[data-row-key]")?.dataset.rowKey;
          const counterpart = rowKey && freshRegions.map(r=>r.querySelector('[data-row-key="'+CSS.escape(rowKey)+'"] details')).find(Boolean);
          if (counterpart && counterpart.querySelector("form")?.getAttribute("action") === details.querySelector("form")?.getAttribute("action")) counterpart.open = true;
        }
      }
      const top=button.getBoundingClientRect().top;
      const keepFocus=document.activeElement===document.body || oldRegions.some(old=>old.contains(document.activeElement));
      const submittedKey=formKey(submitted);
      const nextForm=otherForms.find(f=>formKey(f)===submittedKey);
      oldRegions.forEach((old,i)=>old.replaceWith(freshRegions[i]));
      document.dispatchEvent(new Event("crud:updated"));
      if(keepFocus){
        const row = previousKey && freshRegions.map(r=>r.querySelector('[data-row-key="'+CSS.escape(previousKey)+'"]')).find(Boolean);
        const next=row?.querySelector("summary") || row?.querySelector("button:not([type=button]),a")
          || nextForm?.querySelector("button:not([type=button])")
          || (row?.hasAttribute("tabindex") ? row : null)
          || freshRegions.map(r=>r.querySelector("a,summary,button")).find(Boolean);
        if(next){
          const anchorTop = next === row && rowTop != null ? rowTop : top;
          next.focus({preventScroll:true});
          window.scrollBy({top:next.getBoundingClientRect().top-anchorTop,behavior:"instant"});
        }
      }
      return;
    }
    const url = new URL(location.href);
    url.searchParams.set("id",result.examId);
    url.searchParams.set("part",action);
    url.searchParams.set("expected",result.stamp);
    const fragment = await request(url,{method:"GET"});
    if (!fragment.ok || fragment.headers.get("X-Exam-Fragment") !== action) throw Error();
    const doc = new DOMParser().parseFromString(await fragment.text(),"text/html");
    if (warning?.open) warning.close();
    submitted.inert = false;
    button.disabled = false;
    update(doc,submitted,button,result.stamp);
  }
  main.addEventListener("submit", async event => {
    const form = event.target;
    if(form.matches("[data-exam-question-filter]")){
      event.preventDefault();
      if(busy || blocked)return;
      const picker=form.parentElement.querySelector('[data-exam-region="picker"] select[name="version"]');
      if(!picker)return;
      const button=event.submitter;
      const page=new URL(form.action,location.href);
      page.search=new URLSearchParams(new FormData(form));
      page.hash="";
      const fragment=new URL(page);
      fragment.searchParams.set("part","filterQuestions");
      busy=true;
      form.setAttribute("aria-busy","true");
      if(button)button.disabled=true;
      try{
        const response=await request(fragment,{method:"GET"});
        if(!response.ok || response.headers.get("X-Exam-Fragment")!=="filterQuestions")throw Error();
        const doc=new DOMParser().parseFromString(await response.text(),"text/html");
        const choices=doc.querySelector('[data-exam-region="picker"] select[name="version"]');
        if(!choices)throw Error();
        const previous=picker.value;
        picker.replaceChildren(...choices.options);
        if([...picker.options].some(option=>option.value===previous))picker.value=previous;
        else baseline.set(picker,picker.value);
        history.replaceState(history.state,"",page);
      }catch{
        if(!leaving)notify("Chưa lọc được câu hỏi. Vui lòng thử lại.","error");
      }finally{
        form.removeAttribute("aria-busy");
        if(button)button.disabled=false;
        busy=false;
      }
      return;
    }
    if (!form.matches(selector) || !event.submitter) return;
    event.preventDefault();
    if (busy || blocked || form.dataset.conflict) return;
    const button = event.submitter;
    if (form === createForm) {
      for (const field of controls(form)) clearFieldError(field);
      form.querySelector(".exam-feedback")?.remove();
      const errors = validateCreate(form);
      if (errors.length) { showCreateErrors(form, errors); return; }
    }
    for(const input of form.querySelectorAll('input[type="file"][data-max-bytes]'))
      if(!checkMediaSize(input))return;
    const fields = new FormData(form,button);
    const saveResult=form.elements.saveKey?.dataset.saveResult;
    const saveKey=saveResult ? fields.get("saveKey") : null;
    const body = form.enctype === "multipart/form-data" && [...fields.values()].some(v => v instanceof File && v.size)
      ? fields : new URLSearchParams([...fields].filter(([,v]) => typeof v === "string"));
    const mediaUpload=Boolean(saveKey && body instanceof FormData);
    const avatarUpload=form.hasAttribute("data-avatar-upload") && body instanceof FormData;
    const action = fields.get("action");
    const submittedForm = warning?.contains(form)
      ? [...main.querySelectorAll("details form")].find(f => f.elements.scope.value === body.get("scope")) || form
      : form;
    const sentValues = new Map(controls(submittedForm).map(el => [el, value(el)]));
    const navigate = ["create","PUBLISHED","CLOSED","ARCHIVED"].includes(action);
    if (navigate && [...main.querySelectorAll(selector)].some(f => f !== form && dirty(f))
        && !confirm("Có dữ liệu chưa lưu ở form khác. Tiếp tục chuyển trang?")) return;
    busy = true;
    form.inert = true;
    button.disabled = true;
    button.dataset.loading = "true";
    form.setAttribute("aria-busy","true");
    const buttonLabel=button.textContent;
    if(mediaUpload || avatarUpload){
      button.textContent="Đang tải lên…";
      notify(avatarUpload ? "Đang tải ảnh đại diện. Vui lòng chờ." : "Đang tải tệp lên và lưu câu hỏi. Vui lòng chờ.","info");
    }
    form.querySelector(".exam-feedback")?.remove();
    for (const el of form.querySelectorAll("[aria-invalid]")) el.removeAttribute("aria-invalid");
    let committed = false;
    let result;
    try {
      const generic=form.hasAttribute("data-crud-write");
      const target=button.getAttribute("formaction") || form.getAttribute("action") || location.href;
      const response = await request(target,
        {method:form.method,body,headers:generic?{"X-Partial-Update":"crud-form"}:headers},mediaUpload?120000:30000);
      if(saveKey && response.headers.get("X-CRUD-Save-Uncertain")==="1")throw Error();
      if (response.headers.get("X-Exam-Warning") === "overlap") {
        warning?.remove();
        warning = document.createElement("dialog");
        const doc = new DOMParser().parseFromString(await response.text(),"text/html");
        const card = doc.querySelector(".card");
        if (!card) throw Error();
        warning.append(card);
        const back = warning.querySelector("a");
        back.onclick = e => { e.preventDefault(); warning.close(); };
        main.append(warning);
        warning.showModal();
        return;
      }
      if (!response.ok) {
        if (form === createForm && response.status === 400 && response.headers.get("X-Exam-Validation") === "create") {
          const doc = new DOMParser().parseFromString(await response.text(), "text/html");
          const errors = [...doc.querySelectorAll("[data-field-error]")].map(node => [node.dataset.fieldError, node.textContent]);
          if (errors.length) { showCreateErrors(form, errors); return; }
        }
        if (response.status === 403) {
          const access = await request(location.href,{method:"HEAD",headers:{}});
          if (access.status === 403 || access.status === 404) {
            blocked = true;
            main.hidden = true;
            notify("Bạn không còn quyền xem nội dung này.","error");
            return;
          }
        }
        const messages = {400:"Dữ liệu chưa hợp lệ.",403:"Quyền truy cập hoặc mã CSRF không hợp lệ.",
          404:"Không tìm thấy dữ liệu trong phạm vi truy cập.",409:"Phiên bản hoặc trạng thái đã thay đổi.",
          413:"Tệp hoặc yêu cầu tải lên vượt giới hạn.",422:"Kiểm tra lại dữ liệu nhập.",503:"Dịch vụ tạm thời chưa sẵn sàng."};
        const text = response.headers.get("Content-Type")?.startsWith("text/plain")
          ? await response.text() : messages[response.status] || "Máy chủ báo lỗi.";
        const tone = response.status === 409 ? "warning" : "error";
        feedback(form,text,response.status === 409,tone);
        notify(text,tone);
        return;
      }
      if(generic){
        if(response.status!==204)throw Error();
        const destination=response.headers.get("X-CRUD-Location");
        if(saveKey && new URL(target,location.href).pathname.endsWith("/new") && !destination)throw Error();
        committed=true;
        if(destination){
          openSaved(destination);
          return;
        }
        await synchronize(action,null,form,button);
        notify(avatarUpload ? "Đã cập nhật ảnh đại diện." : "Đã lưu thay đổi.","success");return;
      }
      result = await response.json();
      if (!/^\d+$/.test(result.examId) || !/^\d+$/.test(result.stamp)
          || action !== "create" && result.examId !== body.get("id")) throw Error();
      committed = true;
      const url = new URL(location.href);
      url.searchParams.set("id",result.examId);
      if (navigate) {
        leaving = true;
        url.search = new URLSearchParams({id:result.examId});
        location.assign(url);
        return;
      }
      const anchorButton = submittedForm === form ? button : [...submittedForm.querySelectorAll("button")]
        .find(b => b.value === action) || button;
      await synchronize(action,result,submittedForm,anchorButton);
      if (submittedForm.isConnected) for (const [el,v] of sentValues) baseline.set(el,v);
      notify("Đã lưu thay đổi.","success");
    } catch {
      blocked = true;
      if(!committed && saveKey){
        if(leaving)return;
        const checking="Kết nối bị gián đoạn. Đang kiểm tra kết quả lưu trên máy chủ…";
        notify(checking,"warning");
        feedback(form,checking,false,"warning");
        if(await checkQuestionSave(saveResult,saveKey,9))return;
      }
      const text = committed ? "Đã lưu. Hãy tải lại để đồng bộ giao diện." :
        "Chưa xác định được kết quả lưu. Kiểm tra dữ liệu trước khi gửi lại.";
      const tone = committed ? "warning" : "error";
      notify(text,tone);
      const problem=feedback(form,text,true,tone);
      if(!committed && saveKey){
        const check=document.createElement("button");
        check.type="button";
        check.textContent="Kiểm tra lại kết quả";
        problem.append(" ",check);
        check.onclick=async()=>{
          check.disabled=true;
          if(await checkQuestionSave(saveResult,saveKey))return;
          notify("Máy chủ chưa xác nhận kết quả lưu. Giữ lại form và kiểm tra lại sau.","warning");
          check.disabled=false;
        };
      }
      if (committed && !navigate) {
        const retry = document.createElement("button");
        retry.type = "button";
        retry.textContent = "Đồng bộ lại";
        form.querySelector(".exam-feedback").append(" ",retry);
        retry.onclick = async () => {
          if ([...sentValues].some(([el,v]) => value(el) !== v)) {
            notify("Form đã được sửa tiếp. Hãy đối chiếu bản chính thức ở tab mới.","warning");
            return;
          }
          retry.disabled = true;
          try {
            await synchronize(action,result,submittedForm,button);
            if (submittedForm.isConnected) for (const [el,v] of sentValues) baseline.set(el,v);
            blocked = false;
            form.querySelector(".exam-feedback")?.remove();
            notify("Đã đồng bộ dữ liệu.","success");
          } catch {
            notify("Chưa thể đồng bộ. Hãy đối chiếu dữ liệu ở tab mới.","error");
            retry.disabled = false;
          }
        };
      }
    } finally {
      form.inert = false;
      if(mediaUpload || avatarUpload){
        button.textContent=buttonLabel;
        if(toast.dataset.tone==="info")hideToast();
      }
      button.disabled = false;
      delete button.dataset.loading;
      form.removeAttribute("aria-busy");
      busy = false;
    }
  });
})();
