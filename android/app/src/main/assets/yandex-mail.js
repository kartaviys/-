// Функция вызывается внутри WebView. За пределами почты ни одно поле не заполняется.
function yandexMail(action, mail) {
  if (!['https://mail.yandex.ru', 'https://mail.yandex.com'].includes(location.origin)) return 'login';
  const all = (root, selector) => Array.from(root.querySelectorAll(selector));
  const visible = el => el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';
  const shown = (root, selector) => all(root, selector).filter(visible);
  const only = nodes => nodes.length === 1 ? nodes[0] : null;
  const clean = s => (s || '').replace(/[\u200b\ufeff]/g, '').replace(/\s+/g, ' ').trim();
  const value = el => clean(el.value ?? el.innerText);
  const button = (root, pattern) => shown(root, 'a,button,[role="button"]').find(el =>
    !el.disabled && el.getAttribute('aria-disabled') !== 'true' &&
    [el.innerText, el.title, el.getAttribute('aria-label')].some(s => pattern.test(clean(s))));
  const success = () => shown(document, '[role="alert"],[role="status"],[class*="notification" i],[class*="toast" i],[class*="MessageSent"],[data-testid*="notification"]')
    .some(el => /^(письмо (успешно )?отправлено|сообщение отправлено|message sent|email sent|your message has been sent)([.! ]|$)/i.test(value(el)));
  const subjects = shown(document, 'input[name="subject"],input[placeholder="Тема"],input[placeholder="Subject"],input[data-testid*="subject" i]');
  if (action === 'inbox') {
    if (subjects.length) return 'draft';
    const write = button(document, /^(написать( письмо)?|создать письмо|compose|new message)$/i) ||
      only(shown(document, 'a[href="#compose"],a[href="/compose"],a[href$="/#compose"],[data-testid="compose-button"]'));
    if (!write) return button(document, /^(войти|log in|sign in)$/i) ? 'login' : 'wait';
    write.click();
    return 'opened';
  }
  if (action === 'sent') return window.__odsMailSent && !subjects.length ? 'sent' : 'wait';
  const subject = only(subjects);
  if (!subject) return subjects.length ? 'draft' : 'wait';
  const form = subject.closest('.ComposePopup,.ComposeReact,.composeReact,.ComposeContent,[data-testid="compose"],[role="dialog"],form') ||
    subject.closest('[class*="ComposePopup-Content"],[class*="ComposeWindow"]');
  if (!form) return 'wait';
  const field = 'input[name="to"],textarea[name="to"],[contenteditable="true"][name="to"],[aria-label="Кому"],[aria-label="To"],.composeYabbles__input,[data-testid*="compose-field-to"]';
  const editable = 'input,textarea,[contenteditable="true"]';
  const to = shown(form, field).map(el => el.matches(editable) ? el : el.querySelector(editable)).find(Boolean);
  const body = only(shown(form, 'textarea[name="text"],textarea[name="body"],.cke_editable[contenteditable="true"],.composeWysiwyg[contenteditable="true"],.composeWysiwyg [contenteditable="true"],[role="textbox"][aria-multiline="true"][contenteditable="true"],[contenteditable="true"][data-testid*="editor"]').filter(el => el !== to));
  if (!to || !body) return 'wait';

  // Сравниваем весь список адресатов, включая скрытые поля копии и адреса в плашках.
  const recipients = () => {
    const emails = new Set();
    const controls = all(form, '[name="to"],[name="cc"],[name="bcc"],.composeYabbles,.composeYabbles__input,[class*="Yabble"],[data-testid*="recipient"],[data-testid*="compose-field-to"],[data-testid*="compose-field-cc"],[data-testid*="compose-field-bcc"]');
    for (const el of [to, ...controls]) {
      if (body.contains(el)) continue;
      const parts = [el, ...all(el, '[title],[data-email],[data-address],[aria-label]')];
      for (const node of parts) {
        const data = [node.value, node.innerText, node.title, node.dataset.email, node.dataset.address, node.getAttribute('aria-label')].join(' ');
        for (const addr of data.match(/[a-z0-9.!#$%&'*+/=?^_~\x60{|}-]+@[a-z0-9-]+(?:\.[a-z0-9-]+)+/gi) || []) emails.add(addr.toLowerCase());
      }
    }
    return emails;
  };
  const set = (el, text) => {
    el.focus();
    if (el.isContentEditable) {
      const selection = getSelection();
      selection.selectAllChildren(el);
      if (!document.execCommand('insertText', false, text)) el.innerText = text;
    } else {
      Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value').set.call(el, text);
    }
    el.dispatchEvent(new InputEvent('input', {bubbles:true, inputType:'insertText', data:text}));
    el.dispatchEvent(new Event('change', {bubbles:true}));
  };
  const files = () => shown(form, '[class*="attach" i], [data-testid*="attach"], [class*="FileName"]')
    .filter(el => !body.contains(el)).map(el => [el.title, el.innerText, el.getAttribute('aria-label')].join(' ')).join(' ');
  if (action === 'fill') {
    if (value(subject) || value(to) || recipients().size || value(body) || /\.pdf\b/i.test(files())) return 'draft';
    set(to, mail.to);
    to.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true}));
    to.blur();
    set(subject, mail.subject);
    set(body, mail.text);
    body.blur();
    return 'filled';
  }
  const addresses = recipients();
  if (addresses.size > 1 || (addresses.size && !addresses.has(mail.to))) return 'wrong-address';
  if (!addresses.has(mail.to) || value(subject) !== clean(mail.subject) || value(body) !== clean(mail.text)) return 'wait';
  if (action === 'check') return 'ready';
  if (action === 'attach') {
    const input = all(form, 'input[type="file"]').find(el => !el.disabled && (mail.files.length <= 1 || el.multiple) &&
      (!el.accept || /pdf|\*\/\*/i.test(el.accept)));
    if (!input) return 'missing';
    input.click();
    return 'uploading';
  }
  if (shown(form, '[role="progressbar"],[aria-busy="true"],[class*="uploading" i],[class*="AttachError"]').length) return 'wait';
  const attached = clean(files());
  if (!mail.files.every(name => attached.includes(clean(name)))) return 'wait';
  const send = button(form, /^(отправить( письмо)?|send( message)?)$/i);
  if (!send || success()) return 'wait';
  if (action === 'ready') return 'ready';
  if (action !== 'send') return 'invalid';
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
