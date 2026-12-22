// node android/tests/ods-browser.cjs [ods-list.html ods-job.html] — only local pages, no network.
const fs = require('node:fs'), path = require('node:path'), assert = require('node:assert/strict');
const {chromium} = require('playwright');
const asset = name => fs.readFileSync(path.join(__dirname, '../app/src/main/assets', name), 'utf8');
const agent = asset('agent.js'), mail = asset('yandex-mail.js');
(async () => {
  const browser = await chromium.launch({executablePath: process.env.CHROMIUM || '/usr/bin/chromium', args: ['--no-sandbox']});
  try {
    const p = await browser.newPage({ viewport: { width:390, height:780 } });
    let html;
    await p.route('**/*', r => r.request().isNavigationRequest() ?
      r.fulfill({status:200, contentType:'text/html; charset=utf-8',body:html}) : r.abort());
    const open = async (url, fixture) => {
      html = fixture.replace(/<script\b[^>]*>[\s\S]*?<\/script>/gi,'');
      await p.goto(url);
      await p.evaluate(agent);
    };
    const ods = 'https://ods.ai/jobs', job = ods+'/12', list = () => p.evaluate(() => JSON.parse(__ag.odsJobs(false)));
    const contacts = u => p.evaluate(url => JSON.parse(__ag.contacts(url)), u);
    if (process.argv[2]) {
      await open(ods, fs.readFileSync(process.argv[2], 'utf8'));
      const jobs = await list();
      console.log('ODS public listing:', jobs.length, jobs[0]);
      assert.ok(jobs.length > 0 && jobs.every(x => x.title && !x.url.endsWith('/create')));
      await open(jobs[0].url, fs.readFileSync(process.argv[3], 'utf8'));
      assert.equal((await contacts(jobs[0].url)).state, 'login');
    }
    await open(ods, '<a href="/jobs/12?ref=home"><h3>ML Engineer</h3></a><a href="/jobs/create"><h2>Post</h2></a><a href="https://fake.test/jobs/34"><h3>Other</h3></a>');
    assert.deepEqual(await list(), [{url:job,title:'ML Engineer'}]);
    for (const label of ['Показать контакт','Показать контакты','Show contact','Show contacts']) {
      await open(job,'<h1>ML</h1><header>@profile</header><div class="ck-content">Описание @wrong</div><section><h2>Контакты</h2><div id="details"><button>'+label+'</button></div><div>author@test.example @other</div></section><footer>support@test.example</footer>');
      assert.equal((await contacts(ods+'/34')).state,'unavailable');
      assert.equal((await contacts(job)).state,'hidden');
      await p.evaluate(() => document.querySelector('button').onclick = () => {
        details.innerHTML='<a href="https://t.me/Example_HR">TG</a> <a href="mailto:hr@example.org">HR</a>';
      });
      assert.equal(await p.evaluate(url=>__ag.contactsReveal(url),job),true);
      const result=await contacts(job);
      assert.deepEqual(result.telegrams,['https://t.me/example_hr']);
      assert.deepEqual(result.emails,['hr@example.org']);
      assert.equal(result.details,'Описание @wrong');
    }
    await open(job,'<h1>ML</h1><header>@selfhandle</header>');
    assert.equal((await contacts(job)).state,'unavailable');
    await open('https://web.telegram.org/k/#@testhr','<div class="chat"><div class="bubble is-out">https://ods.ai/jobs/99</div><div class="chat-input"><div contenteditable="true" data-peer-id="911"> </div></div></div>');
    assert.equal(await p.evaluate(()=>__ag.tgPeerFor('testhr')),'911');
    assert.equal(await p.evaluate(()=>__ag.tgPeerFor('wrong')),'');
    assert.equal(await p.evaluate(()=>__ag.tgWasMessaged()),'true');
    const chat = '<div class="chat"><div class="chat-input"><div contenteditable="true" data-peer-id="911" style="min-height:20px"></div><button class="btn-send">Send</button></div></div>';
    const draft = (write=false, peer='911') => p.evaluate(({peer,job,write})=>__ag.tgDraft('Hello!\n\n'+job,peer,write), {peer,job,write});
    const chatUrl = 'https://web.telegram.org/k/#@testhr';
    await open('about:blank','');
    await open(chatUrl, chat);
    await p.evaluate(() => {
      document.querySelector('button').onclick = () => { throw Error('must never click Send') };
      window.sendClicks = 0;
      document.addEventListener('click', () => window.sendClicks++);
    });
    assert.equal(await draft(true,'912'),'missing');
    assert.equal(await draft(),'empty');
    assert.equal(await draft(true),'typed');
    assert.equal(await p.evaluate(()=>window.sendClicks),0);
    await open('about:blank','');
    await open(chatUrl,chat);
    assert.equal(await draft(),'empty'); // не восстановился после выхода
    await p.evaluate(()=>document.querySelector('[contenteditable]').innerText='Personal draft');
    assert.equal(await draft(true),'occupied');
    assert.equal(await p.evaluate(()=>document.querySelector('[contenteditable]').innerText),'Personal draft');
    await p.evaluate(job=>document.querySelector('[contenteditable]').innerText='Hello!\n\n'+job, job);
    assert.equal(await draft(),'match');
    assert.equal(await draft(false,'912'),'missing');
    const message = {to:'hr@example.org',subject:'ML',text:'Hello!\n\n'+job,files:['CV EN.pdf','резюме RU.pdf']};
    const step = action => p.evaluate('('+mail+')("'+action+'",'+JSON.stringify(message)+')');
    const form = '<div class="ComposePopup"><div class="composeYabbles"><input class="composeYabbles__input"></div><input name="subject"><div class="composeWysiwyg" contenteditable="true" style="min-height:30px"></div><input type="file" multiple><div class="Attachments"></div><button>Отправить</button></div>';
    for (const [html, suffix] of [
      ['<div>--</div><div class="mail-Signature">Моя подпись</div>', 'Моя подпись'],
      ['<div data-signature-id="7">Моя подпись</div>', 'Моя подпись'],
      ['--<br>Отправлено из Яндекс Почты для Android', 'Яндекс Почты'],
      ['Sent from Yandex.Mail', 'Yandex.Mail']
    ]) {
      await open('https://mail.yandex.ru/', form);
      await p.locator('.composeWysiwyg').evaluate((el,v)=>el.innerHTML=v,html);
      assert.equal(await step('address'),'entered');
      assert.equal(await step('subject'),'entered');
      assert.equal(await step('body'),'filled');
      assert.equal(await step('check'),'ready');
      assert.ok((await p.locator('.composeWysiwyg').innerText()).includes(suffix));
      assert.equal(await step('body'),'draft');
    }
    await open('https://mail.yandex.ru/', form.replace(/<div class="composeWysiwyg".*?<\/div>/,
        '<textarea name="body">Отправлено из Яндекс.Почты</textarea>'));
    for (const action of ['address','subject','body','check']) {
      assert.equal(await step(action), ({body:'filled',check:'ready'})[action] || 'entered');
    }
    assert.ok((await p.locator('textarea').inputValue()).endsWith('Отправлено из Яндекс.Почты'));
    for (const html of ['Личное письмо<div data-signature-id="7">Подпись</div>',
      'Личное письмо<br>Отправлено из Яндекс Почты', 'С уважением, пользователь', '--<br>Личное письмо']) {
      await open('https://mail.yandex.ru/',form);
      await p.locator('.composeWysiwyg').evaluate((el,v)=>el.innerHTML=v,html);
      assert.equal(await step('address'),'draft');
      assert.equal(await p.locator('.composeWysiwyg').innerHTML(),html);
    }
    const yandex='https://mail.yandex.ru/';
    const emptyEditor='<div class="ComposeReact"><div class="composeYabbles">'+
      '<div aria-label="Кому" contenteditable="true"><span class="Placeholder">Кому</span></div></div>'+
      '<div class="ComposeSubject"><input name="subject" placeholder="Тема"><input aria-hidden="true" name="subject"></div>'+
      '<div class="ComposeEditor"><div contenteditable="true"><span contenteditable="false" class="placeholder">Напишите письмо…</span><br></div></div>'+
      '<button>Отправить</button><div role="status">Черновик сохранён</div></div>';
    await open(yandex,emptyEditor);
    assert.equal(await step('inbox'),'draft');
    assert.equal(await step('inspect'),'empty');
    assert.equal(await step('address'),'entered');
    assert.equal(await step('subject'),'entered');
    assert.equal(await step('body'),'filled');
    assert.equal(await step('check'),'ready');
    assert.equal(await step('saveDraft'),'saved');
    assert.equal(await step('verifyDraft'),'verified-text');
    for (const [extra,state] of [
      ['<input name="bcc" type="hidden" value="other@example.org">','recipient-present'],
      ['<span class="Yabble">Other HR</span>','recipient-present'],
      ['<div class="Attachments">test.docx</div>','files-present']
    ]) {
      await open(yandex,form.replace('<button>',extra+'<button>'));
      assert.equal(await step('inspect'),state);
      assert.equal(await step('address'),'draft');
      assert.equal(await p.locator('.composeYabbles__input').inputValue(),'');
    }
    await open(yandex,form+form);
    assert.equal(await step('inspect'),'multiple');
    assert.equal(await step('address'),'multiple');
    for (const contents of ['Напишите письмо…','<span class="placeholder">Напишите письмо…</span>Моя запись',
      '<img alt="Фото">','<blockquote>Цитата</blockquote>']) {
      await open(yandex,form);
      await p.locator('.composeWysiwyg').evaluate((el,v)=>el.innerHTML=v,contents);
      assert.equal(await step('inspect'),'body-present');
      assert.equal(await step('address'),'draft');
      assert.equal(await p.locator('.composeWysiwyg').innerHTML(),contents);
    }
    await open('about:blank','');
    await open(yandex+'#drafts','<main><div role="listitem">other@example.org (Без темы)</div></main>');
    assert.equal(await step('openDraft'),'missing');
    await p.evaluate(()=>document.body.innerHTML='<main><div role="listitem">hr@example.org ML</div></main>');
    assert.equal(await step('openDraft'),'opened');
    await open('https://mail.yandex.ru.fake.test/',form);
    assert.equal(await step('fill'),'login');
    await open('https://mail.yandex.ru/','<button>Написать</button>');
    await p.evaluate(f=>document.querySelector('button').onclick=()=>{ document.body.innerHTML=f },form);
    assert.equal(await step('inbox'),'opened');
    assert.equal(await step('inbox'),'draft');
    assert.equal(await step('address'),'entered');
    assert.equal(await step('subject'),'entered');
    assert.equal(await step('body'),'filled');
    assert.equal(await step('address'),'draft');
    assert.equal(await step('check'),'ready');
    assert.equal(await step('ready'),'wait');
    await p.evaluate(()=>document.querySelector('.Attachments').innerText='CV EN.pdf резюме RU.pdf');
    assert.equal(await step('ready'),'ready');
    assert.equal(await step('send'),'invalid');
    assert.equal(await step('saveDraft'),'autosave');
    assert.equal(await step('openDraft'),'wrong-folder');
    message.sendNow=true;
    await p.evaluate(()=>document.querySelector('.ComposePopup').insertAdjacentHTML('afterbegin','<input name="bcc" type="hidden" value="wrong@example.org">'));
    assert.equal(await step('send'),'wrong-address');
    await p.evaluate(()=>{document.querySelector('[name=bcc]').remove(); document.querySelector('button').onclick=()=>{document.body.innerHTML='<div role="status">Письмо отправлено</div>'}});
    assert.equal(await step('send'),'clicked');
    assert.equal(await step('sent'),'sent');
    assert.notEqual(await step('send'),'clicked');
    message.sendNow=false;
    await open('about:blank','');
    await open('https://mail.yandex.ru/#drafts','<div class="mail-MessageSnippet">Other</div>');
    assert.equal(await step('openDraft'),'missing');
    await p.evaluate(()=>document.body.innerHTML='<button>Написать</button>');
    assert.equal(await step('openDraft'),'wait');
    await p.evaluate(()=>document.body.insertAdjacentHTML('beforeend','<div>В этой папке нет писем</div>'));
    assert.equal(await step('openDraft'),'missing');
    await p.evaluate(()=>document.body.innerHTML='<nav>Черновики 23</nav><main><div>a@example.org (Без темы)</div><div>b@example.org (Без темы)</div></main>');
    assert.equal(await step('openDraft'),'missing');
    await p.evaluate(()=>document.body.innerHTML='<div data-mid="12">hr@example.org (Без темы)</div>');
    assert.equal(await step('openDraft'),'partial');
    await p.evaluate(()=>document.body.innerHTML='<div aria-busy="true">Загрузка</div><div data-mid="12">Other</div>');
    assert.equal(await step('openDraft'),'wait');
    await p.evaluate(f => {
      document.body.innerHTML='<div class="mail-MessageSnippet">ML hr@example.org</div>';
      document.querySelector('.mail-MessageSnippet').onclick = () => {document.body.innerHTML=f};
    },form);
    assert.equal(await step('openDraft'),'opened');
    assert.equal(await step('verifyDraft'),'wait');
    await p.evaluate(m=>{
      document.querySelector('input[name="subject"]').value=m.subject;
      document.querySelector('.composeYabbles__input').value='another@example.org';
      document.querySelector('.composeWysiwyg').innerText=m.text;
    },message);
    assert.equal(await step('verifyDraft'),'wrong-address');
    await p.evaluate(m=>document.querySelector('.composeYabbles__input').value=m.to,message);
    assert.equal(await step('verifyDraft'),'verified-text');
    await p.evaluate(m=>document.querySelector('.Attachments').innerText=m.files.join(' '), message);
    assert.equal(await step('verifyDraft'),'verified');
    await p.evaluate(()=>document.querySelector('.composeWysiwyg').innerText='Different message');
    assert.equal(await step('verifyDraft'),'wait');
    // Поэтапный ввод. На потере фокуса адрес превращается в плашку, DOM формы меняется.
    const popup = '<div class="ComposePopup"><header><div class="composeYabbles"><div contenteditable="true" aria-label="Кому"></div></div><textarea placeholder="Тема письма"></textarea></header>'+
      '<div class="ComposeEditor"><div contenteditable="true"><div data-signature="true">Подпись</div></div></div>'+
      '<button title="Сохранить и закрыть (Esc)">✕</button><button>Отправить</button></div>';
    await open('about:blank','');
    await open('https://mail.yandex.ru/#inbox','<a href="#drafts">Черновики</a>');
    assert.equal(await step('folder'),'navigating');
    assert.equal(await step('folder'),'folder');
    await p.evaluate(html=>{
      document.body.innerHTML='<button>Написать</button><a href="#drafts">Черновики 23</a>'+
        Array.from({length:23},(_,i)=>'<div class="mail-MessageSnippet">other'+i+'@example.org (Без темы)</div>').join('');
      document.querySelector('button').onclick=()=>{document.body.innerHTML=html};
    },popup);
    assert.equal(await step('openDraft'),'missing');
    assert.equal(await step('inbox'),'opened');
    await p.evaluate(()=>{
      document.querySelector('[aria-label="Кому"]').onblur = event => {
        const addr = event.target.innerText.trim();
        document.querySelector('.composeYabbles').innerHTML = '<span class="Yabble" data-email="'+addr+'">HR</span>';
        document.querySelector('textarea').replaceWith(document.querySelector('textarea').cloneNode());
      };
      document.querySelector('button[title]').onclick=()=>{
        localStorage.mockDraft=JSON.stringify({address:document.querySelector('.Yabble').dataset.email,
          subject:document.querySelector('textarea').value, html:document.querySelector('.ComposeEditor div').innerHTML});
        document.body.innerHTML='';
      };
      document.querySelector('button:last-child').onclick=()=>{localStorage.wrongSend='1'};
    });
    assert.equal(await step('address'),'entered');
    assert.equal(await step('subject'),'entered');
    assert.equal(await step('body'),'filled');
    assert.equal(await p.evaluate(()=>document.querySelector('[data-signature]').innerText),'Подпись');
    assert.equal(await step('check'),'ready');
    assert.equal(await step('saveDraft'),'saving');
    assert.equal(await step('saved'),'closed');
    await open('about:blank','');
    await open('https://mail.yandex.ru/#drafts','<div role="row">ML hr@example.org</div>');
    await p.evaluate(html=>{
      document.querySelector('[role=row]').onclick=()=>{
        const saved=JSON.parse(localStorage.mockDraft);
        document.body.innerHTML=html;
        document.querySelector('[aria-label="Кому"]').innerText=saved.address;
        document.querySelector('textarea').value=saved.subject;
        document.querySelector('.ComposeEditor div').innerHTML=saved.html;
      };
    },popup);
    assert.equal(await step('openDraft'),'opened');
    assert.equal(await step('verifyDraft'),'verified-text');
    assert.equal(await p.evaluate(()=>localStorage.wrongSend),undefined);
    await open('about:blank','');
    await open('https://mail.yandex.ru/#compose','<form><input name="to"><input name="subject"><iframe></iframe><span role="status">Сохранение…</span></form>');
    await p.evaluate(()=>document.querySelector('iframe').contentDocument.body.contentEditable='true');
    assert.equal(await step('address'),'entered');
    assert.equal(await step('subject'),'entered');
    assert.equal(await step('body'),'filled');
    assert.equal(await step('saveDraft'),'wait');
    await p.evaluate(()=>document.querySelector('[role=status]').innerText='Черновик сохранён в 10:00');
    assert.equal(await step('saved'),'saved');
    await p.evaluate(()=>document.querySelector('[role=status]').innerText='Не удалось сохранить черновик');
    assert.equal(await step('saved'),'error');
    await open(job,'<h1>ML</h1><section><h2>Контакты</h2><div>Перейдите на https://jobs.example.org/v/10<br>www.example.org/jobs</div></section>');
    assert.deepEqual((await contacts(job)).apply,['https://jobs.example.org/v/10','https://www.example.org/jobs']);
    const sj='https://www.superjob.ru/vakansii/data-analyst-12345678.html';
    const external='https://careers.example.org/jobs/12';
    await open(sj,'<main><h1>Data analyst</h1><a target="_blank" href="'+external+'">Откликнуться на сайте работодателя</a><aside><a href="https://ads.example.org">Откликнуться</a></aside></main>');
    assert.equal(await p.evaluate(()=>__ag.sjExternal()),external);
    const warning='Компания принимает отклики только от тех соискателей, которые заполнили анкету на ее сайте.';
    const gate = (press=false)=>p.evaluate(activate=>__ag.sjGate(activate),press);
    const dead = '<main><h1>Такой страницы нет</h1><p>Вы зашли на несуществующую страницу. Вернитесь на Главную</p><a href="/">Вернуться на главную</a></main>';
    for (const address of [sj,external]) {
      for (const m of [dead, '<div>Вы зашли на несуществующую страницу.</div>', '<h1>Вакансия в архиве</h1>', '<h1>404 — Page not found</h1>']) {
        await open(address,m);
        assert.equal(await p.evaluate(()=>__ag.sjStage()),'unavailable');
        assert.equal(await gate(true),'changed');
        assert.equal(await p.evaluate(()=>__ag.sjExternal()),'');
      }
    }
    await open(external,'<main><h1>Разработчик</h1><p>Настройка страниц 404</p><aside><h2>Вакансия закрыта</h2></aside><form><textarea></textarea></form></main>');
    assert.equal(await p.evaluate(()=>__ag.sjStage()),'form');
    for (const tag of ['footer','div role="contentinfo"']) {
      await open(sj,'<main><h1>Аналитик</h1><button id="top">Откликнуться</button></main><'+tag+' style="position:fixed;bottom:0"><p>'+warning+'</p><button id="fixed">Откликнуться</button></'+tag.split(' ')[0]+'>');
      await p.evaluate(()=>document.addEventListener('click',e=>window.pressed=e.target.id));
      assert.equal(await gate(),'external');
      assert.equal(await gate(true),'ok');
      assert.equal(await p.evaluate(()=>window.pressed),'fixed');
    }
    await open(sj,'<main><p>'+warning+'</p></main><footer><button>Откликнуться</button></footer>');
    assert.equal(await gate(true),'pending');
    await open(sj,'<main>Аналитик</main><footer><p>'+warning+'</p><form><button type="submit">Откликнуться</button></form></footer>');
    assert.equal(await gate(true),'changed');
    // Карточка мобильного сайта. Первая одноимённая кнопка и подписка в подвале не относятся к анкете.
    const mobile = '<main><button id="wrong">Откликнуться</button><article>'+'Описание вакансии '.repeat(160)+
      '</article><section>Откликнитесь еще 8 раз</section><div>'+warning.replace('на ее','на <span>её</span>')+
      '</div><div> </div><section><button id="right"><span>Откликнуться</span></button></section>'+
      '<aside class="recommend"><button>Откликнуться</button></aside><footer><input type="email"></footer></main>';
    await open(sj,mobile);
    await p.evaluate(()=>{
      window.taps=[];
      document.addEventListener('click',e=>{
        const b=e.target.closest('button');
        taps.push(b.id);
        b.outerHTML='<button id="spinner" disabled><svg width="10" height="10"></svg></button>';
      });
    });
    assert.equal(await p.evaluate(()=>__ag.sjStage()),'form');
    assert.equal(await gate(),'external');
    assert.equal(await gate(true),'ok');
    assert.equal(await gate(true),'busy');
    await p.evaluate(()=>document.querySelector('#spinner').outerHTML='<button id="again">Откликнуться</button>');
    assert.equal(await gate(true),'ok');
    assert.deepEqual(await p.evaluate(()=>taps),['right','again']);
    await p.evaluate(()=>document.body.innerHTML='<main><form><textarea></textarea><button>Отправить</button></form></main>');
    assert.equal(await gate(true),'changed');
    for (const fixture of [
      '<form><button>Откликнуться</button></form>',
      '<button>Откликнуться</button><div role="dialog">Войти</div>',
      '<button>Откликнуться</button><h2>Вы откликнулись</h2>',
      '<button>Откликнуться</button><input type="password">'
    ]) {
      await open(sj,'<main><p>'+warning+'</p>'+fixture+'</main>');
      assert.equal(await gate(true),'changed');
    }
    await open(sj,'<main><p>'+warning+'</p><form><button type="button">Откликнуться</button></form></main>');
    assert.equal(await gate(),'external');
    await open(sj,'<main><p>'+warning+'</p><a href="javascript:void(0)">Откликнуться</a></main>');
    assert.equal(await gate(true),'unsafe');
    await open(sj,'<main><p>'+warning+'</p><a target="_blank" href="'+external+'">Откликнуться</a></main>');
    await Promise.all([p.waitForURL(external),gate(true)]);
    await p.evaluate(agent);
    assert.equal(await gate(true),'changed');
    await open(sj,'<main><p>'+warning+'</p><button>Откликнуться</button></main>');
    await p.evaluate(url=>{
      document.querySelector('button').onclick=()=>setTimeout(()=>window.open(url,'_blank'),60);
    },external);
    // Имитируем выдачу ссылки отдельным окном. Сетевые запросы остаются внутри тестового контекста.
    await p.context().route('**/*',r=>r.fulfill({status:200,body:'<main>Анкета</main>'}));
    const [popupPage]=await Promise.all([p.waitForEvent('popup'),gate(true)]);
    await popupPage.waitForURL(external);
    await popupPage.close();
    await p.context().unroute('**/*');
    for (const url of [sj,'https://geekjob.ru/vacancy/123456789012345678901234']) {
      await open(url,'<main><p>'+warning+'</p><button>Откликнуться</button></main>');
      const id=await p.evaluate(()=>{
        window.count=0;
        document.querySelector('button').onclick=e=>{
          count++;
          if (count===1) e.target.innerHTML='<svg width="18" height="18"></svg>';
          else document.body.innerHTML='<main><form><textarea></textarea></form></main>';
        };
        return JSON.parse(__ag.snapshot()).elements[0].id;
      });
      const portal = retry=>p.evaluate(([id,retry])=>__ag.portalButton(id,retry),[id,retry]);
      assert.equal(await portal(false),'external');
      assert.equal(await p.evaluate(id=>__ag.click(id,true),id),'ok');
      assert.equal(await portal(true),'busy');
      assert.equal(await p.evaluate(()=>count),1);
      await p.evaluate(()=>document.querySelector('button').innerText='Откликнуться');
      assert.equal(await portal(true),'ok');
      assert.equal(await portal(true),'changed');
      assert.equal(await p.evaluate(()=>count),2);
      assert.equal(await p.evaluate(()=>__ag.sjStage()),'form');
    }
    for (const fixture of ['<button>Откликнуться</button>', warning+'<form><button>Откликнуться</button></form>',
      warning+'<button>Отправить</button>',warning+'<button>Откликнуться</button><div role="dialog">Регистрация</div>']) {
      await open(sj,'<main>'+fixture+'</main>');
      assert.equal(await p.evaluate(()=>__ag.portalButton(JSON.parse(__ag.snapshot()).elements[0].id,true)),'changed');
    }
    await open(external,'<main><div role="dialog"><h2>Регистрация</h2><input type=password value="not-for-the-model"></div></main>');
    assert.equal(await p.evaluate(()=>__ag.sjStage()),'auth');
    assert.ok(!(await p.evaluate(()=>__ag.snapshot())).includes('not-for-the-model'));
    await open('https://careers.example.org/verify','<main><input autocomplete="one-time-code" value="example-secret"></main>');
    assert.equal(await p.evaluate(()=>__ag.sjStage()),'auth');
    await open(external,'<main><h2>Анкета</h2><form><textarea></textarea></form></main>');
    assert.equal(await p.evaluate(()=>__ag.sjStage()),'form');
    await open(external+'?ok','<main><h2>Спасибо за отклик!</h2></main>');
    assert.equal(await p.evaluate(()=>__ag.sjStage()),'sent');
    await open(sj,'<main>Вакансия</main><aside><h2>Вы откликнулись</h2></aside>');
    assert.equal(await p.evaluate(()=>__ag.sjStage()),'page');
    await open('https://hh.ru/vacancy/123','<input aria-invalid="true">');
    assert.equal(await p.evaluate(()=>__ag.hhState()),'validation');
    await open('https://hh.ru/vacancy/124','<button data-qa="vacancy-response-submit-popup" disabled>Отправить</button>');
    assert.equal(await p.evaluate(()=>__ag.hhState()),'disabled');
    await open('https://hh.ru/vacancy_response/125','<form>Вопросы работодателя</form>');
    assert.equal(await p.evaluate(()=>__ag.hhState()),'questionnaire');
    console.log('ODS, Telegram, Yandex Mail, SuperJob and hh local checks passed');
  } finally {await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
