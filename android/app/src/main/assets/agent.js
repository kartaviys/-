// Помощники браузерного агента. Внедряются на страницу перед каждым шагом.
window.__ag = (function () {
  const vis = el => {
    const r = el.getBoundingClientRect();
    if (r.width === 0 && r.height === 0) return false;
    const s = getComputedStyle(el);
    return s.visibility !== 'hidden' && s.display !== 'none' && s.opacity !== '0';
  };
  const clean = t => (t || '').replace(/\s+/g, ' ').trim();
  const odsContactContent = () => {
    const headings = [...document.querySelectorAll('section > h2')].filter(
      h => vis(h) && !h.closest('header,footer,aside,nav,.ck-content') && /^(контакты?|contacts?)$/i.test(clean(h.innerText)));
    const content = headings.length === 1 && headings[0].nextElementSibling;
    return content && vis(content) ? content : null;
  };
  const odsRevealButton = content => content && [...content.querySelectorAll('button, [role="button"], a')].find(
    b => vis(b) && /^(показать контакты?|show contacts?)$/i.test(clean(b.innerText)));
  const contactPath = url => url.pathname.replace(/\/$/, '');
  const onOdsVacancy = expected => location.origin === 'https://ods.ai' &&
    /^\/jobs\/[^/]+$/.test(contactPath(location)) && contactPath(location) === contactPath(new URL(expected));
  const telegramInput = () => {
    if (location.origin !== 'https://web.telegram.org') return null;
    const inputs = [...document.querySelectorAll('.chat-input [contenteditable="true"][data-peer-id]')].filter(vis);
    return inputs.length === 1 ? inputs[0] : null;
  };
  const telegramOutgoing = () => {
    const input = telegramInput();
    const chat = input && input.closest('.chat');
    return chat ? [...chat.querySelectorAll('.bubble.is-out, .message.is-out, .Message.own')] : [];
  };
  const HABR_APPLIED = /Вы откликнулись|Вы уже откликнулись|Отклик отправлен|Ваш отклик отправлен|Отклик на вакансию отправлен|Вы отправили отклик|Отозвать отклик/i;
  const labelOf = el => {
    let t = '';
    if (el.id) { const l = document.querySelector('label[for="' + CSS.escape(el.id) + '"]'); if (l) t = l.innerText; }
    if (!t) { const l = el.closest('label'); if (l) t = l.innerText; }
    if (!t) t = el.getAttribute('aria-label') || el.placeholder || el.title || '';
    return clean(t).slice(0, 120);
  };
  const el = id => document.querySelector('[data-ag-id="' + id + '"]');
  const setValue = (e, text) => {
    e.focus();
    if (e.isContentEditable) { e.innerText = text; }
    else {
      const proto = e.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      Object.getOwnPropertyDescriptor(proto, 'value').set.call(e, text);
    }
    e.dispatchEvent(new Event('input', { bubbles: true }));
    e.dispatchEvent(new Event('change', { bubbles: true }));
    e.dispatchEvent(new Event('blur', { bubbles: true }));
  };
  const liHost = url => url.protocol === 'https:' && /^(?:www\.)?linkedin\.com$/i.test(url.hostname);
  const liJobKey = value => {
    const match = (value || '').match(/^(?:urn:li:(?:fsd_)?jobPosting:)?(\d{6,})$/);
    return match ? match[1] : '';
  };
  const liViewId = url => {
    if (!liHost(url)) return '';
    const match = url.pathname.match(/^\/jobs\/view\/(?:[^/]+-)?(\d{6,})\/?$/);
    return match ? match[1] : '';
  };
  const liCurrentId = () => liViewId(location) || (liHost(location) && /^\/jobs\/(?:search|collections|view)\//.test(location.pathname)
    ? new URLSearchParams(location.search).get('currentJobId') || '' : '');
  const liFirst = (root, selector) => [...root.querySelectorAll(selector)].find(vis);
  const liLabel = element => [element.getAttribute('aria-label'), element.innerText, element.value].map(clean).filter(Boolean);
  const liMatches = (element, pattern) => liLabel(element).some(text => pattern.test(text));
  const liAppliedText = /^(?:applied(?: on .+| just now| \d+\s+.+)?|already applied|you applied(?: on .+)?|application submitted|вы (?:уже )?откликнулись(?: на эту вакансию)?|(?:отклик|заявка) отправлен[а]?)\.?$/i;
  const liEasyText = /^(?:easy apply|(?:простая|упрощ[её]нная) подача(?: заявки)?|откликнуться быстро|быстрый отклик)(?:\s+(?:to .+|на .+))?$/i;
  const liExternalText = /^(?:apply(?: on (?:company|external) (?:website|site))?|откликнуться|откликнуться на сайте работодателя|подать заявку)$/i;
  const liSubmitText = /^(?:submit application|send application|отправить (?:отклик|заявку))$/i;
  const liNextText = /^(?:next(?: step)?|continue(?: to (?:the )?next step)?|review(?: (?:your )?application)?|далее|продолжить|проверить|просмотреть(?: заявку| отклик)?|проверка)\.?$/i;
  const liSentText = /^(?:your application was sent(?: to .+)?|your application has been submitted(?: to .+)?|application submitted|application sent|thank you for applying(?: to .+)?|ваш[а] (?:заявка|отклик) отправлен[а]?(?: в .+)?|(?:заявка|отклик) отправлен[а]?)[.!]?$/i;
  const liLoginWall = () => /\/(?:login|authwall|signup|uas|checkpoint)(?:\/|$)/i.test(location.pathname) ||
    !!liFirst(document, 'input[name=session_key], input#username[type=email], form[action*="/login"] input[type=password], nav a[href*="/login"]');
  const liTop = () => liFirst(document, '.job-details-jobs-unified-top-card, .jobs-unified-top-card, .top-card-layout');
  const liHasApplied = root => !![...root.querySelectorAll('span, p, li, time, [role=status], [aria-label], .job-card-container__footer-item, .jobs-s-apply--applied')]
    .find(e => vis(e) && !e.closest('a, h1, h2, h3, h4') && liMatches(e, liAppliedText));
  const liEasyButton = root => root && [...root.querySelectorAll('button, a[role=button]')]
    .find(e => vis(e) && !e.disabled && e.getAttribute('aria-disabled') !== 'true' &&
      (!e.href || e.getAttribute('href') === '#') && liMatches(e, liEasyText));
  const liDialog = () => [...document.querySelectorAll('[role=dialog], .jobs-easy-apply-modal')].find(e =>
    vis(e) && (e.classList.contains('jobs-easy-apply-modal') || e.querySelector('.jobs-easy-apply-content') ||
      (e.querySelector('form') && [...e.querySelectorAll('h1, h2')].some(h => /^(?:apply to |easy apply|отклик в |отклик на )/i.test(clean(h.innerText))))));
  const liLimit = () => [...document.querySelectorAll('[role=alert], [role=dialog], .artdeco-toast-item')]
    .some(e => vis(e) && /(?:reach(?:ed)?|hit).{0,40}(?:daily|easy apply).{0,30}limit|limit.{0,35}(?:easy apply|applications)|достиг.{0,32}лимит.{0,32}(?:отклик|заявк)/i.test(clean(e.innerText)));
  const liSent = () => [...document.querySelectorAll('[role=dialog] h2, [role=dialog] h3, [role=status], .artdeco-toast-item__message, .jobs-easy-apply-modal h2')]
    .some(e => vis(e) && liMatches(e, liSentText));
  const liResults = () => liFirst(document, '.jobs-search-results-list, .scaffold-layout__list, .jobs-search__results-list, .jobs-collection-list') ||
    liFirst(document, 'main');
  const liActiveTop = id => {
    if (!id || id !== liCurrentId()) return null;
    const top = liTop();
    if (!top) return null;
    const job = top.closest('[data-job-id], [data-occludable-job-id]');
    const cardId = job && liJobKey(job.getAttribute('data-job-id') || job.getAttribute('data-occludable-job-id'));
    const titleLink = liFirst(top, 'h1 a[href*="/jobs/view/"], h2 a[href*="/jobs/view/"]');
    const visibleId = cardId || (titleLink && liViewId(titleLink));
    return (visibleId ? visibleId === id : liViewId(location) === id) ? top : null;
  };
  const liForm = job => {
    if (!liActiveTop(job) || liLoginWall()) return null;
    const modal = liDialog();
    const id = modal && liJobKey(modal.getAttribute('data-job-id'));
    return id && id !== job ? null : modal;
  };

  return {
    // Снимок страницы: интерактивные элементы (сначала поля и кнопки, потом ссылки) + видимый текст.
    snapshot(root = document, readValues = true) {
      document.querySelectorAll('[data-ag-id]').forEach(e => e.removeAttribute('data-ag-id'));
      const controls = [], links = [];
      let k = 0;
      const sel = 'button, input, textarea, select, [contenteditable="true"], [role=button], [role=checkbox], [role=radio], ' +
        '[role=option], [role=tab], [role=combobox], summary, a[href], label';
      for (const e of root.querySelectorAll(sel)) {
        const type = (e.type || '').toLowerCase();
        if (type === 'hidden' || type === 'password' || e.autocomplete === 'one-time-code' || e.disabled || (!readValues && (type === 'password' || e.closest('a[href]')))) continue;
        // label берём только если её поле скрыто (кастомные радио/чекбоксы)
        if (e.tagName === 'LABEL') {
          const c = e.control || e.querySelector('input');
          if (!c || vis(c)) continue;
        }
        if (!vis(e) && type !== 'file') continue;
        const id = 'e' + (k++);
        e.setAttribute('data-ag-id', id);
        const item = { id, tag: e.tagName.toLowerCase() };
        if (type) item.type = type;
        const isField = ['INPUT', 'TEXTAREA', 'SELECT'].includes(e.tagName) || e.isContentEditable;
        const text = isField ? labelOf(e) : clean(e.innerText || e.value || e.getAttribute('aria-label') || e.title).slice(0, 90);
        if (text) item.text = text;
        if (e.name) item.name = e.name.slice(0, 40);
        const qa = e.getAttribute('data-qa'); if (qa) item.qa = qa.slice(0, 60);
        if (type === 'checkbox' || type === 'radio') item.checked = e.checked;
        if (e.tagName === 'SELECT') item.options = [...e.options].map(o => clean(o.text)).filter(Boolean).slice(0, 30);
        if (isField && e.tagName !== 'SELECT' && type !== 'checkbox' && type !== 'radio' && (readValues || (e.value || e.innerText))) {
          item.value = readValues ? clean(e.value || e.innerText).slice(0, 60) : '(заполнено)';
        }
        if (e.required) item.required = true;
        if (e.tagName === 'A') { item.href = (e.getAttribute('href') || '').slice(0, 80); links.push(item); } else controls.push(item);
      }
      const elements = controls.slice(0, 110).concat(links.slice(0, 150 - Math.min(110, controls.length)));
      const text = clean(root === document ? (document.body ? document.body.innerText : '') : root.innerText).slice(0, 2500);
      return JSON.stringify({ url: location.href, title: document.title, text, elements, scroll: Math.round(window.scrollY) });
    },
    // В длинной карточке активная форма часто добавляется в конец body.
    // За пределами открытого окна элементы страницы не должны попадать в список действий.
    // Никогда не меняет data-ag-id текущего снимка. Текст и значения остаются на странице.
    progressKey() {
      const scope = [...document.querySelectorAll('[role=dialog],dialog[open],[aria-modal=true]')].filter(vis).pop()
        || document.querySelector('main') || document.body;
      if (!scope) return '';
      const fields = [...scope.querySelectorAll('input:not([type=hidden]):not([type=password]),textarea,select,[contenteditable=true],button,[role=radio],[role=checkbox],h1,h2,[role=alert],[role=status]')]
        .filter(vis).slice(0,180).map(e => [e.name,e.type,e.disabled,e.checked,e.getAttribute('aria-checked'),
          e.autocomplete === 'one-time-code' ? '' : (e.value || e.innerText || '').slice(0,1500)]);
      const key = JSON.stringify([location.origin,location.pathname,scope.getAttribute('role'),fields]);
      let h=0;
      for (let i=0;i<key.length;i++) h=(Math.imul(h,31)+key.charCodeAt(i))|0;
      return String(h);
    },
    sjSnapshot() {
      if (!['form','page'].includes(this.sjStage())) return '{}';
      const dialogs = [...document.querySelectorAll('[role=dialog],dialog[open],[aria-modal=true]')].filter(vis);
      const scope = dialogs.pop() || document;
      const snap = JSON.parse(this.snapshot(scope));
      snap.dialog = scope !== document;
      return JSON.stringify(snap);
    },
    sjTarget(id, dialog) {
      if (!/^e\d+$/.test(id)) return 'missing';
      const node = el(id);
      const top = [...document.querySelectorAll('[role=dialog],dialog[open],[aria-modal=true]')].filter(vis).pop();
      if (!node || !!top !== dialog || (top && !top.contains(node)) || node.disabled ||
          node.getAttribute('aria-disabled') === 'true' || (!vis(node) && node.type !== 'file')) return 'missing';
      if (node.closest('aside,[class*="recommend" i],[data-qa*="similar" i]') ||
          node.matches('input[type=password],input[autocomplete=one-time-code]')) return 'unsafe';
      const title = clean(node.innerText || node.value || node.getAttribute('aria-label'));
      const final = /^(?:отправить(?: отклик| резюме| заявку| анкету)?|подтвердить отклик|submit(?: application)?|send application)$/i.test(title) ||
        (/^(откликнуться|apply|apply now)$/i.test(title) && !!(top || node.form || node.closest('form')));
      return final ? 'submit' : 'ready';
    },
    // Некоторые сайты отдают вместо HTTP 404 обычную HTML-страницу с описанием ошибки.
    sjUnavailable() {
      const root = document.querySelector('main,[role=main]') || document.body;
      if (!root) return false;
      const text = clean(root.innerText).toLowerCase();
      const error = /^(?:(?:ошибка|error)\s*)?(?:404|410)(?:\s*[.:—-]?\s*(?:page not found|страница не найдена|not found|gone))?$|^(?:такой страницы нет|страница (?:не найдена|удалена|не существует)|page not found|вакансия (?:закрыта|удалена|в архиве|не найдена|больше не доступна|больше недоступна)|(?:this )?(?:job|position) (?:is no longer available|has been closed|has expired))[.!]?$/i;
      if ([...root.querySelectorAll('h1,h2,[role=heading],[role=alert]')].some(e =>
          vis(e) && !e.closest('aside,nav,footer,[class*="recommend" i]') && error.test(clean(e.innerText)))) return true;
      if (text.length > 1600 || [...root.querySelectorAll('textarea,input[type=email],input[type=password]')].some(vis)) return false;
      return error.test(text) || /вы зашли на несуществующую страницу[.!]?|такой страницы нет[.!]? (?:вернитесь|вы зашли)|the page you (?:are looking for|requested) (?:could not be found|does not exist)/i.test(text);
    },
    // Одноразовые коды, пароли и формы регистрации остаются в руках пользователя.
    sjStage() {
      if (location.protocol !== 'https:') return 'unsafe';
      if (this.sjUnavailable()) return 'unavailable';
      const modal = [...document.querySelectorAll('[role=dialog], dialog[open], [aria-modal=true]')].filter(vis).pop();
      const root = modal || document.querySelector('main') || document.body;
      if (!root) return 'wait';
      const visible = sel => [...root.querySelectorAll(sel)].filter(vis);
      const heading = visible('h1,h2,legend,[role=heading]').map(el=>clean(el.innerText)).join(' ');
      const gate = /(?:войти|вход(?:\s|$)|авторизаци|зарегистрир|регистраци|создайте? (аккаунт|профиль)|введите код|sign in|sign up|register|create (an? )?account|log in|verification code|подтвердите номер|код из смс)/i;
      const authField = [...document.querySelectorAll('input[type=password],input[autocomplete="one-time-code"],input[autocomplete="current-password"],input[autocomplete="new-password"]')].some(vis);
      const authPath = /\/(login|sign-?in|sign-?up|register|registration|auth|account\/login)(?:[/?#]|$)/i.test(location.pathname);
      if (authField || authPath || gate.test(heading) && (modal || visible('input,form,button').length) ||
          /(?:для отклика|чтобы откликнуться|для продолжения).{0,50}(?:войдите|зарегистрируйтесь)/i.test(clean(root.innerText).slice(0,2000))) return 'auth';
      const receipt = /(?:^|[.!]\s*)(?:ваш[ае]?\s+)?(?:вы (?:уже )?откликнулись|отклик (?:на вакансию )?(?:успешно )?отправлен|резюме (?:успешно )?(?:доставлено|отправлено)|отклик принят|(?:заявка|анкета) (?:успешно )?(?:отправлена|принята)|спасибо за (?:ваш )?отклик|thank you for applying|application (?:was |has been )?(?:successfully )?(?:received|submitted|sent)|already applied)(?:[.! ,]|$)/i;
      const messages = [...document.querySelectorAll('[role=status],[role=alert],h1,h2,h3,[data-qa*="response"],[class*="success" i],button')];
      const unrelated = 'aside,nav,[class*="recommend" i],[data-qa*="similar" i]';
      const confirmed = text => receipt.test(text) && !/отправлен[ао]? (?:не |будет)|не отправлен|ошибка отправки/i.test(text);
      if (messages.some(e=> vis(e) && !e.closest(unrelated) && confirmed(clean(e.innerText))) ||
          (!root.querySelector(unrelated) && clean(root.innerText).length<400 && confirmed(clean(root.innerText)))) return 'sent';
      if (visible('form textarea,input[type=file],[role=dialog] input,input[name*=resume i],input[type=email]').length) return 'form';
      return 'page';
    },
    sjExternal() {
      if (!/(^|\.)superjob\.ru$/i.test(location.hostname) || !['page','form'].includes(this.sjStage()) ||
          !/^\/vakansii\/[^/]+-\d{6,}\.html$/i.test(location.pathname)) return '';
      const root = [...document.querySelectorAll('[role=dialog],dialog[open],[aria-modal=true]')].filter(vis).pop() || document;
      const urls = new Set([...root.querySelectorAll('a[href]')].filter(a => {
        if (!vis(a) || a.closest('nav,aside,[class*="recommend" i],[data-qa*="similar" i]') ||
            a.protocol !== 'https:' || a.username || a.password || /(^|\.)superjob\.ru$/i.test(a.hostname)) return false;
        const label = clean(a.innerText || a.title || a.getAttribute('aria-label'));
        if (/^(?:откликнуться на сайте(?: работодателя| компании)?|перейти на сайт работодателя|продолжить на сайте работодателя)$/i.test(label)) return true;
        return !a.closest('footer,[role=contentinfo],form') && /^(откликнуться|отправить резюме|apply(?: now)?)$/i.test(label);
      }).map(a=>a.href));
      return urls.size === 1 ? [...urls][0] : '';
    },
    // На мобильном SuperJob шапка, основной блок и подвал могут содержать одинаковую кнопку.
    // Каждый раз находим блок с предупреждением и следующую за ним кнопку заново.
    sjGate(activate = false) {
      if (location.protocol !== 'https:' || !/(^|\.)superjob\.ru$/i.test(location.hostname) ||
          !/^\/vakansii\/[^/]+-\d{6,}\.html$/i.test(location.pathname) || !document.body) return 'changed';
      if (!['page','form'].includes(this.sjStage()) ||
          [...document.querySelectorAll('[role=dialog],dialog[open],[aria-modal=true]')].some(vis)) return 'changed';
      const notice = /принимает отклики только от тех соискателей,? которые заполнили анкету на (?:е[её]|сво[её]м|их) сайте/i;
      const normalized = s => clean((s || '').replace(/[\u00ad\u200b]/g,''));
      const excluded = 'nav,[class*="recommend" i],[data-qa*="similar" i]';
      // На телефоне блок с предупреждением и кнопкой может находиться в закреплённом footer.
      // Обычный подвал, навигация и рекомендации не участвуют в выборе кнопки.
      const bars = [...document.querySelectorAll('footer,[role=contentinfo]')].filter(e =>
        vis(e) && !e.closest(excluded) && notice.test(normalized(e.innerText)));
      const root = bars.find(e => ['fixed','sticky'].includes(getComputedStyle(e).position)) || bars[0] || document.body;
      if (!notice.test(normalized(root.innerText))) return 'changed';
      // Ищем наименьший видимый контейнер текста. Учитываем переносы и вложенные span.
      let block = root;
      for (;;) {
        const child = [...block.children].find(e => vis(e) && !e.matches(excluded) && notice.test(normalized(e.innerText)));
        if (!child) break;
        block = child;
      }
      if (block.closest(excluded)) return 'changed';
      const interactive = 'button,a,[role=button],input[type=button],input[type=submit]';
      const label = b => normalized(b.innerText || b.value || b.getAttribute('aria-label') || b.title);
      const apply = /^(?:откликнуться(?: на сайте(?: работодателя| компании)?)?|перейти на сайт работодателя)$/i;
      const busy = b => b.disabled || b.getAttribute('aria-disabled') === 'true' ||
        b.matches('[aria-busy=true],[class*="loading" i]') ||
        [...b.querySelectorAll('[role=progressbar],[aria-busy=true],[class*="spinner" i],[class*="loader" i],[class*="loading" i]')].some(vis) ||
        (!label(b) && b.querySelector('svg'));
      const after = e => !!(block.compareDocumentPosition(e) & Node.DOCUMENT_POSITION_FOLLOWING);
      const candidates = [...root.querySelectorAll(interactive + ',div,span')].filter(e => {
        if (!after(e) || e.closest(excluded) || !vis(e)) return false;
        if (root === document.body && e.closest('footer,[role=contentinfo]')) return false;
        if (!e.matches(interactive)) {
          if (e.closest(interactive) || e.querySelector(interactive) || !apply.test(label(e)) ||
              !(e.onclick || e.hasAttribute('tabindex') || getComputedStyle(e).cursor === 'pointer')) return false;
        }
        return apply.test(label(e)) || (!label(e) && busy(e));
      });
      const b = candidates[0];
      if (!b) return 'pending';
      // Не нажимаем submit даже при наличии объявления о внешней анкете.
      if (b.matches('input[type=submit]') || (b.form && b.type === 'submit') ||
          b.closest('form') && !b.matches('button[type=button],input[type=button],a[href]')) return 'changed';
      const a = b.closest('a[href]');
      if (a && (a.protocol !== 'https:' || a.username || a.password)) return 'unsafe';
      if (busy(b)) return 'busy';
      if (!activate) return 'external';
      if (a) a.target = '_self';
      b.scrollIntoView({block:'center'});
      if (!b.isConnected || busy(b)) return 'pending';
      b.click();
      return 'ok';
    },
    // Повтор допускается только для перехода к внешней анкете, вне формы отправки.
    portalButton(id, retry = false) {
      if (!/^(?:[\w-]+\.)*(?:superjob|geekjob)\.ru$/i.test(location.hostname) ||
          this.sjStage() !== 'page' || [...document.querySelectorAll('[role=dialog],dialog[open],[aria-modal=true]')].some(vis)) return 'changed';
      const b = el(id);
      if (!b || !vis(b) || !b.matches('button,a,[role=button]') ||
          b.closest('aside,nav,footer,[class*="recommend" i]')) return 'changed';
      const spinner = '[role=progressbar],[aria-busy=true],[class*="spinner" i],[class*="loader" i],[class*="loading" i],svg animateTransform';
      if (b.disabled || b.getAttribute('aria-disabled') === 'true' || b.matches(spinner) ||
          [...b.querySelectorAll(spinner)].some(vis) || (!clean(b.innerText) && b.querySelector('svg'))) return 'busy';
      const label = clean(b.innerText || b.getAttribute('aria-label') || b.title);
      if (b.form || b.closest('form') || b.matches('input,[form]') ||
          !/^(откликнуться( на сайте( работодателя| компании)?)?|перейти на сайт работодателя|заполнить анкету на сайте работодателя)$/i.test(label)) return 'changed';
      if (b.matches('a[href]') && (b.protocol !== 'https:' || b.username || b.password)) return 'changed';
      let external = /на сайте? (работодателя|компании)/i.test(label);
      const notice = /принимает отклики только от тех соискателей,? которые заполнили анкету на (?:е[её]|сво[её]м|их) сайте/i;
      for (let node=b; !external && node && node!==document.body; node=node.parentElement) {
        const previous = clean(node.previousElementSibling?.innerText);
        const message = clean(node.innerText);
        external = (previous.length <= 350 && notice.test(previous)) || (message.length <= 700 && notice.test(message));
        if (message.length > 700) break;
      }
      if (!external) return 'changed';
      if (!retry) return 'external';
      return this.click(id, true);
    },
    hhReceipt() {
      if (!/(^|\.)hh\.ru$/i.test(location.hostname)) return false;
      const skip = 'aside,nav,footer,[class*="recommend" i],[data-qa*="similar" i],[data-qa*="serp-item" i],[data-qa="vacancy-description"]';
      const nodes = document.querySelectorAll('[data-qa="vacancy-response-link-view-topic"],[role=status],[role=alert],[role=dialog],h1,h2,h3,button,p,span,div');
      return [...nodes].some(e => !e.closest(skip) &&
        (e.dataset.qa === 'vacancy-response-link-view-topic' ||
          (e.childElementCount < 5 && !e.querySelector(skip) && e.textContent.length < 300 &&
            /^(?:ваш[е]?\s+)?(?:резюме доставлено|отклик (?:успешно )?отправлен|вы (?:уже )?откликнулись)(?:[.! ,]|$)/i.test(clean(e.textContent)) &&
            !/отправлен (?:не |будет)/i.test(e.textContent))) && vis(e));
    },
    hhSnapshot() {
      const dialog = [...document.querySelectorAll('[role=dialog],[aria-modal=true],dialog[open]')].filter(vis).pop();
      const letter = [...document.querySelectorAll('[data-qa=vacancy-response-popup-form-letter-input],[data-qa=vacancy-response-letter-input]')].find(vis);
      return this.snapshot(dialog || letter?.closest('form') || document);
    },
    geekScope() {
      const modal = [...document.querySelectorAll('[role=dialog],[aria-modal=true],dialog[open],.modal,.popup')].filter(vis).pop();
      const root = modal || document.querySelector('main') || document.querySelector('article') || document.body;
      if (!root) return null;
      const forms = [...root.querySelectorAll('form,[data-response-form],.response-form,.apply-form')].filter(f =>
        vis(f) && !f.closest('nav,aside,footer,[class*="recommend" i]') &&
        (/отклик|сопроводительн|резюме|apply|cover letter/i.test(f.innerText + ' ' + (f.getAttribute('action')||'')) ||
         f.querySelector('textarea[name*="letter" i],input[name*=resume i]')));
      return forms.length === 1 ? forms[0] : root;
    },
    geekStage() {
      const stage = this.sjStage();
      if (['auth','unsafe','sent','unavailable','wait'].includes(stage)) return stage;
      const root = this.geekScope();
      if (!root) return 'wait';
      if (/для отклика.{0,40}(войти|авторизоваться|войдите)/i.test(clean(root.innerText))) return 'auth';
      if ([...root.querySelectorAll('p,span,.notice')].some(e => vis(e) &&
          !e.closest('aside,nav,footer,[class*="recommend" i]') &&
          /^(?:вы (?:уже )?откликнулись(?: на (?:эту )?вакансию)?|(?:ваш )?отклик (?:успешно )?(?:отправлен|принят))(?:[.!]|$)/i.test(clean(e.innerText)))) return 'sent';
      return root.matches('form') || [...root.querySelectorAll('textarea,input[type=file],select,[contenteditable=true]')].some(vis) ? 'form' : 'page';
    },
    geekTarget(id, root = this.geekScope(), stage = this.geekStage()) {
      if (!/^e\d+$/.test(id)) return 'missing';
      const node = el(id);
      if (!node || !root?.contains(node) || !['form','page'].includes(stage) || node.disabled ||
          (!vis(node) && node.type !== 'file') || node.getAttribute('aria-disabled') === 'true' ||
          node.closest('nav,aside,footer,[class*="recommend" i],[class*="similar" i],form[role=search]') ||
          node.matches('[type=password],[type=search],[autocomplete=one-time-code]')) return 'missing';
      const label = clean(node.innerText || node.value || node.getAttribute('aria-label'));
      const apply = /^(откликнуться|отклик на вакансию|отправить (отклик|резюме)|apply(?: now)?)(?:\s|$)/i.test(label);
      if ((stage === 'page' || node.closest('a[href]')) && !apply) return 'unsafe';
      if (node.matches('button,[role=button],a,[type=submit]') &&
          (/^(?:отправить|подтвердить отклик|submit|send)(?:\s|$)/i.test(label) || (apply && stage === 'form'))) return 'submit';
      return 'ready';
    },
    geekSnapshot() {
      const root = this.geekScope(), stage = this.geekStage();
      if (!root || !['page','form'].includes(stage)) return '{}';
      const snap = JSON.parse(this.snapshot(root));
      snap.elements = snap.elements.filter(item => ['ready','submit'].includes(this.geekTarget(item.id,root,stage)));
      snap.dialog = !!root.closest('[role=dialog],[aria-modal=true],dialog[open],.modal,.popup');
      return JSON.stringify(snap);
    },
    hhState() {
      const has = selector => [...document.querySelectorAll(selector)].some(vis);
      if (has('input[type=password], input[autocomplete="one-time-code"]')) return 'login';
      if (has('[aria-invalid=true],[data-qa*="error"],[role=alert]')) return 'validation';
      if (has('[data-qa="relocation-warning-confirm"]')) return 'relocation';
      if (has('[data-qa="vacancy-response-submit-popup"]:disabled')) return 'disabled';
      if (has('[data-qa="vacancy-response-popup-form-letter-input"]')) return 'letter';
      if (location.pathname.includes('vacancy_response')) return 'questionnaire';
      if (has('[role=dialog]')) return 'dialog';
      return 'page';
    },
    click(id, sameTab = false) { const e = el(id); if (!e) return 'missing';
      if (sameTab) {
        const a = e.closest('a[href]');
        if (a && a.protocol !== 'https:') return 'unsafe';
        if (a) a.target = '_self';
      }
      e.scrollIntoView({ block: 'center' }); e.click(); return 'ok'; },
    type(id, text) { const e = el(id); if (!e) return 'missing'; e.scrollIntoView({ block: 'center' }); setValue(e, text); return 'ok'; },
    select(id, option) {
      const e = el(id); if (!e) return 'missing';
      const o = [...e.options].find(x => clean(x.text) === clean(option)) || [...e.options].find(x => clean(x.text).includes(clean(option)));
      if (!o) return 'no-option';
      e.value = o.value; e.dispatchEvent(new Event('change', { bubbles: true })); return 'ok';
    },
    scroll(dir) { window.scrollBy(0, dir === 'up' ? -700 : 700); return 'ok'; },

    // Капча / антибот-проверка: '' если нет, иначе 'auto' (проходит сама, напр. Cloudflare) или 'human'
    blocker() {
      const frames = [...document.querySelectorAll('iframe')].map(f => (f.src || '') + ' ' + (f.title || '')).join(' ').toLowerCase();
      const full = (document.body ? document.body.innerText : '').toLowerCase();
      // всплывающее окно капчи (hh — нижняя шторка) часто в конце страницы — смотрим начало и конец текста
      const body = full.length > 8000 ? full.slice(0, 4000) + ' ' + full.slice(-4000) : full;
      const title = (document.title || '').toLowerCase();
      if (/^captcha$|^капча$/i.test(title.trim())) return 'human';
      if (/checking your browser|проверка браузера|just a moment\.\.\.|checking if the site connection is secure/.test(title + ' ' + body.slice(0, 300))) return 'auto';
      const captchaEl = document.querySelector('.g-recaptcha, .h-captcha, .smart-captcha, [class*="captcha" i], [id*="captcha" i], input[name*="captcha" i], .cf-turnstile');
      const captchaFrame = /recaptcha|hcaptcha|smartcaptcha|captcha|turnstile|challenges\.cloudflare/.test(frames);
      const captchaText = /не робот|подтвердите, что вы человек|i'm not a robot|i am not a robot|verify you are human|введите символы с картинки|введите текст с картинки|пройдите капчу|текст с картинки|enter the characters|solve the captcha/.test(body);
      return (captchaEl && vis(captchaEl)) || captchaFrame || captchaText ? 'human' : '';
    },

    // Список резюме в профиле hh: ссылки вида /resume/<hash>
    hhResumes() {
      const out = [], seen = new Set();
      for (const a of document.querySelectorAll('a[href*="/resume/"]')) {
        const m = (a.getAttribute('href') || '').match(/\/resume\/([0-9a-f]{20,})/i);
        if (!m || seen.has(m[1])) continue;
        const t = clean(a.innerText);
        if (t.length < 3) continue;
        seen.add(m[1]);
        out.push({ id: m[1], title: t.slice(0, 120) });
      }
      return JSON.stringify(out);
    },

    // Заполнить пустые поля про зарплату (по подписи/плейсхолдеру/имени поля)
    fillSalary(value) {
      const re = /зарплат|заработн|з\/п|оклад|доход|ожидани|вознагражден|salary|compensation|expected pay|desired pay/i;
      let n = 0;
      for (const e of document.querySelectorAll('input:not([type=hidden]):not([type=radio]):not([type=checkbox]), textarea')) {
        if (!vis(e) || (e.value || '').trim() === String(value)) continue;
        const q = labelOf(e) + ' ' + (e.name || '') + ' ' + (e.id || '');
        if (re.test(q)) { setValue(e, value); n++; }
      }
      return String(n);
    },

    // ---------- Контакты работодателя в вакансии ODS ----------
    odsJobs(more) {
      if (location.origin !== 'https://ods.ai' || contactPath(location) !== '/jobs') return '[]';
      const jobs = new Map();
      for (const a of document.querySelectorAll('a[href*="/jobs/"]')) {
        const path = contactPath(a);
        if (a.origin !== location.origin || !/^\/jobs\/[a-z0-9_-]+$/i.test(path) || path === '/jobs/create') continue;
        const title = a.querySelector('h3, h2, [data-job-title]');
        if (title && vis(title) && clean(title.innerText)) jobs.set(location.origin + path, clean(title.innerText));
      }
      if (more && jobs.size) {
        window.scrollTo(0, document.documentElement.scrollHeight);
        const button = [...document.querySelectorAll('button')].find(b => vis(b) && !b.disabled &&
          /^(показать ещё|показать еще|загрузить ещё|show more|load more)$/i.test(clean(b.innerText)));
        if (button) button.click();
      }
      return JSON.stringify(Array.from(jobs, ([url, title]) => ({url, title})));
    },
    contactsReveal(expected) {
      if (!onOdsVacancy(expected)) return false;
      const button = odsRevealButton(odsContactContent());
      if (!button || button.disabled || button.getAttribute("aria-disabled") === "true") return false;
      button.scrollIntoView({block: "center"});
      button.click();
      return true;
    },
    contacts(expected) {
      const result = state => JSON.stringify({ state });
      if (location.origin === 'https://ods.ai' && contactPath(location) === '/login') return result('login');
      if (!onOdsVacancy(expected) || !document.querySelector('h1')) return result('unavailable');
      const content = odsContactContent();
      if (!content) return result('unavailable');
      if (content.querySelector('[aria-busy="true"], [role="progressbar"]')) return result('loading');
      if ([...content.querySelectorAll('a[href]')].some(a => vis(a) &&
          a.origin === location.origin && contactPath(a) === '/login')) return result('login');
      if (odsRevealButton(content)) return result('hidden');

      const text = content.innerText;
      if (!clean(text) && !content.querySelector('a[href]')) return result('loading');
      const uniq = a => [...new Set(a.map(x => x.trim()).filter(Boolean))];
      const emailPattern = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g;
      const emails = text.match(emailPattern) || [];
      const phones = text.match(/(?:\+7|8)[\s(-]*\d{3}[\s)-]*\d{3}[\s-]*\d{2}[\s-]*\d{2}/g) || [];
      const tg = [], li = [], apply = [];
      const telegramHost = /^(?:www\.)?(?:t\.me|telegram\.me)$/i;
      const addTelegram = handle => {
        if (/^[a-z0-9_]{5,32}$/i.test(handle) && !/^(odsjobs|opendatascience|ods_ai|joinchat|share|addstickers)$/i.test(handle)) {
          tg.push('https://t.me/' + handle.toLowerCase());
        }
      };
      for (const a of content.querySelectorAll('a[href]')) {
        if (!vis(a)) continue;
        const h = a.href || '';
        if (h.startsWith('mailto:')) emails.push(h.slice(7).split('?')[0]);
        else if (h.startsWith('tel:')) phones.push(h.slice(4));
        else if (/^https?:$/.test(a.protocol)) {
          if (telegramHost.test(a.hostname)) addTelegram(contactPath(a).slice(1));
          else if (/(^|\.)linkedin\.com$/i.test(a.hostname) && a.pathname.startsWith('/in/')) li.push(a.origin + contactPath(a));
          else if (!/(^|\.)ods\.ai$/i.test(a.hostname)) apply.push(h);
        }
      }
      // Сайт бывает обычным текстом без тега <a>. Разбираем только блок «Контакты».
      const plain = content.cloneNode(true);
      plain.querySelectorAll('a,script,style,[hidden]').forEach(a => a.replaceWith(' '));
      plain.querySelectorAll('br,p,div,li').forEach(el => el.prepend(' '));
      const urls = (plain.textContent || '').match(/(?:https?:\/\/|www\.)[^\s<>"«»]+/gi) || [];
      for (const value of urls) {
        try {
          const u = new URL(value.replace(/[.,;:!?)]*$/, '').replace(/^www\./i, 'https://www.'));
          if (u.username || u.password || /(^|\.)ods\.ai$/i.test(u.hostname) || telegramHost.test(u.hostname)) continue;
          if (/(^|\.)linkedin\.com$/i.test(u.hostname) && u.pathname.startsWith('/in/')) li.push(u.origin + contactPath(u));
          else apply.push(u.href);
        } catch (_) {}
      }
      const withoutEmails = text.replace(emailPattern, '');
      const telegramMention = /(?:^|[\s(,:"«])@([a-z0-9_]{5,32})\b/gi;
      const telegramLink = /(?:^|[\s(,:"«])(?:https?:\/\/)?(?:t\.me|telegram\.me)\/([a-z0-9_]{5,32})\/?(?=$|[\s?#!.,;:)}\]»])/gi;
      for (const pattern of [telegramMention, telegramLink]) {
        let match;
        while ((match = pattern.exec(withoutEmails)) !== null) addTelegram(match[1]);
      }
      return JSON.stringify({
        state: 'ready', title: clean(document.querySelector('h1').innerText),
        details: [...document.querySelectorAll('.ck-content')].filter(e => !content.contains(e) &&
          !e.closest('aside, header, footer, nav')).map(e => e.innerText).join('\n').slice(0, 12000),
        company: clean(document.querySelector('[itemprop="hiringOrganization"]')?.innerText),
        emails: uniq(emails).slice(0, 5), telegrams: uniq(tg).slice(0, 5),
        phones: uniq(phones).slice(0, 3), linkedin: uniq(li).slice(0, 3), apply: uniq(apply).slice(0, 3),
      });
    },

    // ---------- Общий агент сайтов ----------
    // Ссылки на вакансии по шаблону (регулярное выражение по полному адресу)
    // Read just the vacancy. Page navigation, related jobs and profile widgets are not job descriptions.
    siteJob(site, pattern, expected) {
      const re = new RegExp(pattern, 'i');
      const matches = href => (String(href).match(re) || [])[1] === expected;
      if (!matches(location.href)) return '{}';
      const text = selector => clean(document.querySelector(selector)?.innerText || '');
      const info = (title, company, description) => JSON.stringify({
        title: clean(title).slice(0, 150), company: clean(company).slice(0, 180),
        description: clean(description).slice(0, 9000)
      });
      if (site === 'eurotechjobs') {
        const block = document.querySelector('.jobDisplay');
        if (!block) return '{}';
        const headings = block.querySelectorAll('h2');
        return info(text('h1') || headings[0]?.innerText, headings[1]?.innerText, block.innerText);
      }
      const jobs = [];
      for (const el of document.querySelectorAll('script[type="application/ld+json"]')) {
        let obj;
        try { obj = JSON.parse(el.textContent); } catch (_) { continue; }
        for (const item of (Array.isArray(obj) ? obj : Array.isArray(obj?.['@graph']) ? obj['@graph'] : [obj])) {
          if (item?.['@type'] === 'JobPosting' && (!item.url || matches(item.url))) jobs.push(item);
        }
      }
      if (jobs.length > 1) return '{}';
      if (jobs.length === 1) {
        const j = jobs[0];
        const template = document.createElement('template');
        template.innerHTML = String(j.description || '').replace(/<\/?(?:p|div|br|li|h[1-6])\b[^>]*>/gi, ' ');
        return info(j.title, j.hiringOrganization?.name, template.content.textContent);
      }
      if (site === 'superjob') {
        const root = document.querySelector('[itemprop=description],[data-qa="vacancy-description"]') ||
          document.querySelector('main,article') || document.body;
        const copy = root.cloneNode(true);
        copy.querySelectorAll('script,style,header,footer,nav,aside,[class*="recommend" i],[data-qa*="similar" i]').forEach(e=>e.remove());
        copy.querySelectorAll('p,div,br,li,h1,h2').forEach(e=>e.append(' '));
        return info(text('h1') || text('[itemprop=title]'), text('[itemprop=hiringOrganization]'), copy.textContent);
      }
      if (site === 'foundit_ae') return info(text('#jdPageTitle'), text('#jgPageCompany'), text('#descriptionContent'));
      if (site.startsWith('indeed_')) return info(text('h1'), text('[data-testid="inlineHeader-companyName"]'),
        text('#jobDescriptionText, .simple-job-description-html'));
      return '{}';
    },
    searchTooLong() {
      const error = /^(?:error\s+)?414\s+(?:request[- ](?:uri|url|target)|uri)\s+too\s+(?:large|long)(?:\s|$)/i;
      return [document.title, ...[...document.querySelectorAll('h1,[role=heading]')].filter(vis).map(e=>e.innerText)]
        .some(text=>error.test(clean(text)));
    },
    siteLinks(pattern) {
      const re = new RegExp(pattern, 'i');
      const out = [], seen = new Set();
      for (const a of document.querySelectorAll('a[href]')) {
        const href = a.href || '';
        const m = href.match(re);
        if (!m) continue;
        const key = m[1] || m[0];
        const title = clean(a.querySelector('.posting-title__position')?.innerText ||
          a.innerText || a.getAttribute('aria-label') || a.title).slice(0, 150);
        if (seen.has(key)) {
          // у той же вакансии может быть ссылка с текстом — дополним пустое название
          const ex = out.find(o => o.key === key);
          if (ex && !ex.title) ex.title = title;
          continue;
        }
        seen.add(key);
        const card = a.closest('li, article, [class*="card" i], [class*="vacanc" i], [class*="job" i]');
        let ct = card ? card.innerText.slice(0, 1500) : '';
        if (/(^|\.)superjob\.ru$/i.test(location.hostname)) {
          // .vacancies-list может оборачивать всю выдачу. Соседний отклик не относится к этой ссылке.
          ct = '';
          for (let node=a; node && node!==document.body && !node.matches('main,[role=main]'); node=node.parentElement) {
            const others = [...node.querySelectorAll('a[href]')].some(link => {
              const other = link.href.match(re);
              return other && other[1] !== key;
            });
            if (others) break;
            if ([...node.querySelectorAll('button,span,[role=status],[data-qa*="response"],div,p,a')].some(
              el=>vis(el) && /^(?:вы (?:уже )?откликнулись|отклик отправлен)[.!]?$/i.test(clean(el.innerText)))) {
              ct = 'Вы откликнулись';
              break;
            }
            if (node.matches('article,li,[role=listitem]')) break;
          }
        }
        out.push({ key, id: m[1] || '', url: href.split('#')[0], title,
          applied: /Вы откликнулись|Отклик отправлен|^\s*Applied\s*$|Application sent|Already applied|You applied\b/im.test(ct) });
      }
      for (const o of out) if (!o.title) { o.title = ''; }
      return JSON.stringify(out);
    },
    // Все ссылки страницы (для случая, когда шаблон не сработал — выберет нейросеть)
    allLinks() {
      const out = [], seen = new Set();
      for (const a of document.querySelectorAll('a[href]')) {
        const href = (a.href || '').split('#')[0];
        const t = clean(a.innerText || a.getAttribute('aria-label')).slice(0, 100);
        if (!/^https?:/.test(href) || t.length < 4 || seen.has(href)) continue;
        seen.add(href);
        out.push({ url: href, title: t });
        if (out.length >= 160) break;
      }
      return JSON.stringify(out);
    },
    pageApplied() {
      const t = clean(document.body ? document.body.innerText : '').slice(0, 8000);
      return /Вы откликнулись|Вы уже откликнулись|Отклик отправлен|You applied|Applied on|Application (?:has been |was )?(?:successfully )?(?:submitted|sent)|Thank you for applying|already applied|Ya te postulaste|Candidatura enviada/i.test(t) ? 'true' : 'false';
    },

    // ---------- Хабр Карьера ----------
    habrLoggedIn() {
      const login = [...document.querySelectorAll('a, button')].find(x => vis(x) &&
        /^(войти|вход|sign in|log in)$/i.test(clean(x.innerText)) );
      const signIn = document.querySelector('a[href*="sign_in"], a[href*="account.habr.com/login"], a[href*="/users/auth"]');
      return (login || (signIn && vis(signIn))) ? 'false' : 'true';
    },
    // Отклик уже есть: текст на странице или кнопка/ссылка «Ваш отклик», «Отозвать», ссылка на /responses
    habrApplied() {
      const body = clean(document.body ? document.body.innerText : '').slice(0, 8000);
      if (HABR_APPLIED.test(body)) return 'true';
      const el = [...document.querySelectorAll('a, button')].find(x => vis(x) &&
        (/^(ваш отклик|мой отклик|отклик отправлен|вы откликнулись|посмотреть отклик|отозвать( отклик)?)$/i.test(clean(x.innerText)) ||
         /\/responses\/|\/conversations\//.test(x.getAttribute('href') || '') && /отклик/i.test(clean(x.innerText))));
      return el ? 'true' : 'false';
    },
    // 'ok' — нажали «Откликнуться»; 'external' — отклик на сайте компании; 'applied' — уже откликались; 'missing'
    habrRespond() {
      const body = clean(document.body ? document.body.innerText : '').slice(0, 8000);
      if (this.habrApplied() === 'true') return 'applied';
      const btns = [...document.querySelectorAll('button, a')].filter(x => vis(x) && /откликнуться/i.test(clean(x.innerText)));
      if (btns.length === 0) return 'missing';
      const ext = btns.find(x => /на сайте|сайте компании/i.test(clean(x.innerText)) || (x.tagName === 'A' && /^https?:/.test(x.getAttribute('href') || '') && !/habr\.com/.test(x.getAttribute('href') || '')));
      const own = btns.find(x => x !== ext);
      if (!own) return 'external';
      own.scrollIntoView({ block: 'center' }); own.click(); return 'ok';
    },

    // ---------- Telegram Web (web.telegram.org/k) — сообщения HR из ODS ----------
    tgPeer() {
      const input = telegramInput();
      return input && input.getAttribute('data-peer-id') || '';
    },
    tgPeerFor(handle) {
      const hash = location.hash.toLowerCase();
      const username = '@' + handle.toLowerCase();
      return hash === '#' + username || hash === '#/im?p=' + username ? this.tgPeer() : '';
    },
    // 'login' — нужен вход; 'chat' — чат открыт, есть поле ввода; 'blocked' — писать нельзя; 'loading'
    tgState() {
      const t = clean(document.body ? document.body.innerText : '').slice(0, 3000);
      if (document.querySelector('#auth-pages, .page-sign, .page-signQR, .page-signImport') &&
          [...document.querySelectorAll('#auth-pages, .page-sign, .page-signQR')].some(vis)) return 'login';
      if (/log in to telegram|вход в telegram|войти в telegram|scan.*qr|отсканируйте/i.test(t) && !document.querySelector('.chat-input')) return 'login';
      const input = [...document.querySelectorAll('.chat-input .input-message-input[contenteditable="true"], .input-message-input[contenteditable="true"]')].find(vis);
      if (input) return 'chat';
      const notices = [...document.querySelectorAll('.toast, .chat-input')].filter(vis).map(x => clean(x.innerText)).join(' ');
      if (/no username found|username not found|user doesn.t exist|имя пользователя не найдено|пользователь не найден|пользователь не существует|не можете отправлять сообщения|can.t send messages/i.test(notices)) return 'blocked';
      return 'loading';
    },
    _tgInsert(el, text) {
      el.focus();
      const lines = text.split('\n');
      lines.forEach((line, i) => {
        if (i > 0) document.execCommand('insertLineBreak') || document.execCommand('insertParagraph');
        if (line) document.execCommand('insertText', false, line);
      });
      if (!clean(el.innerText)) { el.innerText = text; el.dispatchEvent(new Event('input', { bubbles: true })); }
    },
    // Ввод и проверка разделены. Проверку повторяем после полной перезагрузки чата.
    tgDraft(text, peer, write) {
      const input = telegramInput();
      if (!input || this.tgPeer() !== peer || !clean(text)) return 'missing';
      const read = () => clean(input.innerText.replace(/[\u200b\ufeff]/g, ''));
      if (read() === clean(text)) return 'match';
      if (read()) return 'occupied';
      if (!write) return 'empty';
      this._tgInsert(input, text);
      input.blur();
      return read() === clean(text) ? 'typed' : 'incomplete';
    },
    // Скрепка → «Документ/Файл» (откроется выбор файла — приложение подставит резюме)
    tgAttach() {
      const btn = [...document.querySelectorAll('.attach-file, button.btn-icon.attach-file, .chat-input [class*="attach"]')].find(vis);
      if (!btn) return 'missing';
      btn.click();
      return 'ok';
    },
    tgPickDocument() {
      const items = [...document.querySelectorAll('.btn-menu-item, .MenuItem, [role="menuitem"]')].filter(vis);
      const doc = items.find(x => /document|file|документ|файл/i.test(clean(x.innerText)));
      if (!doc) return 'missing';
      doc.click();
      return 'ok';
    },
    // Окно отправки файлов: подпись + «Отправить»
    tgPopupReady() {
      const pop = [...document.querySelectorAll('.popup-new-media, .popup-send-photo, .popup')].find(vis);
      return pop && pop.querySelector('.input-message-input, [contenteditable="true"]') ? 'true' : 'false';
    },
    tgPopupSend(text, peer) {
      if (this.tgPeer() !== peer) return 'missing';
      const pop = [...document.querySelectorAll('.popup-new-media, .popup-send-photo, .popup')].find(vis);
      if (!pop) return 'missing';
      const cap = [...pop.querySelectorAll('.input-message-input[contenteditable="true"], [contenteditable="true"]')].find(vis);
      if (!cap || clean(cap.innerText)) return 'missing';
      if (text) this._tgInsert(cap, text);
      const send = [...pop.querySelectorAll('button')].find(b => vis(b) && /send|отправить/i.test(clean(b.innerText))) || pop.querySelector('.btn-primary');
      if (!send) return 'nosend';
      setTimeout(() => { if (this.tgPeer() === peer && vis(pop)) send.click(); }, 400);
      return 'ok';
    },
    // Просто текст в чат и «Отправить»
    tgSendText(text, peer) {
      const input = telegramInput();
      if (!input || this.tgPeer() !== peer || clean(input.innerText)) return 'missing';
      const chat = input.closest('.chat');
      if (!chat) return 'missing';
      this._tgInsert(input, text);
      setTimeout(() => {
        if (this.tgPeer() !== peer) return;
        const send = [...chat.querySelectorAll('.btn-send, button.send, .chat-input button[class*="send"]')].find(vis);
        if (send) send.click();
        else input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
      }, 400);
      return 'ok';
    },
    // Последние исходящие сообщения содержат marker (ссылку на вакансию)?
    tgSent(marker, peer) {
      if (this.tgPeer() !== peer) return 'false';
      return telegramOutgoing().slice(-6).some(b =>
        !b.classList.contains('is-outgoing') && !b.classList.contains('is-error') &&
        ((b.innerText || '').includes(marker) || [...b.querySelectorAll('a[href]')].some(a => a.href === marker))) ? 'true' : 'false';
    },
    tgWasMessaged() {
      const odsJob = /https?:\/\/(?:www\.)?ods\.ai\/jobs\/[a-z0-9-]+/i;
      return telegramOutgoing().some(b => !b.classList.contains('is-error') &&
        (odsJob.test(b.innerText || '') || [...b.querySelectorAll('a[href]')].some(a => odsJob.test(a.href)))) ? 'true' : 'false';
    },

    // ---------- LinkedIn ----------
    liSession() {
      if (!liHost(location)) return 'unavailable';
      if (liLoginWall()) return 'login';
      return liFirst(document, '#global-nav, .global-nav, nav[aria-label="Primary Navigation"]') ? 'signed-in' : 'unavailable';
    },
    liLinks() {
      const root = liResults();
      if (!root || !liHost(location) || liLoginWall()) return '[]';
      const items = new Map();
      const add = (id, title, card) => {
        const text = clean(title);
        if (!id || text.length < 3) return;
        const applied = liHasApplied(card);
        const previous = items.get(id);
        if (!previous) items.set(id, { id, title: text.slice(0, 150), applied });
        else if (applied) previous.applied = true;
      };
      for (const a of root.querySelectorAll('a[href*="/jobs/view/"]')) {
        if (!vis(a)) continue;
        const card = a.closest('li, .job-card-container, [data-job-id], [data-occludable-job-id]') || a;
        add(liViewId(a), a.getAttribute('aria-label') || a.innerText, card);
      }
      for (const c of root.querySelectorAll('[data-job-id], [data-occludable-job-id]')) {
        const id = liJobKey(c.getAttribute('data-job-id') || c.getAttribute('data-occludable-job-id'));
        const t = liFirst(c, 'a[href*="/jobs/view/"], a[href*="currentJobId="], .job-card-list__title, strong, h3');
        add(id, t ? (t.getAttribute('aria-label') || t.innerText) : '', c);
      }
      return JSON.stringify([...items.values()]);
    },
    liScrollResults() {
      const root = liResults();
      if (!root) return 'missing';
      const panel = [root, ...root.querySelectorAll('.jobs-search-results-list, [class*="scroll-pane"]')]
        .find(e => vis(e) && e.scrollHeight > e.clientHeight + 10 && /auto|scroll/.test(getComputedStyle(e).overflowY));
      if (panel) panel.scrollTop += Math.max(400, panel.clientHeight - 50);
      else window.scrollBy(0, 700);
      return 'ok';
    },
    liJob(id) {
      const top = liActiveTop(id);
      if (!top || liLoginWall()) return JSON.stringify({ state: 'unavailable' });
      const company = liFirst(top, '.job-details-jobs-unified-top-card__company-name, .jobs-unified-top-card__company-name, .topcard__org-name-link');
      const title = liFirst(top, 'h1, h2');
      const content = liFirst(document, '#job-details, .jobs-description__content, .description__text');
      let state = 'unavailable';
      if (liHasApplied(top)) state = 'applied';
      else if (liEasyButton(top)) {
        if (title && content && clean(content.innerText)) state = 'easy';
      } else if ([...top.querySelectorAll('button, a[href]')].some(e => vis(e) && liMatches(e, liExternalText))) {
        state = 'external';
      }
      return JSON.stringify({ state, title: clean(title && title.innerText), company: clean(company && company.innerText),
        description: content ? content.innerText.trim().slice(0, 16000) : '' });
    },
    liEasyApply(id = liCurrentId()) {
      const top = liActiveTop(id);
      const b = top && !liHasApplied(top) && !liLoginWall() && !liLimit() && liEasyButton(top);
      if (!b) return 'missing';
      b.scrollIntoView({ block: 'center' }); b.click(); return 'ok';
    },
    liApplied(id = liCurrentId()) {
      const top = liActiveTop(id);
      return top && (liHasApplied(top) || liSent()) ? 'true' : 'false';
    },
    liApplyState(id) {
      if (liLoginWall() || id !== liCurrentId()) return 'missing';
      if (this.liApplied(id) === 'true') return 'sent';
      if (liLimit()) return 'limit';
      return liForm(id) ? 'form' : 'missing';
    },
    liSnapshot(id) {
      const modal = liForm(id);
      return modal ? this.snapshot(modal, false) : '{}';
    },
    liFormAction(job, id, action, value) {
      const modal = !liLimit() && liForm(job);
      if (!modal) return 'missing';
      if (action === 'scroll') {
        const area = [modal, ...modal.querySelectorAll('.jobs-easy-apply-content, .artdeco-modal__content')]
          .find(e => e.scrollHeight > e.clientHeight + 10 && /auto|scroll/.test(getComputedStyle(e).overflowY)) || modal;
        area.scrollTop += value === 'up' ? -550 : 550;
        return 'ok';
      }
      const e = el(id);
      if (!e || !modal.contains(e) || e.disabled || e.getAttribute('aria-disabled') === 'true' || e.closest('a[href]') ||
          (!vis(e) && e.type !== 'file')) return 'missing';
      const button = e.matches('button, input[type=submit], [role=button]');
      if (button && liMatches(e, liSubmitText)) {
        if (action === 'click') return 'submit';
        if (action === 'submit') return this.click(id);
      }
      if (action === 'click') {
        if (e.matches('input[type=file]')) {
          const field = e.closest('.jobs-document-upload, fieldset');
          const label = labelOf(e) || clean(field && field.innerText);
          if (!/r[eé]sum[eé]|\bcv\b|резюме/i.test(label) || /cover letter|сопроводител/i.test(label)) return 'manual';
          return this.click(id);
        }
        if ((button && liMatches(e, liNextText)) ||
            (e.matches('input[type=radio], [role=radio], [role=option], [role=combobox]')) ||
            (e.matches('label') && e.control && modal.contains(e.control) && e.control.type === 'radio')) return this.click(id);
        return 'manual';
      }
      if (action === 'type' && e.matches('textarea, input:not([type]), input[type=text], input[type=number], input[type=email], input[type=tel], input[type=url], [contenteditable=true]')) {
        return this.type(id, value);
      }
      if (action === 'select' && e.matches('select')) return this.select(id, value);
      return 'manual';
    },

    // ---------- hh.ru ----------
    has(sel) { return !!document.querySelector(sel); },
    clickSel(sel) {
      const e = [...document.querySelectorAll(sel)].find(vis) || document.querySelector(sel);
      if (!e) return 'missing'; e.scrollIntoView({ block: 'center' }); e.click(); return 'ok';
    },
    fillSel(sel, text) { const e = document.querySelector(sel); if (!e) return 'missing'; setValue(e, text); return 'ok'; },
    textOf(sel) { const e = document.querySelector(sel); return e ? clean(e.innerText) : ''; },
    bodyText() { return clean(document.body ? document.body.innerText : '').slice(0, 9000); },
    hhLinks() {
      const out = [], seen = new Set();
      const anchors = document.querySelectorAll('a[data-qa*="serp-item__title"], a[href*="/vacancy/"]');
      for (const a of anchors) {
        const m = (a.getAttribute('href') || '').match(/\/vacancy\/(\d+)/);
        if (!m || seen.has(m[1])) continue;
        const t = clean(a.innerText);
        if (t.length < 3) continue;
        seen.add(m[1]);
        // Карточка вакансии в выдаче: если на ней отметка об отклике — помечаем, открывать не будем
        const up = a.parentElement;
        const card = (up && up.closest('[data-qa^="vacancy-serp__vacancy"], [class*="vacancy-card"], [class*="serp-item_"], article')) ||
          (up && up.parentElement && up.parentElement.parentElement);
        const ct = card ? clean(card.innerText) : '';
        const applied = /Вы откликнулись|Отклик отправлен|Резюме доставлено/i.test(ct) && ct.length < 3000;
        out.push({ id: m[1], title: t.slice(0, 150), applied });
      }
      return JSON.stringify(out);
    },
    // Выбор резюме в окне отклика: радиокнопка, рядом с которой название резюме
    pickResume(title) {
      const radios = [...document.querySelectorAll('input[type=radio]')];
      if (radios.length === 0) return 'none';
      const want = clean(title).toLowerCase();
      const textOf = r => { const box = r.closest('label') || r.parentElement; return clean(box ? box.innerText : '').toLowerCase(); };
      // Сначала точное совпадение названия, потом «содержит» (иначе RU-резюме спутается с «… (EN)»)
      let best = want ? radios.find(r => textOf(r) === want) || null : null;
      if (!best && want) {
        const hits = radios.filter(r => textOf(r).includes(want)).sort((a, b) => textOf(a).length - textOf(b).length);
        best = hits[0] || null;
      }
      if (!best) return 'not-found';
      if (!best.checked) (best.closest('label') || best).click();
      return 'ok';
    },
  };
})();
'ready';
