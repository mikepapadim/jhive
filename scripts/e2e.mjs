// Checks the whole demo with two real browsers against a running jHive, on the GPU or the CPU, with learning on.
// Usage: npm i --no-save playwright-core && node scripts/e2e.mjs [url] [chrome]
import {chromium} from 'playwright-core';

const url = process.argv[2] ?? 'http://localhost:8080';
const executablePath = process.argv[3] ?? '/usr/bin/google-chrome';
const HEART = 10, LESSONS = 5, MIN_FPS = 10, BUDGET = 90_000;
const started = Date.now();
const seconds = () => ((Date.now()-started)/1000).toFixed(1).padStart(5);
let failures = 0;

class Skip extends Error {}
async function check(name, body) {
  try {
    const result = await body();
    console.log(`${seconds()} s  ok    ${name}: ${result}`);
  } catch (e) {
    if (!(e instanceof Skip)) failures++;
    console.log(`${seconds()} s  ${e instanceof Skip ? 'skip' : 'FAIL'}  ${name}: ${e.message.split('\n')[0]}`);
  }
}
function expect(condition, message) { if (!condition) throw new Error(message); }
const sleep = ms => new Promise(done => setTimeout(done, ms));
async function until(condition, timeout, message) {
  for (const end = Date.now()+timeout; Date.now() < end; await sleep(50)) {
    const value = await condition();
    if (value) return value;
  }
  throw new Error(`${message} within ${timeout/1000} s`);
}

