// Run from a checkout. An optional port adds a check against an otherwise empty jHive.
import assert from 'node:assert/strict';
import {setTimeout as delay} from 'node:timers/promises';
import {chromium} from 'playwright-core';

const [port = 'offline', executablePath = '/usr/bin/google-chrome'] = process.argv.slice(2);
assert(port === 'offline' || (/^\d+$/.test(port) && port > 0 && port < 65536), 'invalid port');
const url = new URL('./index.html', import.meta.url).href;
const browser = await chromium.launch({executablePath, args: ['--disable-gpu', '--mute-audio', '--disable-features=Vulkan']});
const errors = [], sent = [], replies = [], sockets = [];
const views = ['galaxy', 'sketch', 'prompt', 'orbit'];

async function open() {
  const page = await browser.newPage({viewport: {width: 1366, height: 850}, reducedMotion: 'reduce'});
  page.setDefaultTimeout(8000);
  page.on('pageerror', e => errors.push(e.message));
  page.on('request', r => { if (/^https?:/.test(r.url())) errors.push('unexpected ' + r.url()); });
  page.on('websocket', ws => {
    sockets.push(ws.url());
    ws.on('framesent', ({payload}) => sent.push(JSON.parse(payload)));
    ws.on('framereceived', ({payload}) => {
      if (typeof payload !== 'string') return;
      const m = JSON.parse(payload);
      if (m.t === 'directed') replies.push(m);
    });
  });
  await page.goto(url);
  return page;
}

async function players(n) {
  for (let i = 0; i < 50; i++) {
    const metrics = await (await fetch('http://127.0.0.1:' + port + '/q/metrics')).text();
    if (Number(/^jhive_players ([\d.]+)/m.exec(metrics)?.[1]) === n) {
      console.log('jhive_players', n);
      return;
    }
    await delay(120);
  }
  throw Error('Expected ' + n + ' players');
}

async function join(page) {
  await page.click('#connection');
  await page.fill('#port', port);
  await page.click('#start button');
  await page.waitForSelector('#source[data-on]');
  assert.equal(sockets.at(-1), 'ws://127.0.0.1:' + port + '/hive');
}

// Reduced motion makes all four first actions render a still immediately.
// Wait two animation frames to allow a paint. No network or model time is included.
async function measure(page) {
  console.log('Chromium', browser.version(), '1366x850, reduced motion');
  for (const [view, selector] of Object.entries({
    galaxy: '#type button', sketch: '#light', prompt: '#direct button', orbit: '#circle'
  })) {
    const times = await page.evaluate(async ({view, selector}) => {
      const frame = () => new Promise(resolve => requestAnimationFrame(resolve));
      const times = [];
      for (let i = 0; i < 5; i++) {
        document.querySelector('nav [data-view=' + view + ']').click();
        if (view === 'sketch') document.querySelector('#fox').click();
        await frame();
        const t = performance.now();
        document.querySelector(selector).click();
        await frame();
        await frame();
        times.push(Math.round(performance.now() - t));
      }
      return times;
    }, {view, selector});
    console.log(view, times, 'median', times.toSorted((a, b) => a - b)[2], 'ms');
  }
}

try {
  const page = await open();
  const view = id => page.click('nav [data-view=' + id + ']');
  const fits = async () => assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  assert.equal(await page.getAttribute('#pause', 'aria-label'), 'Resume motion');
  await measure(page);
  await view('galaxy');
  await page.fill('#word', '??');
  assert(!await page.locator('#word').evaluate(input => input.checkValidity()));
  await page.fill('#word', 'JAVA');
  await page.press('#word', 'Enter');
  assert.equal(await page.textContent('#type button'), 'Release stars');
  await page.click('#type button');
  await page.press('#sky', 'ArrowLeft');
  await view('sketch');
  await page.click('#clear');
  for (const key of ['Space', 'ArrowRight', 'ArrowDown', 'Space', 'Enter']) await page.press('#sky', key);
  assert.equal(await page.textContent('#light'), 'Return to drawing');
  await page.click('#undo');
  assert(await page.isDisabled('#light'));
  await view('prompt');
  await page.selectOption('#example', {index: 1});
  await page.click('#direct button');
  assert.equal(await page.textContent('#answer'), 'Scripted · calm · gold · JAVA');
  await view('orbit');
  await page.click('#push');
  assert.equal(await page.textContent('#circle'), 'Step through orbit');
  await page.emulateMedia({reducedMotion: 'no-preference'});
  await page.getByText('Start orbit', {exact: true}).waitFor();
  await page.click('#circle');
  assert.equal(await page.textContent('#circle'), 'Stop orbit');
  await page.click('#pause');
  for (const width of [320, 390, 768, 1024, 1366]) {
    await page.setViewportSize({width, height: 850});
    for (const id of views) {
      await view(id);
      await fits();
    }
  }
  await page.click('#connection');
  await page.keyboard.press('Escape');
  assert.deepEqual(sockets, []);
  assert.deepEqual(errors, []);
  console.log('Offline OK, keyboard, reduced motion, 320–1366 px, no HTTP or WebSocket');

  if (port !== 'offline') {
    await players(0);
    await view('prompt');
    await join(page);
    await players(1);
    await page.waitForFunction(() => /is off|failed to load|Send a prompt/.test(document.querySelector('#prompt-info').textContent),
      undefined, {timeout: 60000});
    const ready = await page.isEnabled('#direct button');
    console.log(await page.textContent('#context'), await page.textContent('#prompt-info'));
    assert(ready || (await page.textContent('#prompt-info')).includes('is off'));
    await page.setViewportSize({width: 320, height: 800});
    await page.click('#still');
    await fits();
    await view('galaxy');
    await page.click('#type button');
    assert.equal(await page.isVisible('#send-word'), ready);
    assert.deepEqual(sent, []);
    if (ready) {
      await page.click('#send-word');
      await page.waitForFunction(() => document.querySelector('#answer').textContent.endsWith(' ms'), undefined, {timeout: 60000});
      assert.deepEqual(sent, [{t: 'chat', text: 'Write JAVA in gold'}]);
      assert.equal(replies.length, 1);
      console.log('Room response', replies[0]);
      const {scene, ms} = replies[0];
      assert.equal(await page.textContent('#answer'), [scene.mood, scene.palette, scene.text, ms + ' ms'].filter(Boolean).join(' · '));
    }
    await page.setViewportSize({width: 1366, height: 850});
    await view('sketch');
    await page.click('#fox');
    await page.click('#light');
    assert.equal(sent.length, ready ? 1 : 0);
    const other = await open();
    await join(other);
    await players(2);
    await page.click('#send-drawing');
    await other.getByText(/2 players/).waitFor();
    assert.equal(sent.filter(m => m.t === 'doodle').length, 1);
    assert.equal(sent.at(-1).strokes.length, 7);
    await page.click('#circle');
    await delay(400);
    assert(sent.at(-2).active && sent.at(-2).push);
    assert.deepEqual(sent.at(-1), {t: 'move', active: false});
    await other.close();
    await players(1);
    for (const id of views) await view(id);
    assert.equal(sockets.length, 2);
    await page.click('#connection');
    await players(0);
    await join(page);
    await players(1);
    await page.close();
    await players(0);
    assert.equal(sockets.length, 3);
    assert.deepEqual(errors, []);
    console.log('Live OK, explicit sharing, one socket per player, release, disconnect and rejoin');
  }
} finally {
  await browser.close();
}
