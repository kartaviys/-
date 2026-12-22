// Local end-to-end flow. The page and POST receiver are both intercepted, no live applications.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {chromium} = require('playwright');
const root = path.join(__dirname, '../app/src/main');
const agent = fs.readFileSync(path.join(root,'assets/agent.js'),'utf8');
const source = fs.readFileSync(path.join(root,'java/ru/hhautoapply/Sites.kt'),'utf8');
const pattern = JSON.parse(source.split('SiteDef("superjob"')[1].match(/Regex\(("[^"]+")/)[1]);
const search = 'https://www.superjob.ru/vacancy/search/?keywords=ml';
const job = n => 'https://www.superjob.ru/vakansii/ml-engineer-1234567'+n+'.html';
const external = 'https://careers.example.org/job/43';
const cover = 'Тестовое письмо';
const pages = {
  [search]: '<main><div class="vacancies-list"><section><a href="'+job(1)+'">Data Scientist</a><button>Вы откликнулись</button></section>'+
    '<section><a href="'+job(2)+'">ML Engineer</a><button>Откликнуться</button></section>'+
    '<section><a href="'+job(3)+'">ML Engineer</a></section></div></main>',
  [job(2)]: '<main><h1>ML Engineer</h1><button id="apply">Откликнуться</button>'+ '<p>Описание вакансии</p>'.repeat(200)+
    '<button>Подробнее</button>'.repeat(112)+'</main><dialog><h2>Отклик на вакансию</h2><form><label>Резюме<select name="resume"><option>Test ML</option></select></label>'+
    '<textarea name="letter" required></textarea><button type="submit">Отправить отклик</button></form></dialog>',
  [job(3)]: '<main><input type="email" placeholder="Подписка"></main><footer><a href="'+external+'">Откликнуться на сайте работодателя</a></footer>',
  [external]: '<form><h1>Анкета</h1><textarea name="letter" required></textarea><button type="submit">Отправить заявку</button></form>'
};
(async()=>{
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']});
  try {
    const page=await browser.newPage({viewport:{width:390,height:820},serviceWorkers:'block'});
    const posts=[];
    await page.route('**/*',async route=>{
      const req=route.request(), u=req.url();
      if(req.method()==='GET' && pages[u]) return route.fulfill({contentType:'text/html; charset=utf-8', body:pages[u]});
      if(req.method()==='POST' && [job(2),external].includes(u)) {
        posts.push([u,req.postData()]);
        return route.fulfill({status:200,body:'OK'});
      }
      return route.abort();
    });
    const load=async url=>{await page.goto(url);await page.evaluate(agent)};
    const snapshot=()=>page.evaluate(()=>JSON.parse(__ag.sjSnapshot()));
    const stage=()=>page.evaluate(()=>__ag.sjStage());
    const target=(id,dialog)=>page.evaluate(([id,dialog])=>__ag.sjTarget(id,dialog),[id,dialog]);
    const click=id=>page.evaluate(id=>__ag.click(id,true),id);
    await load(search);
    const rows=await page.evaluate(re=>JSON.parse(__ag.siteLinks(re)),pattern);
    assert.deepEqual(rows.map(r=>[r.id,r.applied]),[['12345671',true],['12345672',false],['12345673',false]]);
    for (const row of rows.filter(r=>!r.applied)) {
      await load(row.url);
      const local=row.url===job(2);
      if (local) {
        await page.evaluate(()=>document.querySelector('#apply').onclick=()=>document.querySelector('dialog').showModal());
        const id=(await snapshot()).elements.find(e=>e.text==='Откликнуться').id;
        assert.equal(await target(id,false),'ready');
        assert.equal(await click(id),'ok');
        assert.equal(await target(id,false),'missing');
      } else {
        const link=await page.evaluate(()=>__ag.sjExternal());
        assert.equal(link,external);
        await load(link);
      }
      assert.equal(await stage(),'form');
      await page.evaluate(local=>{
        document.querySelector('form').onsubmit=async e=>{
          e.preventDefault();
          const response=await fetch(location.href,{method:'POST',body:new URLSearchParams(new FormData(e.target))});
          if (!response.ok) return;
          if (local) document.querySelector('dialog').close();
          setTimeout(()=>document.body.insertAdjacentHTML('beforeend','<div role="status">'+
              (local?'Ваш отклик на вакансию отправлен':'Анкета успешно отправлена')+'</div>'),100);
        };
      },local);
      const s=await snapshot();
      assert.equal(s.dialog,local);
      const field=s.elements.find(e=>e.name==='letter');
      assert.equal(await target(field.id,s.dialog),'ready');
      assert.equal(await page.evaluate(([id,text])=>__ag.type(id,text),[field.id,cover]),'ok');
      const next=await snapshot(), send=next.elements.find(e=>e.type==='submit');
      assert.equal(await target(send.id,next.dialog),'submit');
      assert.equal(await click(send.id),'ok');
      await page.waitForFunction(()=>__ag.sjStage()==='sent',null,{timeout:3000});
      assert.deepEqual(await snapshot(),{});
    }
    assert.deepEqual(posts.map(([url])=>url),[job(2),external]);
    assert.ok(posts.every(([,body])=>new URLSearchParams(body).get('letter')===cover));
    assert.equal(new URLSearchParams(posts[0][1]).get('resume'),'Test ML');
    await page.evaluate(()=>document.body.innerHTML='<main><button>Откликнуться</button></main><aside><h2>Вы откликнулись</h2></aside>');
    assert.equal(await stage(),'page');
    await page.evaluate(()=>document.body.innerHTML='<div role="dialog"><h2>Войти</h2><input type="password"></div>');
    assert.deepEqual(await snapshot(),{});
    await page.evaluate(()=>document.body.innerHTML='<main><p>Отклик не отправлен</p><form><textarea></textarea></form></main>');
    assert.equal(await stage(),'form');
    console.log('SuperJob: 3 listings, 1 skipped, 1 native and 1 external POST captured locally, both receipts checked, no duplicate.');
  } finally {await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