// A browser with one page, which keeps the latest message of each type, all scenes, and the names drawn beside cursors.
async function visitor(name) {
  // Software rendering, so that the result does not depend on this machine's display or driver.
  const browser = await chromium.launch({executablePath, args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader']});
  const page = await browser.newPage({viewport: {width: 960, height: 540}});
  const v = {name, browser, page, last: {}, scenes: [], guesses: [], errors: []};
  page.on('pageerror', e => v.errors.push(e.message.split('\n')[0]));
  page.on('websocket', socket => socket.on('framereceived', ({payload}) => {
    if (typeof payload !== 'string') return;
    const m = JSON.parse(payload);
    v.last[m.t] = m;
    if (m.t === 'scene') v.scenes.push(m.scene);
    if (m.t === 'guess' && m.player === v.last.hello?.id) v.guesses.push(m.probabilities);
  }));
  await page.addInitScript(() => {
    // Software rendering would take the cores that a CPU swarm needs, so draw less often. Receiving is unaffected.
    window.requestAnimationFrame = draw => setTimeout(() => draw(performance.now()), 200);
    window.drawnNames = new Set();
    const fillText = CanvasRenderingContext2D.prototype.fillText;
    CanvasRenderingContext2D.prototype.fillText = function (text, ...rest) { window.drawnNames.add(text); return fillText.call(this, text, ...rest); };
  });
  await page.goto(`${url}/?name=${encodeURIComponent(name)}`);
  await page.addStyleTag({content: '* { backdrop-filter: none !important }'});
  return v;
}

/** Draws a heart and returns the class probabilities the network answers with. */
async function drawHeart({page, guesses}) {
  const before = guesses.length, size = 110;
  await page.keyboard.press('3');
  for (let i = 0; i <= 44; i++) {
    const t = i/44*2*Math.PI;
    await page.mouse.move(470+size*Math.sin(t)**3, 270-size*(13*Math.cos(t)-5*Math.cos(2*t)-2*Math.cos(3*t)-Math.cos(4*t))/16);
    if (i === 0) await page.mouse.down();
    await page.waitForTimeout(12);
  }
  await page.mouse.up();
  return until(() => guesses[before], 10_000, 'no guess for the drawing');
}
const best = p => p.indexOf(Math.max(...p));
/** Waits until the network has done this many training steps, or has nothing left to learn. */
const trained = ({last}, steps) => until(() => {
  expect(last.brain?.state !== 'failed', 'the learner stopped, see the server log');
  return last.brain?.state === 'ready' || last.brain?.steps >= steps;
}, 20_000, `the network did not reach step ${steps}`);

const visitors = [];
async function run() {
  await check('pages open', async () => {
    for (const name of ['Ada', 'Grace']) visitors.push(await visitor(name));
    const engine = await until(() => visitors[0].last.engine?.state === 'live' && visitors[0].last.engine, 30_000, 'the swarm is not live');
    return `${engine.device}, ${engine.particles} particles`;
  });
  if (failures) return;
  const [ada, grace] = visitors;

  await check("each sees the other's cursor name", async () => {
    await ada.page.mouse.move(300, 200);
    await grace.page.mouse.move(600, 300);
    for (const [viewer, other] of [[ada, grace], [grace, ada]]) {
      await until(() => viewer.page.evaluate(name => window.drawnNames.has(name), other.name), 5000, `${viewer.name} does not see ${other.name}`);
    }
    return 'Ada sees Grace, Grace sees Ada';
  });

  // After the cursors have moved, because their pull is part of the work.
  await check(`both receive at least ${MIN_FPS} frames/s`, async () => {
    await sleep(1500);
    const samples = visitors.map(() => []);
    for (let i = 0; i < 4; i++) {
      await sleep(1000);
      for (const [k, v] of visitors.entries()) samples[k].push(Number(await v.page.locator('#s-fps').textContent()));
    }
    const rates = samples.map(s => s.reduce((a, b) => a+b)/s.length);
    const text = rates.map((r, k) => `${visitors[k].name} ${r.toFixed(1)}`).join(', ');
    expect(rates.every(r => r >= MIN_FPS), text);
    return text;
  });

  await check('X-ray shows Java source and closes with Escape', async () => {
    const {page} = ada, open = () => page.evaluate(() => document.getElementById('xray').open);
    await page.keyboard.press('x');
    const source = await until(() => page.locator('#x-java').textContent(), 5000, 'no Java source');
    expect(await open(), 'the X-ray view is not open');
    expect(/static void step\(KernelContext/.test(source), 'the source does not contain the step kernel');
    await page.keyboard.press('Escape');
    await until(async () => !await open(), 2000, 'still open after Escape');
    return `${source.split('\n').length} lines`;
  });

  await check('a drawing produces a guess', async () => {
    await trained(ada, 1);
    const p = await drawHeart(ada);
    const button = ada.page.locator('#classes button.best');
    await button.waitFor({timeout: 2000});
    return `${(await button.getAttribute('aria-label')).slice(10)}, ${(Math.max(...p)*100).toFixed(0)}%`;
  });

  await check('teaching makes the network recognise a heart', async () => {
    expect(ada.guesses.length, 'needs a guess first');
    for (let lesson = 1; lesson <= LESSONS; lesson++) {
      const steps = ada.last.brain.steps;
      await ada.page.locator('#classes button').nth(HEART).click({timeout: 2000});
      await until(() => ada.last.brain.steps > steps, 5000, 'the lesson did not start');
      await trained(ada, steps+120);
      const p = await drawHeart(ada);
      if (best(p) === HEART) return `${(p[HEART]*100).toFixed(0)}% after ${lesson} lesson${lesson > 1 ? 's' : ''}`;
    }
    throw new Error(`not recognised after ${LESSONS} lessons`);
  });

  await check('everyone sees the same drawing before and after a lesson', async () => {
    const again = await until(() => grace.last.again, 5000, 'no second look');
    if (again.label !== HEART) throw new Error(`about class ${again.label}`);
    if (best(again.probabilities) !== HEART) throw new Error('the lesson did not help');
    return `heart ${(again.before[HEART]*100).toFixed(1)}% before, ${(again.probabilities[HEART]*100).toFixed(1)}% now`;
  });

  await check('the network imagines a digit', async () => {
    const known = await until(() => ada.last.brain?.imagines?.length && ada.last.brain.imagines, 60_000, 'it is not ready to imagine');
    const before = grace.last.imagined;
    // A click answers what the last drawing was, until that question expires.
    await ada.page.locator('#classes button[aria-label^=Imagine]').first().waitFor({timeout: 20_000});
    await ada.page.locator('#classes button').nth(known.at(-1)).click();
    await until(() => grace.last.imagined !== before, 10_000, 'nothing imagined');
    if (grace.last.imagined.label !== known.at(-1)) throw new Error(`imagined class ${grace.last.imagined.label}`);
    return `class ${known.at(-1)} of ${known.length} known`;
  });
  await check('the small GPT learns to write', async () => {
    if (!ada.last.brain.writes) return 'skipped: it needs a GPU';
    await ada.page.evaluate(() => { const s = new WebSocket(`ws://${location.host}/hive`); s.onopen = () => s.send('{"t":"write"}'); });
    await until(() => grace.last.writes?.done, 45_000, 'it did not finish');
    return JSON.stringify(grace.last.writes.text.trim().slice(0, 60));
  });
  await check('the tour starts, and a key ends it', async () => {
    const caption = () => ada.page.locator('#caption').textContent();
    await ada.page.locator('#tour').click();
    await ada.page.waitForFunction(() => document.getElementById('caption').textContent, null, {timeout: 5000});
    const text = await caption();
    await ada.page.keyboard.press('Shift');
    await ada.page.waitForFunction(() => !document.getElementById('caption').textContent, null, {timeout: 5000});
    return text;
  });
  await check('a chat command changes the scene', async () => {
    const llm = ada.last.llm?.state;
    if (llm !== 'ready') throw new Skip(`the LLM is not ready (${llm})`);
    // Not just any change: an earlier scene may end meanwhile.
    const before = grace.last.directed;
    await ada.page.locator('#chat-text').fill('write JAVA in gold');
    await ada.page.locator('#chat-text').press('Enter');
    await until(() => grace.last.directed !== before, 15_000, 'no answer from the LLM');
    const {scene, ms} = grace.last.directed, wanted = JSON.stringify(scene);
    if (scene.text !== 'JAVA' || scene.palette !== 'gold') throw new Error(`the LLM answered ${wanted}`);
    if (!grace.scenes.some(s => JSON.stringify(s) === wanted)) throw new Error('Grace did not get the scene');
    return `Grace got ${wanted} after ${ms} ms`;
  });

  await check('no page errors', async () => {
    const errors = visitors.flatMap(v => v.errors.map(e => `${v.name}: ${e}`));
    expect(!errors.length, errors.join('; '));
    return 'none';
  });
}

const late = sleep(BUDGET).then(() => { failures++; console.log(`${seconds()} s  FAIL  took longer than ${BUDGET/1000} s`); });
await Promise.race([run(), late]);
await Promise.all(visitors.map(v => v.browser.close().catch(() => {})));
console.log(failures ? `${failures} failed` : 'All checks passed');
process.exit(failures ? 1 : 0);
