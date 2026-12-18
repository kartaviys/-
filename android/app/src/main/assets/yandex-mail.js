// Каждый шаг заново находит узлы. Яндекс заменяет поля после ввода адресата.
function yandexMail(action, mail) {
  if (!['https://mail.yandex.ru', 'https://mail.yandex.com'].includes(location.origin)) return 'login';
  const all = (root, selector) => Array.from(root.querySelectorAll(selector));
  const visible = el => el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';
  const shown = (root, selector) => all(root, selector).filter(visible);
  const only = nodes => nodes.length === 1 ? nodes[0] : null;
  const clean = s => (s || '').replace(/[\u200b\ufeff]/g, '').replace(/\s+/g, ' ').trim();
  const value = el => clean(el?.value ?? el?.innerText);
  const labels = el => [el.innerText, el.title, el.getAttribute('aria-label'), el.getAttribute('data-title')].map(clean);
  const button = (root, pattern) => shown(root, 'a,button,[role="button"],[role="link"],[data-testid*="button" i]').find(el =>
    !el.disabled && el.getAttribute('aria-disabled') !== 'true' && !el.closest('[contenteditable="true"]') &&
    labels(el).some(s => pattern.test(s)));
  const notices = '[role="alert"],[role="status"],[class*="notification" i],[class*="toast" i],[class*="MessageSent"],[data-testid*="notification"]';
  const success = () => shown(document, notices)
    .some(el => /^(письмо (успешно )?отправлено|сообщение отправлено|message sent|email sent|your message has been sent)([.! ]|$)/i.test(value(el)));
  const subjects = shown(document, 'input,textarea,[contenteditable=true][role=textbox]').filter(el =>
    /^(subject|тема)(\s+(письма|сообщения|message))?[:*]?$/i.test(clean(el.name)) ||
    [el.placeholder, el.getAttribute('aria-label'), el.getAttribute('data-placeholder')].some(s=>/^(тема|subject)(\s.*|:)?$/i.test(clean(s))) ||
    el.closest('[data-testid*="subject" i],[data-qa*="subject" i],[class*="ComposeSubject" i]'));
  const draftFolder = !!shown(document,'a[aria-current=page][href*="#drafts"]').length || /^#drafts?(?:$|[/?])/i.test(location.hash) || /\/drafts?(?:$|\/)/i.test(location.pathname);
  const draftLink = () => shown(document,'a[href],[role="link"],button').find(el =>
    (!el.href || el.origin === location.origin) && (/^#drafts?\/?$/i.test(el.hash) ||
    labels(el).some(s=>/^(черновики|drafts)(\s+\d+)?$/i.test(s))));
  if (action === 'folder') {
    if (draftFolder) return 'folder';
    const link = draftLink();
    if (!link) return 'wait';
    link.click();
    return 'navigating';
  }
  if (action === 'openDraft') {
    if (!draftFolder) return 'wrong-folder';
    if (subjects.length) return 'occupied';
    const selector = '.mail-MessageSnippet,.mail-MessageSnippet-Wrapper,[data-testid*="message-snippet"],[data-testid="message-row"],[class*="MessageListItem"],[class*="MessageSnippet-Wrapper"],[role="row"],[data-message-id],a[href*="#drafts/"],a[href*="#compose/"]';
    const rows = shown(document, selector).filter(row => !row.parentElement.closest(selector));
    const candidates = rows.filter(row => {
      const text = clean([row.innerText, row.title, ...all(row, '[title],[aria-label]').flatMap(el =>
        [el.title, el.getAttribute('aria-label')])].join(' '));
      return text.includes(clean(mail.subject));
    });
    const matching = candidates.filter(row => row.outerHTML.toLowerCase().includes(mail.to.toLowerCase()));
    const row = only(matching) || only(candidates);
    if (!row) return candidates.length > 1 ? 'ambiguous' : 'wait';
    const link = row.matches('a') ? row : row.querySelector('a[href*="#drafts/"],a[href*="#compose/"]');
    if (link && link.origin !== location.origin) return 'wrong-folder';
    (link || row).click();
    return 'opened';
  }
  if (action === 'editor') return subjects.length === 1 ? 'ready' : 'wait';
  if (action === 'mailbox') {
    const open = subjects.length || shown(document,'.ComposePopup,.ComposeReact,.composeReact,[data-testid="compose"],[class*="ComposeWindow"]').length;
    return !open && button(document,/^(написать( письмо)?|создать письмо|compose|new message)$/i) ? 'idle' : 'busy';
  }
  if (action === 'inbox') {
    if (subjects.length) return 'draft';
    const write = button(document, /^(написать( письмо)?|создать письмо|compose|new message)(\s*[(\[].*)?$/i) ||
      only(shown(document, 'a[href="#compose"],a[href="/compose"],a[href$="/#compose"],[data-testid="compose-button"],.mail-ComposeButton'));
    if (!write) return button(document, /^(войти|log in|sign in)$/i) ? 'login' : 'wait';
    write.click();
    return 'opened';
  }
  if (action === 'sent') return window.__odsMailSent && !subjects.length ? 'sent' : 'wait';
  if (action === 'saved' && !subjects.length && window.__odsSaving === mail.to) return 'closed';
  const subject = only(subjects);
  if (!subject) return subjects.length ? 'multiple' : 'wait';

  // В одних версиях адрес и тема в шапке, а редактор и кнопки в соседней панели.
  const field = '[name="to"],[aria-label="Кому" i],[aria-label="To" i],[data-placeholder="Кому"],[aria-label="Кому:"],[placeholder="Кому" i],[placeholder="To" i],.composeYabbles__input,[data-testid*="compose-field-to"],[data-testid="recipient-input"],[data-qa="to"],[class*="Recipients-To"]';
  const editable = 'input:not([type=hidden]):not([type=file]),textarea,[contenteditable="true"],[contenteditable="plaintext-only"]';
  const recipientArea = '.composeYabbles,[class*="Yabble"],[data-testid*="recipient"],[data-testid*="compose-field-to"],[data-testid*="compose-field-cc"],[data-testid*="compose-field-bcc"],[class*="ComposeRecipients"],[name="to"],[name="cc"],[name="bcc"]';
  const root = subject.closest('.ComposePopup,.ComposeReact,.composeReact,[data-testid="compose"],[class*="ComposeWindow"],[role="dialog"]');
  let form, to, body;
  for (let scope = root || subject.parentElement; scope && scope !== document.body; scope = scope.parentElement) {
    const targets = shown(scope, field).flatMap(el => el.matches(editable) ? [el] : shown(el, editable));
    to = targets.find(el => el !== subject && !el.closest('[name="cc"],[name="bcc"],[data-testid*="field-cc"],[data-testid*="field-bcc"]'));
    if (!to) to = shown(scope, editable).find(el => el !== subject && el.closest('.composeYabbles,[data-testid="recipients"]'));
    if (!to && !scope.querySelector(recipientArea)) continue;
    const editors = shown(scope, 'textarea,[contenteditable="true"],[contenteditable="plaintext-only"]').filter(el =>
      el !== subject && el !== to && !el.closest(recipientArea) && !el.closest('[role="search"]'));
    const preferred = editors.filter(el => el.matches('[name=text],[name=body],.cke_editable,[aria-multiline=true],[data-testid*="editor" i]') ||
      el.closest('[class*="wysiwyg" i],[class*="ComposeEditor"],[class*="ComposeBody"]'));
    body = only(preferred) || only(editors);
    if (!body) {
      const frames = shown(scope,'iframe').map(f => f.contentDocument?.body).filter(b => b?.isContentEditable);
      body = only(frames);
    }
    if (body) { form = scope; break; }
    if (root) break;
  }
  if (!form) return 'wait';
  const controls = new Set([...all(form, recipientArea), ...all(form,field), to].filter(Boolean));
  const addresses = new Set();
  for (const el of controls) {
    if (body.contains(el)) continue;
    for (const node of [el, ...all(el, '[title],[data-email],[data-address],[aria-label]')]) {
      const data = [node.value, node.innerText, node.title, node.dataset.email, node.dataset.address, node.getAttribute('aria-label')].join(' ');
      for (const addr of data.match(/[a-z0-9.!#$%&'*+/=?^_~\x60{|}-]+@[a-z0-9-]+(?:\.[a-z0-9-]+)+/gi) || []) addresses.add(addr.toLowerCase());
    }
  }
  const set = (el, text) => {
    el.focus();
    const doc = el.ownerDocument;
    if (el.isContentEditable) {
      doc.getSelection().selectAllChildren(el);
      if (!doc.execCommand('insertText', false, text)) el.innerText = text;
    } else {
      Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value').set.call(el, text);
    }
    el.dispatchEvent(new InputEvent('input', {bubbles:true, inputType:'insertText', data:text}));
    el.dispatchEvent(new Event('change', {bubbles:true}));
    el.blur();
  };
  const files = () => shown(form, '[class*="attach" i],[data-testid*="attach"],[class*="FileName"]')
    .filter(el => !body.contains(el)).map(el => labels(el).join(' ')).join(' ');
  const signature = body.querySelector('.mail-signature,[data-signature],.compose-signature,[data-testid="signature"]');
  const bodyText = () => {
    const text = value(body), suffix = value(signature);
    return suffix && text.endsWith(suffix) ? clean(text.slice(0, -suffix.length)) : text;
  };
  if (action === 'address') {
    if (!to) return 'wait';
    if (value(subject) || value(to) || addresses.size || bodyText() || /\.pdf\b/i.test(files())) return 'draft';
    set(to, mail.to);
    return 'entered';
  }
  if (addresses.size > 1 || (addresses.size && !addresses.has(mail.to))) return 'wrong-address';
  if (!addresses.has(mail.to)) return 'wait';
  if (action === 'subject') {
    if (value(subject) || bodyText()) return 'draft';
    set(subject, mail.subject);
    return 'entered';
  }
  if (value(subject) !== clean(mail.subject)) return 'wait';
  if (action === 'body') {
    if (bodyText()) return 'draft';
    if (signature) {
      const doc = body.ownerDocument;
      body.focus();
      const selection = doc.getSelection();
      // Отдельный абзац, иначе Chromium клонирует атрибуты подписи на все введённые строки.
      const paragraph = doc.createElement('div');
      paragraph.append(doc.createElement('br'));
      body.prepend(paragraph);
      selection.collapse(paragraph,0);
      if (!doc.execCommand('insertText',false,mail.text + '\n\n')) return 'unsupported';
      body.blur();
    } else set(body,mail.text);
    return 'filled';
  }
  if (bodyText() !== clean(mail.text) || !mail.text.trim() || !mail.subject.trim()) return 'wait';
  if (action === 'check') return 'ready';
  const hasFiles = () => mail.files.every(name => clean(files()).includes(clean(name)));
  if (action === 'verifyDraft') return hasFiles() ? 'verified' : 'verified-text';
  if (action === 'attach') {
    const input = all(form, 'input[type="file"]').find(el => !el.disabled && (mail.files.length <= 1 || el.multiple) &&
      (!el.accept || /pdf|\*\/\*/i.test(el.accept)));
    if (!input) return 'missing';
    input.click();
    return 'uploading';
  }
  if (shown(form, '[role="progressbar"],[aria-busy="true"],[class*="uploading" i]').length) return 'wait';
  if (action === 'saveDraft' || action === 'saved') {
    const indicators = shown(form,'[class*="save" i],[data-testid*="status" i],[role="status"],[title],[aria-label]');
    const hints = indicators.filter(el=>!body.contains(el)).flatMap(labels);
    if (hints.some(s=>/^(не удалось сохранить|ошибка сохранения|failed to save|could not save)/i.test(s))) return 'error';
    if (hints.some(s=>/^(сохраняем|сохранение|saving)(\s|\.|…|$)/i.test(s))) return 'wait';
    if (hints.some(s=>/^(черновик сохран[её]н|сохранено|письмо сохранено|сохран[её]н в черновиках|draft saved|saved to drafts)(\s|[.!]|$)/i.test(s))) return 'saved';
    if (action === 'saved') return 'wait';
    const save = button(form, /^(сохранить (в черновиках|в черновики|черновик|и закрыть)|save (as draft|draft|and close))(\s*[(\[].*)?$/i);
    window.__odsSaving = mail.to;
    if (save && (!save.form || save.type !== 'submit')) {
      save.click();
      return 'saving';
    }
    return 'autosave';
  }
  if (!hasFiles() || shown(form,'[class*="AttachError"]').length) return 'wait';
  const send = button(form, /^(отправить( письмо)?|send( message)?)$/i);
  if (!send || success()) return 'wait';
  if (action === 'ready') return 'ready';
  if (action !== 'send' || mail.sendNow !== true) return 'invalid';
  window.__odsMailSent = false;
  const observer = new MutationObserver(() => {
    if (success()) {
      window.__odsMailSent = true;
      observer.disconnect();
    }
  });
  observer.observe(document.body, {childList:true, subtree:true, characterData:true});
  setTimeout(() => observer.disconnect(), 30000);
  send.click();
  return 'clicked';
}
