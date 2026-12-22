// Use a disposable loopback jHive. This sends exactly one real lesson.
import assert from 'node:assert/strict';
import {mkdir, writeFile} from 'node:fs/promises';
import {join as path} from 'node:path';
import {setTimeout as delay} from 'node:timers/promises';
import {chromium} from 'playwright-core';

const [port = '18217', executablePath = '/usr/bin/google-chrome', output] = process.argv.slice(2);
assert(/^\d+$/.test(port) && port > 0 && port < 65536, 'invalid port');
const url = new URL('./teach.html', import.meta.url).href;
const base = 'http://127.0.0.1:' + port;

async function players(n) {
  for (let i = 0; i < 50; i++) {
    const metrics = await (await fetch(base + '/q/metrics')).text();
    if (Number(/^jhive_players ([\d.]+)/m.exec(metrics)?.[1]) === n) {
      console.log('jhive_players', n);
      return;
    }
    await delay(120);
  }
  throw Error('Expected ' + n + ' players in an isolated test room');
}

await players(0);
const browser = await chromium.launch({executablePath, args: ['--disable-gpu', '--mute-audio', '--disable-features=Vulkan']});
try {
  const page = await browser.newPage({viewport: {width: 390, height: 844}, reducedMotion: 'reduce'});
  if (output) await mkdir(output, {recursive: true});
  const capture = name => output && page.screenshot({path: path(output, name + '.png'), fullPage: true});
  page.setDefaultTimeout(10000);
  const errors = [], sent = [], replies = [], sockets = [], events = [];
  let classes, started, steps;
  page.on('pageerror', e => errors.push(e.message));
  page.on('request', r => { if (/^https?:/.test(r.url())) errors.push('unexpected ' + r.url()); });
  page.on('websocket', ws => {
    sockets.push(ws.url());
    ws.on('framesent', ({payload}) => {
      const t = JSON.parse(payload).t;
      if (t === 'teach') started = performance.now();
      sent.push(payload);
      events.push('→' + t);
    });
    ws.on('framereceived', ({payload}) => {
      if (typeof payload !== 'string') return;
      const m = JSON.parse(payload);
      if (m.t === 'hello') classes = m.classes;
      if (m.t === 'taught') events.push('←taught');
      if (m.t === 'brain' && m.state === 'ready' && m.steps !== steps) {
        events.push('←ready');
        console.log('ready at step', m.steps);
        steps = m.steps;
      }
      if (m.t === 'guess') {
        const p = m.probabilities;
        const top = p.indexOf(Math.max(...p));
        events.push('←guess');
        replies.push(m);
        console.log('guess', classes[top], p[top], 'heart', p[classes.indexOf('heart')], 'features', m.maps.length);
        if (replies.length === 2) console.log('teach to replay answer', Math.round(performance.now() - started), 'ms');
      }
    });
  });
  const click = id => page.locator('#' + id).click();
  const fits = async () => assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  const waitFor = (name, timeout = 15000) => page.getByRole('button', {name, exact: true}).waitFor({timeout});
  const join = async () => {
    await page.fill('#port', port);
    await click('connect button');
    await players(1);
    await waitFor('Ask for a guess', 420000);
  };
  const key = name => page.press('#pad', name);
  await page.goto(url);
  await fits();
  await capture('open');
  await click('clear');
  assert(await page.isDisabled('#undo'));
  for (const k of ['Space','ArrowRight','ArrowDown','Space']) await key(k);
  assert(await page.isEnabled('#undo'));
  await click('undo');
  assert(await page.isDisabled('#undo'));
  await click('heart');
  assert.deepEqual(sockets, []);
  await join();
  assert.deepEqual(sent, []);
  assert.deepEqual(sockets, ['ws://127.0.0.1:' + port + '/hive']);
  await click('action');
  await waitFor('Teach and replay');
  await fits();
  assert.equal(await page.inputValue('#target'), String(classes.indexOf('heart')));
  assert.equal(await page.textContent('#pause'), 'Play');
  assert.equal(replies.length, 1);
  assert.equal(sent.length, 1);
  await page.locator('[data-view=maps]').click();
  await capture('before');
  const before = steps;
  await page.setViewportSize({width: 1366, height: 850});
  await click('action');
  await waitFor('Try a fresh drawing', 240000);
  await fits();
  assert(steps > before);
  assert.equal(replies.length, 2);
  assert.equal(sent.length, 3);
  assert.deepEqual(JSON.parse(sent[1]), {t: 'teach', label: classes.indexOf('heart')});
  assert.equal(sent[2], sent[0], 'replay changed the original strokes');
  for (const expected of ['←taught', '←ready']) {
    assert(events.lastIndexOf(expected) > events.indexOf('→teach'));
    assert(events.lastIndexOf(expected) < events.lastIndexOf('→doodle'));
  }
  assert.equal(await page.locator('#maps canvas').count(), 16);
  for (const [i, id] of ['before','after'].entries()) {
    const p = replies[i].probabilities;
    assert.equal(await page.textContent('#' + id + ' strong'), classes[p.indexOf(Math.max(...p))]);
    const displayed = await page.locator('#' + id + ' .track div').evaluate(e => parseFloat(e.style.width));
    assert(Math.abs(displayed - p[classes.indexOf('heart')] * 100) < .001);
  }
  console.log(await page.textContent('#title'), await page.textContent('#delta'));
  await capture('compare');
  await click('difference');
  assert.equal(await page.textContent('#maps section:first-child b'), 'Weaker after teaching');
  await capture('changes');
  await click('difference');
  await page.setViewportSize({width: 390, height: 844});
  await fits();
  await capture('compare-mobile');
  await click('difference');
  await fits();
  await capture('changes-mobile');
  await click('action');
  assert(await page.isDisabled('#action'));
  assert(await page.isHidden('#heart'));
  // Pixel heart. Start at the bottom, step up the left edge, round the lobes and step back down.
  const directions = {U: 'ArrowUp', D: 'ArrowDown', L: 'ArrowLeft', R: 'ArrowRight', X: 'Space'};
  const lobes = 'UUUUU' + 'RURU' + 'RRRR' + 'DRDRDRRURURU' + 'RRRR' + 'DRDR' + 'DDDDD';
  const pathKeys = 'D'.repeat(8) + 'X' + 'LU'.repeat(8) + 'L' + lobes + 'L' + 'DL'.repeat(8) + 'X';
  for (const k of pathKeys) await key(directions[k]);
  await click('action');
  await page.waitForSelector('#fresh');
  await fits();
  assert.equal(replies.length, 3);
  assert.equal(sent.length, 4);
  assert.equal(JSON.parse(sent[3]).t, 'doodle');
  assert.notEqual(sent[0], sent[3]);
  console.log(await page.textContent('#fresh'), events.join(' '));
  await page.locator('[data-view=pad]').click();
  await capture('fresh');
  if (output) await writeFile(path(output, 'lesson.json'), JSON.stringify({
    classes, before, steps, events, drawings: [sent[0], sent[3]].map(s => JSON.parse(s).strokes),
    answers: replies.map(({probabilities, maps}) => ({probabilities, maps}))
  }));
  await click('leave');
  await players(0);
  assert(await page.isHidden('#scores'));
  await join();
  assert(await page.isHidden('#scores'));
  assert.equal(sent.length, 4);
  await page.close();
  await players(0);
  assert.deepEqual(errors, []);
  console.log('PASS one lesson, one identical replay, new sketch, no second teach, leave and rejoin');
} finally {
  await browser.close();
}
