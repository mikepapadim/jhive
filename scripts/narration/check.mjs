// From a checkout. Optional live mode needs an otherwise empty local room.
import assert from 'node:assert/strict';
import {setTimeout as delay} from 'node:timers/promises';
import {chromium} from 'playwright-core';

const [readerPort = 'file', roomPort = 'offline', executablePath = '/usr/bin/google-chrome'] = process.argv.slice(2);
function origin(port) {
  assert(/^\d+$/.test(port) && port > 0 && port < 65536, 'invalid port');
  return 'http://127.0.0.1:' + port;
}
const file = new URL('../../docs/inside-jhive.html', import.meta.url).href;
const host = readerPort === 'file' ? null : origin(readerPort);
const server = roomPort === 'offline' ? null : origin(roomPort);

async function until(test, what, timeout = 10000) {
  const end = Date.now() + timeout;
  do {
    if (await test()) return;
    await delay(65);
  } while (Date.now() < end);
  throw Error('Timed out waiting for ' + what);
}

async function players(n) {
  await until(async () => {
    const metrics = await (await fetch(server + '/q/metrics')).text();
    return Number(/^jhive_players ([\d.]+)/m.exec(metrics)?.[1]) === n;
  }, n + ' players');
  console.log('jhive_players', n);
}

const browser = await chromium.launch({executablePath, args: ['--disable-gpu', '--mute-audio', '--disable-features=Vulkan']});
const errors = [], sent = [], lines = [], posts = [], replies = [], sockets = [];
try {
  const page = await browser.newPage({viewport: {width: 320, height: 800}, reducedMotion: 'reduce'});
  page.setDefaultTimeout(7500);
  const el = id => page.locator('#' + id);
  const text = id => el(id).textContent();
  const click = id => el(id).click();
  const fits = async () => assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'overflow');
  const silent = async () => {
    assert.equal(await el('listen').getAttribute('aria-pressed'), 'false');
    assert.equal(await el('sound audio').count(), 0);
    assert(await el('playback').isHidden());
  };
  page.on('pageerror', e => errors.push(e.message));
  page.on('request', request => {
    if (/^https?:/.test(request.url()) && new URL(request.url()).origin !== host) errors.push('Unexpected request');
    if (request.method() === 'POST') posts.push({text: request.postData(), voice: request.headers()['x-jhive-voice'],
      complete: lines.at(-1)?.done === true});
  });
  page.on('websocket', ws => {
    sockets.push(ws.url());
    ws.on('framesent', ({payload}) => sent.push(JSON.parse(payload)));
    ws.on('framereceived', ({payload}) => {
      if (typeof payload !== 'string') return;
      const m = JSON.parse(payload);
      if (m.t === 'say') lines.push(m);
      if (m.t === 'directed') replies.push(m);
    });
  });
  await page.goto(file);
  assert(await el('speaker').isHidden());
  assert.equal(await el('pause').getAttribute('aria-label'), 'Resume motion');
  await el('example').selectOption({index: 1});
  await click('direct button');
  assert.match(await text('answer'), /calm · gold · JAVA/);
  await click('sample');
  await fits();
  assert.equal(posts.length + sockets.length, 0);
  assert(await page.evaluate(() => Array.from(document.images).every(i => i.naturalWidth > 0)));

  // Deliberately break streams. A pause, a later ID or a second "done" must never create a clip.
  const result = await page.evaluate(async () => {
    const heard = [], listener = {};
    let interrupted = 0;
    const c = new Captions(() => {}, x => heard.push(x), () => interrupted++, 25);
    const part = (id, text, done = false, who = listener, chars) => c.receive({id, text, done, chars}, who);
    part(1, 'half');
    part(2, 'new');
    part(1, 'old', true);
    part(2, ' line', true, listener, 8);
    part(2, '', true, listener, 8);
    part(3, 'muted', false, null);
    part(3, '', true, listener, 5);
    part(4, 'changed voice');
    part(4, '', true, {}, 13);
    part(5, 'x'.repeat(513), true);
    part(6, 'abandoned');
    await new Promise(resolve => setTimeout(resolve, 60));
    part(6, '', true, listener, 9);
    part(7, 'another');
    c.reset();
    part(7, '', true, listener, 7);
    part(8, 'old server', true);
    part(9, 'the end', true, listener, 16);
    part(10, '⭐🌌', true, listener, 3);
    return {heard, interrupted};
  });
  assert.deepEqual(result, {heard: ['new line', '⭐🌌'], interrupted: 5});
  console.log('PASS file, reduced motion, logos, UTF-16, missing and repeated end, late join, interruption, voice change');

  // Hold a request open while the listener leaves. No real voice files are needed.
  const cancelled = await page.evaluate(async () => {
    const calls = [];
    window.fetch = (_, {body, signal}) => new Promise(resolve => calls.push({body, signal, resolve}));
    reader.available = true;
    reader.reset();
    reader.listen(true);
    reader.receive({id: 1, text: 'in flight', chars: 9, done: true});
    reader.receive({id: 2, text: 'queued', chars: 6, done: true});
    reader.listen(false);
    reader.listen(true);
    reader.receive({id: 3, text: 'disconnect', chars: 10, done: true});
    reader.receive({id: 4, text: 'incomplete'});
    reader.reset();
    reader.listen(true);
    reader.receive({id: 4, text: 'tail', done: true, chars: 14});
    for (const call of calls) call.resolve(new Response(new Uint8Array(100), {headers: {'Content-Type': 'audio/wav'}}));
    await new Promise(resolve => setTimeout(resolve, 50));
    return calls.map(c => [c.body, c.signal.aborted]);
  });
  assert.deepEqual(cancelled, [['in flight', true], ['disconnect', true]]);
  assert.equal(await el('sound audio').count(), 0);
  assert.equal(await text('state'), 'Listening');
  await page.evaluate(() => {
    window.fetch = async () => new Response(null, {status: 429});
    reader.receive({id: 5, text: 'busy', done: true, chars: 4});
  });
  assert.match(await text('voice-note'), /another tab/);
  assert.equal(await text('caption'), 'busy');
  console.log('PASS late replies, pending queue, interrupted sentence on rejoin and busy reader');

  await page.goto(host || file);
  const voices = host ? (await (await fetch(host + '/voices')).text()).split('\n').filter(Boolean) : [];
  if (voices.length) {
    await el('speaker').waitFor();
    assert.equal(await el('voice option').count(), voices.length);
  } else assert(await el('speaker').isHidden());
  await click('sample');
  await silent();
  assert.equal(posts.length + sockets.length, 0);
  await fits();

  async function clip(action) {
    const pending = page.waitForResponse(r => r.url() === host + '/read', {timeout: 90000});
    await action();
    const response = await pending;
    assert.equal(response.status(), 200);
    const bytes = await response.body();
    assert.equal(bytes.toString('ascii', 0, 4), 'RIFF');
    assert.equal(bytes.readUInt16LE(22), 1);
    assert.equal(bytes.readUInt32LE(24), 24000);
    assert.equal(bytes.readUInt16LE(34), 16);
    assert(bytes.length > 44 && bytes.subarray(44).some(b => b !== 0));
    await until(async () => {
      if (await el('play').isVisible()) await click('play');
      return page.evaluate(() => document.querySelector('#sound audio')?.currentTime > .05);
    }, 'playing audio');
    console.log('WAV mono 24 kHz', (bytes.length - 44) / 48000, 's, synthesis', response.headers()['x-synthesis-ms'], 'ms');
  }

  if (voices.length) {
    await el('voice').selectOption(String(voices.length - 1));
    await click('listen');
    await clip(() => click('sample'));
    assert.equal(posts[0].voice, String(voices.length - 1));
    assert.equal(posts[0].text, await text('caption'));
    await fits();
    await click('listen');
    await silent();
    await el('voice').selectOption('0');
    console.log('PASS opt in, voice selection, sample, immediate mute');
  }
  await page.setViewportSize({width: 1366, height: 900});
  if (server) {
    const join = async () => {
      await el('port').fill(roomPort);
      await click('connect button');
      await players(1);
      await until(async () => (await text('source')).includes('1 player') && !!await text('jvm') &&
        (await text('telemetry')).includes('frames/s'), 'frames and JVM');
      await until(async () => ['off', 'ready', 'failed'].includes(await text('director')), 'model status', 90000);
      console.log(await text('engine'), await text('model'), await text('telemetry'));
      assert.match(await text('engine'), /^[CG]PU · .*particles$/);
      assert.match(await text('jvm'), /JDK .*heap/);
    };
    await players(0);
    await join();
    assert.equal(sockets.length, 1);
    assert.equal(sent.length, 0);
    await click('still');
    await click('pause');
    await el('sky').press('ArrowRight');
    await until(() => sent.at(-1)?.active === false, 'cursor up');
    assert(sent.some(m => m.t === 'move' && m.down && m.active));
    const before = posts.length;
    if (await text('director') === 'ready') {
      await click('direct button');
      await until(() => replies.length, 'director reply', 65000);
      const {scene, ms} = replies[0];
      await until(async () => await text('time') === ms + ' ms', 'displayed time');
      assert((await text('answer')).includes([scene.mood, scene.palette, scene.text].filter(Boolean).join(' · ')));
      assert((await text('result')).includes(scene.palette));
      console.log('directed', scene, ms, 'ms');
      if (voices.length) {
        await click('listen');
        await clip(() => click('introduce button'));
        await until(async () => await text('state') === 'Listening', 'playback end', 60000);
      } else {
        await click('introduce button');
        await until(() => lines.at(-1)?.done, 'complete caption', 60000);
      }
      const caption = lines.map(m => m.text).join('');
      assert(caption && lines.every(m => m.id === lines[0].id));
      assert.equal(lines.filter(m => m.done).length, 1);
      assert.equal(lines.at(-1).chars, caption.length);
      assert.equal(await text('caption'), caption);
      assert.deepEqual(posts.slice(before), voices.length ? [{text: caption, voice: '0', complete: true}] : []);
      console.log('say', lines.length - 1, 'fragments, one done, speech requests', posts.length - before);
      assert.deepEqual(sent.filter(m => m.t !== 'move'), [{t: 'chat', text: 'Spin like a galaxy'}, {t: 'name', name: 'Ada'}]);
    } else {
      assert.equal(await text('director'), 'off');
      assert(await el('direct button').isDisabled() && await el('introduce button').isDisabled());
      assert.equal(posts.length, before);
      console.log('PASS director off, live cursor');
    }
    await fits();
    await click('leave');
    await players(0);
    await silent();
    await join();
    assert.equal(sockets.length, 2);
    await silent();
    await page.close();
    await players(0);
    console.log('PASS one socket per visit, leave, rejoin and close');
  }
  assert.deepEqual(errors, []);
} finally {
  await browser.close();
}
