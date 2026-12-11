/* Ключи к пяти предложениям каждого варианта в practice-data.js.
   В строке: подлежащие / сказуемые (| разделяет основы), союзы, слова после запятых. */
(() => {
  const { P, R, norm } = App.Kit;
  const { h } = App;
  const M = Markup;
  const keys = [
    [
      ['небо/заставляет', 'и', 'заложенное'],
      ['райский/одет был;сидел', 'и', ''],
      ['картины;вазы;часы/несли', 'и;и#2', 'и;и#2'],
      ['/прочитать;необходимо', 'как;так и', 'так'],
      ['путешественники/взяли;сошли', 'и;и#2', ''],
    ], [
      ['жители;туристы/передвигаются', 'и;либо;и#2;либо#2', 'набережным;либо#2'],
      ['гондолы/используются', 'и', ''],
      ['гондольеров;свыше 400/насчитывается|женщина/есть', 'и', 'и'],
      ['гондола/является;одним из символов;средством передвижения;служит', 'не только;но и', 'но;служит'],
      ['туристы/плыли', '', 'оснащённой'],
    ], [
      ['дом/был;богат;знаменит;беднел;мельчал;потерялся', 'и;но;и#2', 'но;мельчал'],
      ['он/собирался;готовился начать;рисовал', 'и', 'всё#2'],
      ['тучи/опускаются', 'и', ''],
      ['он/махнул', 'или', 'обманувшие'],
      ['праздник/будет|гости/придут', 'и', ''],
    ], [
      ['деревеньки/попадались', '', 'часто'],
      ['всё/зеленело|всё#2/волновалось;лоснилось', 'и;и#2', 'всё#2'],
      ['павел петрович/вынул;подал', 'и', ''],
      ['лес;дол/полны', 'и', ''],
      ['природа/оживает|настроение/улучшается', 'и', ''],
    ], [
      ['она/николенькой;называла', 'или;или#2', ''],
      ['/удавалось найти|вишни;много/было', 'и;зато', 'зато'],
      ['условия/не пугали|необходимость/не тревожила', 'и', ''],
      ['он/уселся;углубился', 'и;как;так и', 'так'],
      ['мы/сложили;были готовы выезжать', 'и;и#2;и#3', 'книги'],
    ], [
      ['кропин/не сказал', 'ни;ни#2', ''],
      ['пункт/помещался|лёва/поднимался;всматривался', 'и;и#2;и#3', 'и'],
      ['получать/было;радостно;тревожно', 'не столько;сколько', 'сколько'],
      ['/желаю', 'и;и#2;и#3', 'с конопушками;с чубчиками'],
      ['брови;волоски/были покрыты', 'и;и#2', 'видимые'],
    ], [
      ['дочь/не хотела;пить;есть;перестала спать;ходить могла', 'ни;ни#2;и', 'ни#2;перестала'],
      ['/не было|роли/исполнялись', 'и', 'и'],
      ['он/мог бы обжиться;не подружился', 'да', 'да'],
      ['квартира/предназначалась;занята была', 'и;и#2;и#3', ''],
      ['гул/затихал;начинал бушевать', 'то;то#2', 'то#2'],
    ], [
      ['родители/любили;играли;связывали', 'и;однако', 'однако'],
      ['пётр ильич чайковский/был;композитором;педагогом;дирижёром;критиком', 'не только;но и;и#2', 'но;дирижёром'],
      ['балет/не имел|шедевр/обрёл', 'и', 'и'],
      ['чайковский/увлекался;был поклонником', '', 'был;глинки'],
      ['пьесы/являются;сценками', '', 'живо'],
    ], [
      ['девочки/переодевают|павел/собирал;разбирал', 'как;так и;и#2;и#3', 'так'],
      ['приступ/сковал|она/почувствовала;стала;молиться', 'и;и#2;и#3', 'и;почти'],
      ['яблоки;стволы/насыщали|запах/просачивается', 'и;и#2;и#3;и#4', 'и#3'],
      ['она/опустила;затрепетала|струны/заныли', 'и;и#2', 'раскалённые'],
      ['дым/расстилается|головка/поворачивается;спорит', 'и;и#2;и#3;и#4', ''],
    ], [
      ['она/давит', 'и;и#2;и#3', 'и#2;и#3'],
      ['/постарайся доказать|/уезжай', 'либо', ''],
      ['результат;накал;интерес/дорог', 'не столько;сколько;да', 'сколько'],
      ['дедушка/стремился воспитать|он/использовал', 'и;и#2', 'и#2'],
      ['/можно отнести', 'и;а также', 'а'],
    ],
  ];

  // Однородные члены: буква задаёт тип линии и кружочка.
  const homogeneous = [
    ['def:серое;заложенное тучами|obj:грустить;мечтать', 'p:одет был;сидел', 's:картины;вазы;часы', 'obj:учителям;родителям', 'p:взяли;сошли|obj:еду;лекарства'],
    ['s:жители;туристы|circ:пешком;при помощи~транспорта|obj/circ:по улочкам;набережным;мостам', 'obj:прогулок;экскурсий', '', 'p:одним из символов;средством передвижения;служит', 'def:старинной;оснащённой небольшой кабиной'],
    ['p:богат;знаменит;беднел;мельчал;потерялся', 'p:собирался;готовился начать;рисовал', 'circ:мрачней;ниже', 'def:юношеские;обманувшие его;обманутые им', ''],
    ['def:тёмными;часто до половины размётанными', 'p:волновалось;лоснилось|circ:широко;мягко', 'p:вынул;подал', 's:лес;дол', ''],
    ['circ:дома;в разговорах|obj:с родственниками;друзьями', 'obj:землянику;грибы', '', 'p:уселся;углубился|obj:суток;утра', 'p:сложили;были готовы выезжать|obj:продовольствие;вещи;книги;антиквариат'],
    ['', 'p:поднимался;всматривался|obj:бородачей;носителей', 'p:радостно;тревожно', 'def:русым;черноволосым;с конопушками;кудряшками;с чубчиками;косичками', 's:брови;волоски|def:мельчайшие;видимые только при ярком свете|circ:на висках;на переносице'],
    ['p:пить;есть;перестала спать;ходить могла', '', 'p:мог бы обжиться;не подружился', 'p:предназначалась;занята была|obj:со столом;прислугой;ганей;семейством', 'p:затихал;начинал бушевать'],
    ['p:любили;играли;связывали', 'p:композитором;педагогом;дирижёром;критиком', '', 'p:увлекался;был поклонником|obj:моцарта;глинки', 'def:неповторимыми по своему многообразию;живо воздействующими на чувства слушателей'],
    ['p:собирал;разбирал|obj:человека;органов', 'p:почувствовала;стала~молиться|def:цепенеющие;почти полностью обессиленные|circ:горячо;самозабвенно', 's:яблоки;стволы|def:красные;душистые|obj:рук;шеи', 'p:опустила;затрепетала|def:певучие;раскалённые князем-басурманом', 'p:поворачивается;спорит|circ:резко;энергично|def:сизом;красном'],
    ['circ:сверху;снизу;с боков', '', 's:результат;накал;интерес', 'obj:гражданами;людьми', 'obj:отсутствие;строение|obj:пузыря;мускулатуры'],
  ];
  const boundaries = [
    ['', '', '', '', ''],
    ['', '', '400|среди', '', ''],
    ['', '', '', '', 'праздник|придут'],
    ['', 'зеленело|всё#2', '', '', 'оживает|у'],
    ['', 'редко|вишни', 'условия|не#2', '', ''],
    ['', 'пункт|лёва', '', '', ''],
    ['', 'актрис|поэтому', '', '', ''],
    ['', '', 'успеха|только', '', ''],
    ['кукол|павел', 'её|тогда', 'плодородия|запах', 'страха|заныли', 'пластами|тёмненькая'],
    ['', 'односельчанам|уезжай', '', 'людьми|при', ''],
  ];

  const requiredDefinitions = {
    '3:2': ['длинными', 'розовыми'],
    '8:2': ['белые'],
    '4:2': ['жить'],
    '4:3': ['предыдущих', 'нынешнего'],
    '0:1': ['домашнее', 'серенькое'],
    '1:1': ['знаменитые', 'венецианские'],
  };
  const participles = {
    '0:0': ['заложенное тучами'], '1:4': ['оснащённой небольшой кабиной'],
    '2:3': ['обманувшие его', 'обманутые им'], '3:0': ['часто до половины размётанными'],
    '4:3': ['пролетевших быстро'], '5:4': ['видимые только при ярком свете'], '7:4': ['живо воздействующими на чувства слушателей'],
    '8:1': ['почти полностью обессиленные'], '8:2': ['намазанные известью'],
    '8:3': ['раскалённые князем-басурманом'],
  };
  const unmarked = {
    '1:0': ['водного'],
    '1:3': ['главным'],
  };
  const rules = {
    D: 'Однородные определения',
    N: 'Однородные члены без союза',
    R: 'Повторяющийся союз',
    T: 'Вторая часть двойного союза',
    A: 'Противительный или присоединительный союз между однородными членами',
    P: 'Граница пар однородных членов',
    S: 'Граница частей сложного предложения',
    I: 'Одиночный соединительный или разделительный союз между однородными членами',
    G: 'Общий элемент у частей сложного предложения',
    F: 'Фразеологизм',
    M: 'Побудительные части с одиночным союзом',
    H: 'Неоднородные определения',
    B: 'Причастный оборот стоит перед определяемым словом',
  };
  // Правила перечислены в порядке запятых. Для предложения без запятых — причина их отсутствия.
  const reasons = [
    ['D', 'I', 'RR', 'T', 'I'], ['NR', 'I', 'S', 'TN', 'D'],
    ['AN', 'N', 'I', 'D', 'G'], ['D', 'S', 'I', 'I', 'G'],
    ['I', 'S', 'G', 'T', 'P'], ['F', 'S', 'T', 'PP', 'D'],
    ['RN', 'S', 'A', 'I', 'R'], ['A', 'TN', 'S', 'NN', 'D'],
    ['T', 'SD', 'S', 'D', 'G'], ['RR', 'M', 'T', 'S', 'A'],
  ];

  // Промежуток перед словом (^) или после слова: подсвечиваем его на доске.
  const extraQuestions = {
    '0:0': [['^и', 'I']], '0:1': [['^серенькое', 'H']], '0:4': [['^и#2', 'I']],
    '1:0': [['^и#2', 'I']], '1:1': [['^венецианские', 'H']], '1:4': [['кабиной', 'B']],
    '2:0': [['^и', 'I']], '2:1': [['^и', 'I']], '2:3': [['^или', 'I']],
    '3:1': [['^и#2', 'I']], '3:2': [['^розовыми', 'H']],
    '4:3': [['^и#1', 'I'], ['^предыдущих', 'H']], '4:4': [['^и#1', 'I']],
    '5:1': [['^и#2', 'I']], '5:3': [['^и#1', 'I']], '5:4': [['^и#1', 'I']],
    '6:0': [['^и', 'I']],
    '7:0': [['^и', 'I']], '7:1': [['^и#2', 'I']],
    '8:0': [['^и#2', 'I']], '8:1': [['^и#2', 'I']], '8:2': [['^белые', 'H']], '8:3': [['^и#2', 'G']],
    '9:2': [['^да', 'I']], '9:3': [['^и', 'I']], '9:4': [['^и', 'I']],
  };
  const noCommaGaps = {
    '0:1': '^и', '0:4': '^и#1', '1:1': '^и', '2:2': '^и', '2:4': '^и',
    '3:2': '^и', '3:3': '^и', '3:4': '^и', '4:0': '^или', '4:1': '^и', '4:2': '^и',
    '5:0': '^ни#2', '6:3': '^и#2', '8:4': '^и#1', '9:1': '^либо',
  };
  const stepNotes = {
    '0:0': { 2: '«Грустить» и «мечтать» — дополнения. Эти действия выполняет человек, а не небо. Задаём вопрос от сказуемого: «заставляет что?» — «грустить и мечтать».' },
    '3:0': { 1: 'Здесь И — частица, а не союз. Она не соединяет однородные члены или части сложного предложения.' },
  };
  const liveNote = 'Слово «жить» — определение. Вопрос задаём от слова «необходимость»: какая? — жить.';
  const commonWords = {
    '2:4': ['завтра', 'circ', 'когда'],
    '3:4': ['весной', 'circ', 'когда'],
    '4:2': ['исследователей-энтузиастов', 'obj', 'кого'],
    '8:3': ['тогда', 'circ', 'когда'],
    '8:4': ['сейчас', 'circ', 'когда'],
  };
  // Связь определяемого слова с определениями на рисунках преподавателя.
  const definitionArrows = {
    '3:0': ['крышами', 'тёмными'],
    '4:3': ['суток', 'пролетевших', 'предыдущих'],
    '5:4': ['волоски', 'мельчайшие', 'видимые'],
    '7:4': ['сценками', 'неповторимыми', 'живо'],
    '8:1': ['руки', 'цепенеющие', 'почти'],
    '8:2': ['стволы', 'намазанные', 'белые'],
    '8:3': ['струны', 'певучие', 'раскалённые'],
  };
  const doubleForms = new Set(['как', 'так и', 'не только', 'но и', 'не столько', 'сколько']);

  const split = (s) => s ? s.split(';') : [];
  function words(sent, phrase) {
    if (phrase.includes('~')) return phrase.split('~').flatMap((part) => words(sent, part));
    const [term, ordinal = '1'] = norm(phrase).split('#');
    const count = Number(ordinal);
    let found = [];
    for (let i = 0; i < count; i++) found = R(sent, term, i ? found[0] + 1 : 0);
    if (!found.length) throw new Error('Нет фразы: ' + phrase + ' · ' + sent.text);
    return found;
  }
  function keyFor(text, [bases, unions, commas], hom, boundary, id, rule) {
    const sent = P(text.normalize('NFC'));
    const groups = bases.split('|').map((base) => {
      const [s, p] = base.split('/');
      return { s: split(s).flatMap((w) => words(sent, w)), p: split(p).flatMap((w) => words(sent, w)) };
    });
    const unionsList = split(unions);
    const rings = unionsList.map((w) => words(sent, w));
    const squareRings = rings.filter((_, i) => doubleForms.has(unionsList[i])).map((g) => g[0]);
    const members = hom ? hom.split('|').flatMap((row) => {
      const [types, terms] = row.split(':');
      return split(terms).map((w) => ({ types: types.split('/'), words: words(sent, w) }));
    }) : [];
    const division = boundary ? boundary.split('|').map((w, i) => {
      const found = words(sent, w);
      return i ? found[0] : found[found.length - 1] + 1;
    }) : [];
    const commaPositions = split(commas).map((w) => words(sent, w)[0]);
    const gap = (word) => word.startsWith('^') ? words(sent, word.slice(1))[0] : words(sent, word).at(-1) + 1;
    const questions = [...rule].map((code, i) => ({ at: commaPositions[i] ?? gap(noCommaGaps[id]), code }));
    for (const [word, code] of extraQuestions[id] || []) questions.push({ at: gap(word), code });
    const common = commonWords[id]?.map((item, i) => i === 0 ? words(sent, item)[0] : item);
    const arrows = common ? groups.map((group) => ({ from: group.p.filter((w) => !/^не$/i.test(sent.words[w])), to: [common[0]], questions: [common[2]] })) : [];
    return { id, sent, groups, rings, squareRings, members, division, questions, common, arrows,
      separateBases: id === '2:0' ? words(sent, 'мельчал') : [],
      definitions: (requiredDefinitions[id] || []).flatMap((word) => words(sent, word)),
      participles: (participles[id] || []).map((phrase) => {
        const span = words(sent, phrase);
        return { span, head: id === '3:0' ? span.at(-1) : span[0] };
      }),
      unmarked: (unmarked[id] || []).flatMap((word) => words(sent, word)),
      commas: commaPositions };
  }
  const exercises = window.PRACTICE_DATA[16].ex.map((ex, i) => ({
    ...ex, keys: ex.sents.map((text, j) => keyFor(text, keys[i][j], homogeneous[i][j], boundaries[i][j], `${i}:${j}`, reasons[i][j])),
  }));

  const stages = [
    ['Выдели грамматические основы', 'Подлежащее — одной чертой, сказуемое — двумя. Разные основы выделяй разными цветами.', ['subj', 'pred']],
    ['Обведи в кружок сочинительные союзы', 'Чтобы обвести составной союз, проведи от первого слова к последнему.', ['ring']],
    ['Обозначь однородные члены и части предложения', 'Подчеркни однородные члены предложения. Отметь однородные члены предложения кружочками. Чтобы соединить линию внутри оборота, проведи по всей фразе. Отметь границы частей сложного предложения или причастного оборота.', ['subj', 'pred', 'obj', 'def', 'circ', 'hom', 'brk', 'bar', 'label', 'arrow', 'common']],
    ['Расставь запятые', 'Нажимай на промежутки между словами. Если запятых нет, сразу проверь этап.', ['comma']],
  ];
  const same = (a, b) => a.length === b.length && a.every((v) => b.includes(v));
  function render(body, api, index) {
    const ex = exercises[index];
    const el = h('<div class="slide train"><h2>Тренировка</h2><div class="algo-panel"></div><div class="board-host"></div><div class="tool-host"></div><div class="stage-extra"></div></div>');
    const panel = el.querySelector('.algo-panel'), host = el.querySelector('.board-host');
    const tools = el.querySelector('.tool-host'), extra = el.querySelector('.stage-extra');
    body.appendChild(el);
    const draftKey = `variant${index}`;
    const initial = { sentence: 0, stage: 0, markings: [], rules: [], punctuationCorrect: false, response: '' };
    const savedState = api.draft(draftKey) || initial;
    const state = M.clone(savedState);
    if (api.reviewing && !state.sessions) state.stage = 7;
    const checkpoints = ['stage', 'rules', 'punctuationCorrect', 'reasonsCorrect', 'notice'];
    if (!state.sessions) {
      state.sessions = ex.keys.map((_, i) => ({
        stage: state.stage >= 6 || i < state.sentence ? 5 : 0, rules: [],
      }));
    }
    let tries = 0, board;
    function save() {
      if (state.stage < 6) {
        state.sessions[state.sentence] = Object.fromEntries(checkpoints.map((k) => [k, state[k]]));
      }
      api.saveDraft(draftKey, state);
    }
    function selectSentence(i, restart = false) {
      save();
      if (restart) {
        if (state.stage === 7) state.reviewAfterRetry = true;
        state.sessions[i] = { stage: 0, rules: [] };
        state.markings[i] = null;
        if (!state.reviewAfterRetry) state.response = '';
      }
      state.sentence = i;
      for (const k of checkpoints) state[k] = state.sessions[i][k];
      api.feedback(null);
      save();
      show();
    }
    function retryButton(container, i) {
      const button = h('<button type="button" class="btn ghost">Пройти это предложение заново</button>');
      button.onclick = () => selectSentence(i, true);
      container.appendChild(button);
    }
    function sourceImages(container) {
      if (!ex.imgs?.length) return;
      const source = h('<details class="ref-source" open><summary>Разметка преподавателя' + (index >= 3 ? ' из PDF' : '') + '</summary><div class="ref-imgs"></div></details>');
      for (const [i, src] of ex.imgs.entries()) {
        const button = h(`<button type="button" class="ref-img"><img loading="lazy" src="${src}" alt="Вариант ${index + 1}, разметка ${i + 1}"><span>Увеличить</span></button>`);
        button.onclick = () => api.openAlgo(src);
        source.lastElementChild.appendChild(button);
      }
      if (index >= 3) {
        const page = index < 6 ? 1 : index < 9 ? 2 : 3;
        source.appendChild(h(`<a href="assets/punctuation.pdf#page=${page}" target="_blank" rel="noopener">Открыть PDF · страница ${page}</a>`));
      }
      container.appendChild(source);
    }
    function solvedMarks(key) {
      const marks = [0, 1, 2, 3].reduce((m, stage) => reference(key, m, stage), M.emptyMarks());
      const dependencies = definitionArrows[key.id];
      if (dependencies) {
        const [head, ...modifiers] = dependencies.map((w) => words(key.sent, w)[0]);
        marks.cross.push(head);
        marks.arrows.push(...modifiers.map((w) => [head, w]));
      }
      return marks;
    }
    const nav = h('<div class="sentence-nav" aria-label="Выбор предложения"></div>');
    panel.before(nav);
    function drawNav() {
      nav.replaceChildren();
      if (state.stage === 7) return;
      const label = h('<label>Предложение <select aria-label="Выбрать предложение"></select></label>');
      const select = label.querySelector('select');
      if (state.stage === 6) select.add(new Option('Итог варианта', '-1'));
      ex.keys.forEach((_, i) => select.add(new Option(String(i + 1), String(i))));
      select.value = state.stage === 6 ? '-1' : String(state.sentence);
      select.onchange = () => selectSentence(Number(select.value));
      nav.appendChild(label);
      if (state.stage < 6) retryButton(nav, state.sentence);
    }
    const current = () => ex.keys[state.sentence];
    function show() {
      drawNav();
      if (board?.ro) board.ro.disconnect();
      host.replaceChildren();
      extra.replaceChildren();
      tools.replaceChildren();
      if (state.stage >= 6) { finalAnswer(); return; }
      const key = current();
      board = new M.Board(host, key.sent, {
        spanRings: true, romanBases: true, useLinks: true, editLinks: true, labels: ['ПО'],
        squareRingStarts: key.squareRings, separateBases: key.separateBases,
        arrowHint: 'Нажми на сказуемое, затем на общий член и выбери вопрос.',
        marks: state.stage >= 4 ? solvedMarks(key) : state.markings[state.sentence],
        onChange: (marks) => { state.markings[state.sentence] = marks; save(); },
      });
      if (state.notice) showStepNote(state.notice);
      else if (state.stage === 4) explainPunctuation();
      else if (state.stage === 5) showAnalysis();
      else setStage();
    }
    function setStage() {
      tries = 0;
      const [title, help, stageTools] = stages[state.stage];
      board.startStage();
      tools.replaceChildren();
      M.toolbar(tools, board, stageTools);
      const arrowHelp = state.stage === 2 ? ' Расставь стрелки к общему второстепенному члену предложения или общей придаточной части при наличии.' : '';
      panel.innerHTML = `<p>Предложение ${state.sentence + 1} из ${ex.keys.length}</p><div class="ap-cur"><b>Шаг ${state.stage + 1}. ${title}</b><small>${help}${arrowHelp}</small></div>`;
      api.foot({ label: 'Проверить этап', onClick: check });
    }
    function reference(key, marks, stage = state.stage) {
      const m = M.clone(marks);
      if (stage === 0 || stage === 2) {
        m.mem = {};
        key.groups.forEach((g, i) => ['s', 'p'].forEach((type) => g[type].forEach((w) => { m.mem[w] = { t: type, b: i + 1 }; })));
      }
      if (stage === 1) {
        m.rings = key.rings.flat();
        m.squareRings = key.squareRings;
        m.rl = key.rings.flatMap((r) => r.slice(1));
      }
      if (stage === 2) {
        m.labels = {}; m.phraseLabels = {}; m.bars = [];
        m.common = {}; m.arrows = []; m.cross = []; m.gm = {};
        m.obj = []; m.def = [...key.definitions]; m.circ = []; m.links = [];
        key.groups.forEach((group) => ['s', 'p'].forEach((type) => {
          group[type].forEach((w, i, row) => {
            if (w === row[i - 1] + 1 && !key.separateBases.includes(w)) m.links.push(w);
          });
        }));
        key.members.forEach(({ types: [type], words }) => {
          const head = words.find((i) => !['не', 'с', 'со', 'в', 'на', 'по', 'при'].includes(norm(key.sent.words[i]))) ?? words[0];
          m.labels[head] = 'o:' + type;
          if (m[type]) m[type].push(...words);
          words.slice(1).forEach((w, i) => { if (w === words[i] + 1) m.links.push(w); });
        });
        key.participles.forEach(({ span: phrase, head }) => {
          m.def.push(...phrase);
          m.links.push(...phrase.slice(1));
          m.bars.push(phrase[0], phrase.at(-1) + 1);
          m.phraseLabels[head] = 'ПО';
        });
        if (key.common) {
          const [i, type, question] = key.common;
          m[type].push(i);
          m.common[i] = M.COMMON_MEMBER;
          m.arrows = key.arrows.map((a) => [a.from[0], i, question + '?']);
          m.cross.push(...key.arrows.map((a) => a.from[0]));
        }
        if (key.division.length) {
          const [end, start] = key.division;
          m.gm = { [key.id === '8:0' ? 1 : 0]: '[', [end]: ']', [key.sent.words.length]: ']' };
          m.gm[start] = (m.gm[start] || '') + '[';
        }
      }
      if (stage === 3) m.commas = key.commas;
      return m;
    }

    function fail(messages) {
      api.bad(messages);
      if (++tries < 2 || extra.querySelector('.compare-markup')) return;
      const compare = h('<button class="btn ghost compare-markup">Сверить ответ</button>');
      extra.appendChild(compare);
      compare.addEventListener('click', () => {
        const key = current(), solution = reference(key, board.getMarks());
        tools.replaceChildren();
        board.startStage();
        board.readOnly = true;
        const card = h('<div class="stage-comparison"><h3>Верная разметка</h3><div></div></div>');
        extra.replaceChildren(card);
        const example = new M.Board(card.lastElementChild, key.sent, { marks: solution, useLinks: true, editLinks: true, readOnly: true, romanBases: true, squareRingStarts: key.squareRings, separateBases: key.separateBases });
        api.foot({ label: 'Дальше', onClick: () => {
          example.ro?.disconnect();
          extra.replaceChildren();
          board.readOnly = false;
          board.setMarks(solution);
          advance();
        } });
      });
    }

    function checkMarkup(key, marks) {
      const missing = key.members.some(({ types, words }) => !types.some((type) =>
        words.some((i) => marks.labels[i] === 'o:' + type) &&
        words.every((i) => ['s', 'p'].includes(type) ? marks.mem[i]?.t === type : marks[type].includes(i))
      ));
      if (missing) return 'Отметь каждый однородный член: нужна линия и кружок.';
      const extraCircle = Object.keys(marks.labels).some((i) => marks.labels[i].startsWith('o:') &&
        !key.members.some(({ words }) => words.includes(+i)));
      if (extraCircle) return 'Есть лишний кружок. Проверь, однородны ли отмеченные члены.';
      if (key.id === '4:3' && ['суток', 'утра'].some((word) => {
        const [i] = words(key.sent, word);
        return marks.def.includes(i) || marks.circ.includes(i);
      })) return '«Суток» и «утра» подчеркни как дополнения.';
      if (key.definitions.some((i) => !marks.def.includes(i))) return 'Отметь неоднородные определения волнистой линией.';
      if (key.unmarked.some((i) => ['def', 'circ', 'obj'].some((type) => marks[type].includes(i)) || marks.mem[i])) return 'Проверь, нет ли лишних подчёркиваний.';
      if (key.participles.some(({ span: phrase }) => !phrase.every((i) => marks.def.includes(i)) ||
          !marks.bars.includes(phrase[0]) || !marks.bars.includes(phrase.at(-1) + 1) ||
          !phrase.some((i) => marks.labels[i] === 'ПО' || marks.phraseLabels[i] === 'ПО'))) {
        return 'Подчеркни все слова причастного оборота волнистой линией. Поставь две границы и подпиши «ПО».';
      }
      if (key.division.length) {
        const [end, start] = key.division;
        const expected = { [key.id === '8:0' ? 1 : 0]: '[', [end]: ']', [key.sent.words.length]: ']' };
        expected[start] = (expected[start] || '') + '[';
        if (!same(Object.keys(marks.gm).filter((i) => marks.gm[i]), Object.keys(expected)) ||
            !Object.keys(expected).every((i) => marks.gm[i] === expected[i])) {
          return 'Проверь границы частей. Сочинительный союз между основами оставь за скобками.';
        }
      }
      if (marks.arrows.some(([a, b]) => !key.arrows.some(({ from, to }) => from.includes(a) && to.includes(b))))
        return 'Проверь, есть ли общий член, и проведи стрелки от сказуемых к нему.';
      if (key.common) {
        const [i, type] = key.common;
        if (!marks[type].includes(i) || marks.common[i] !== M.COMMON_MEMBER)
          return 'Подчеркни общий второстепенный член предложения и подпиши его.';
        if (!M.checkArrows(marks, key.arrows).ok)
          return 'Проведи стрелки от обоих сказуемых к общему второстепенному члену и подпиши вопрос.';
      }
      return '';
    }

    function check() {
      const key = current(), marks = board.getMarks();
      if (state.stage === 0 || state.stage === 2) {
        if (key.id === '4:2' && marks.mem[words(key.sent, 'жить')[0]]?.t === 'p') {
          fail([liveNote]);
          return;
        }
        const optional = key.groups.flatMap((g) => g.p.map((n) => n - 1).filter((n) => /^н[еи]$/i.test(key.sent.words[n] || '')));
        const result = M.checkBases(marks, { groups: key.groups, optional });
        if (!result.ok) { fail(result.msgs); return; }
      }
      if (state.stage === 1 && !same(board.ringGroups().map((a) => a.join(',')), key.rings.map((a) => a.join(',')))) {
        fail(['Проверь союзы. Слова одной части составного союза должны быть внутри общей рамки.']);
        return;
      }
      if (state.stage === 2) {
        const error = checkMarkup(key, marks);
        if (error) { fail([error]); return; }
        const boundaries = key.participles.flatMap(({ span }) => [span[0], span.at(-1) + 1]);
        const inside = key.participles.flatMap(({ span }) => span.slice(1));
        marks.links = [...new Set([...marks.links.filter((w) => !boundaries.includes(w)), ...inside])];
        for (const { span, head } of key.participles) {
          for (const w of span) {
            if (marks.labels[w] === 'ПО') delete marks.labels[w];
            if (marks.phraseLabels[w] === 'ПО') delete marks.phraseLabels[w];
          }
          marks.phraseLabels[head] = 'ПО';
        }
        board.setMarks(marks);
      }
      if (state.stage === 3) {
        state.punctuationCorrect = same(marks.commas, key.commas);
        if (!state.punctuationCorrect) { fail(['Проверь запятые и попробуй ещё раз.']); return; }
      } else api.good(5, 0, api.mainEl);
      advance();
    }

    function advance() {
      api.feedback(null);
      const note = stepNotes[current().id]?.[state.stage];
      if (note) {
        state.notice = note;
        save();
        showStepNote(note);
      } else nextStage();
    }

    function showStepNote(note) {
      freezeBoard();
      const button = h('<button type="button" class="tcard yellow step-note"></button>');
      button.textContent = note;
      const next = () => {
        delete state.notice;
        board.readOnly = false;
        board.el.classList.remove('ro');
        extra.replaceChildren();
        nextStage();
      };
      button.addEventListener('click', next);
      extra.replaceChildren(button);
      api.foot({ label: 'Понятно', onClick: next });
      button.scrollIntoView({ block: 'nearest' });
    }

    function nextStage() {
      state.stage++;
      save();
      if (state.stage === 4) explainPunctuation(); else setStage();
    }

    function freezeBoard() {
      board.startStage();
      board.readOnly = true;
      board.el.classList.add('ro');
      tools.replaceChildren();
    }
    function result() {
      if (state.punctuationCorrect == null) return h('<p></p>');
      const correct = state.punctuationCorrect;
      const message = correct
        ? current().commas.length ? 'Запятые расставлены верно.' : 'В этом предложении запятых нет.'
        : 'В расстановке запятых есть ошибка.';
      return h(`<p class="punct-result ${correct ? 'correct' : 'incorrect'}">${message}</p>`);
    }

    function explainPunctuation() {
      freezeBoard();
      panel.innerHTML = '<div class="ap-cur"><b>Объясни пунктуацию</b></div>';
      extra.replaceChildren(result());
      const key = current();
      const form = h('<div class="reasons"></div>');
      const questions = key.questions.map((question, savedIndex) => ({ ...question, savedIndex })).sort((a, b) => a.at - b.at);
      const gaps = questions.map(({ at }, i) => {
        const gap = board.gapEls[at];
        gap.classList.add('reason-gap');
        gap.querySelector('.w').appendChild(h(`<span class="rs-gap" aria-hidden="true">${i + 1}</span>`));
        return gap;
      });
      const selects = questions.map(({ code, at, savedIndex }, i) => {
        const choices = 'DNRTAPS'.includes(code) ? ['D','N','R','T','A','P','S'] : ['I','G','F','M','H','B'];
        const caption = key.commas.includes(at) ? 'Почему здесь нужна запятая?' : 'Почему здесь нет запятой?';
        const row = h(`<label><span><b class="rs-gap">${i + 1}</b>${caption}</span><select class="rs-sel"><option value="">Выбери причину</option>${choices.map((value) => `<option value="${value}">${rules[value]}</option>`).join('')}</select></label>`);
        form.appendChild(row);
        const select = row.querySelector('select');
        select.value = state.rules[savedIndex] || '';
        select.addEventListener('focus', () => gaps.forEach((gap, j) => gap.classList.toggle('active', i === j)));
        gaps[i].addEventListener('click', () => select.focus());
        select.addEventListener('change', () => {
          state.rules[savedIndex] = select.value;
          api.feedback(null);
          save();
          setCheck();
        });
        return select;
      });
      extra.appendChild(form);
      function setCheck() {
        api.foot({ label: 'Проверить', stable: true, enabled: selects.every((select) => select.value), onClick: () => {
          const wrong = selects.findIndex((select, i) => select.value !== questions[i].code);
          if (wrong >= 0) {
            api.bad([`Проверь объяснение для выделенного места №${wrong + 1} и попробуй ещё раз.`], { concise: true });
            gaps.forEach((gap, i) => gap.classList.toggle('active', i === wrong));
            api.foot({ label: 'Исправить ответ', onClick: () => selects[wrong].focus(), extraLabel: 'Показать ответ', onExtra: revealReasons });
            function revealReasons() {
              selects.forEach((select, i) => { select.value = questions[i].code; select.disabled = true; });
              api.feedback('info', 'Верные причины указаны под предложением.');
              state.reasonsCorrect = false;
              api.foot({ label: 'К разбору', onClick: () => { state.stage = 5; save(); api.feedback(null); showAnalysis(); } });
            }
            return;
          }
          state.reasonsCorrect = true;
          if (state.punctuationCorrect) { api.good(5, 0, api.mainEl); api.feedback(null); }
          state.stage = 5;
          save();
          showAnalysis();
        } });
      }
      setCheck();
    }

    function showAnalysis() {
      freezeBoard();
      panel.innerHTML = '<div class="ap-cur"><b>Разбор предложения</b></div>';
      const key = current(), expected = solvedMarks(key);
      board.gapEls.forEach((gap) => {
        gap.classList.remove('reason-gap', 'active');
        gap.querySelector('.rs-gap')?.remove();
      });
      expected.commas = key.commas;
      state.markings[state.sentence] = expected;
      save();
      board.setMarks(expected);
      extra.replaceChildren(result());
      const ruleResult = state.reasonsCorrect == null ? '' : state.reasonsCorrect ? 'Причины указаны верно.' : 'В причинах есть ошибка.';
      extra.appendChild(h(`<div class="explain card"><h3>Разбор</h3><p>${ruleResult}</p>${ex.explain[state.sentence].replace(/^\d+\)\s*/, '').split('\n').map((line) => `<p>${line}</p>`).join('')}</div>`));
      sourceImages(extra);
      const next = ex.keys.map((_, j) => (state.sentence + j + 1) % ex.keys.length)
        .find((i) => state.sessions[i].stage < 5);
      api.foot({ label: next !== undefined ? 'Следующее предложение' : state.reviewAfterRetry ? 'К разбору варианта' : 'Записать ответ', onClick: () => {
        if (next !== undefined) { selectSentence(next); return; }
        state.stage = state.reviewAfterRetry ? 7 : 6;
        delete state.reviewAfterRetry;
        api.feedback(null);
        save();
        show();
      } });
    }

    function finalAnswer() {
      const finished = state.stage === 7;
      panel.innerHTML = finished
        ? '<div class="ap-cur"><b>Разбор варианта</b><small>Выбери любое из пяти предложений.</small></div>'
        : '<div class="ap-cur"><b>В каких предложениях нужна одна запятая?</b><small>Запиши номера без пробелов и запятых.</small></div>';
      if (!finished) {
        const list = h('<ol class="ex-list"></ol>');
        ex.keys.forEach((key, i) => {
          const item = h('<li></li>');
          list.appendChild(item);
          new M.Board(item, key.sent, { marks: solvedMarks(key), readOnly: true, romanBases: true, useLinks: true, editLinks: true, squareRingStarts: key.squareRings, separateBases: key.separateBases });
        });
        host.appendChild(list);
        App.Kit.answerPh(ex.answer, '', { value: state.response, onInput: (value) => { state.response = value; save(); }, digitsOnly: true, revealOnError: true })(extra, api, () => {
          state.stage = 7; save(); drawNav(); api.foot({ label: 'Дальше' });
        });
        return;
      }
      const review = h('<div class="sentence-review" role="group" aria-label="Разобранные предложения"></div>');
      const reviewed = h('<div class="sentence-review-body"></div>');
      host.append(review, reviewed);
      let reviewedBoard;
      const buttons = ex.keys.map((_, i) => {
        const button = h(`<button type="button" class="btn ghost" aria-label="Предложение ${i + 1}">${i + 1}</button>`);
        button.addEventListener('click', () => showReview(i));
        review.appendChild(button);
        return button;
      });
      function showReview(i) {
        const key = ex.keys[i];
        const marks = solvedMarks(key);
        buttons.forEach((button, j) => button.setAttribute('aria-pressed', String(i === j)));
        reviewedBoard?.ro?.disconnect();
        reviewed.replaceChildren();
        reviewedBoard = new M.Board(reviewed, key.sent, { marks, readOnly: true, romanBases: true, useLinks: true, editLinks: true, squareRingStarts: key.squareRings, separateBases: key.separateBases });
        const explanation = h('<p class="tcard"></p>');
        explanation.textContent = ex.explain[i].replace(/^\d+\)\s*/, '');
        reviewed.appendChild(explanation);
        retryButton(reviewed, i);
        sourceImages(reviewed);
      }
      showReview(state.sentence < ex.keys.length ? state.sentence : 0);
      extra.appendChild(h(`<div class="explain card">Ответ: <b>${ex.answer}</b></div>`));
      api.foot({ label: 'Дальше' });
    }
    show();
  }

  App.Practice16 = render;
})();
