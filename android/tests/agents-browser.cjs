// Browser helpers against local forms only. No site or recruiter receives a request.
const fs = require('node:fs'), path = require('node:path'), assert = require('node:assert/strict');
const {chromium} = require('playwright');
const agent = fs.readFileSync(path.join(__dirname,'../app/src/main/assets/agent.js'),'utf8');
(async()=>{
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']});
  try {
    const page = await browser.newPage({viewport:{width:390,height:820}});
    let html;
    await page.route('**/*',r=>r.request().isNavigationRequest() ?
      r.fulfill({status:200,contentType:'text/html; charset=utf-8',body:html}) : r.abort());
    const open=async(url,body)=>{ html=body;await page.goto(url);await page.evaluate(agent); };
    const geek='https://geekjob.ru/vacancy/0123456789abcdef01234567', hh='https://hh.ru/vacancy/123456';
    const stage=()=>page.evaluate(()=>__ag.geekStage());
    const snapshot=()=>page.evaluate(()=>JSON.parse(__ag.geekSnapshot()));
    const target=id=>page.evaluate(id=>__ag.geekTarget(id),id);
    await open('https://geekjob.ru/vacancies?qs=test','<h1>414 Request-URI Too Large</h1><hr>nginx');
    assert.equal(await page.evaluate(()=>__ag.searchTooLong()),true);
    await open('https://geekjob.ru/vacancies?qs=ml','<h1>414 вакансий</h1>');
    assert.equal(await page.evaluate(()=>__ag.searchTooLong()),false);
    await open(geek,'<nav><input type="search"><button>Найти</button></nav><main><h1>Аналитик</h1>'+
      '<button>Откликнуться</button></main><aside><button>Откликнуться</button><h2>Вы откликнулись</h2></aside>');
    assert.equal(await stage(),'page');
    const initial=await snapshot();
    assert.deepEqual(initial.elements.map(e=>e.text),['Откликнуться']);
    assert.equal(await target(initial.elements[0].id),'ready');
    await page.evaluate(()=>document.body.insertAdjacentHTML('beforeend',
      '<div role="dialog"><form><h2>Отклик</h2><textarea name="letter"></textarea><button>Отправить отклик</button></form></div>'));
    assert.equal(await target(initial.elements[0].id),'missing');
    assert.equal(await stage(),'form');
    const form=await snapshot();
    assert.equal(form.elements.length,2);
    assert.equal(form.dialog,true);
    const [letter,submit]=form.elements;
    assert.equal(await target(letter.id),'ready');
    assert.equal(await target(submit.id),'submit');
    await page.evaluate(id=>__ag.type(id,'Пример сопроводительного письма'),letter.id);
    assert.equal(await stage(),'form');
    await page.evaluate(id=>{
      document.querySelector('form').onsubmit=e=>{e.preventDefault();document.body.innerHTML='<main><p>Ваш отклик отправлен!</p></main>';};
      __ag.click(id);
    },submit.id);
    assert.equal(await stage(),'sent');
    assert.equal(await target(submit.id),'missing');
    await open(geek,'<dialog open><input type="password"><button>Войти</button></dialog>');
    assert.equal(await stage(),'auth');
    assert.deepEqual(await snapshot(),{});
    await open(geek,'<main><h2>Отклик не отправлен</h2></main>');
    assert.notEqual(await stage(),'sent');
    await open(hh,'<main><h1>ML</h1><aside><span>Вы откликнулись</span></aside>'+
      '<button>В избранное</button>'.repeat(140)+'</main><div role="dialog"><textarea data-qa="vacancy-response-popup-form-letter-input"></textarea>'+
      '<button data-qa="vacancy-response-submit-popup">Отправить</button></div>');
    assert.equal(await page.evaluate(()=>__ag.hhReceipt()),false);
    const snap=await page.evaluate(()=>JSON.parse(__ag.hhSnapshot()));
    assert.equal(snap.elements.length,2);
    const key=()=>page.evaluate(()=>__ag.progressKey());
    const before=await key();
    await page.evaluate(()=>scrollBy(0,300));
    assert.equal(await key(),before);
    await page.evaluate(id=>__ag.type(id,'Текст'),snap.elements[0].id);
    assert.notEqual(await key(),before);
    await page.evaluate(()=>document.body.innerHTML='<div role="status">Ваш отклик отправлен!</div>');
    assert.equal(await page.evaluate(()=>__ag.hhReceipt()),true);
    await open('https://www.superjob.ru/vakansii/analyst-12345678.html',
      '<main><h1>Аналитик</h1><p>Модели</p><p>прогнозирования</p><aside>Бухгалтер</aside></main>');
    const job=id=>page.evaluate(id=>JSON.parse(__ag.siteJob('superjob','-([0-9]+).html',id)),id);
    assert.deepEqual(await job('12345679'),{});
    assert.equal((await job('12345678')).description,'Аналитик Модели прогнозирования');
    console.log('GeekJob scoping, auth, receipt, hh dialog and progress, SuperJob card checks passed');
  } finally {await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1});
