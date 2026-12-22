// Optional check with an otherwise empty local jHive. See docs/voice-llm.md.
import assert from 'node:assert/strict';
import {setTimeout as delay} from 'node:timers/promises';
import {chromium} from 'playwright-core';

const [voicePort = '18211', roomPort = '18210', executablePath = '/usr/bin/google-chrome'] = process.argv.slice(2);
for (const port of [voicePort, roomPort]) assert(/^\d+$/.test(port) && port > 0 && port < 65536, 'invalid port');

async function until(test, what, timeout = 12000) {
  const end = Date.now() + timeout;
  do {
    if (await test()) return;
    await delay(80);
  } while (Date.now() < end);
  throw new Error('Timed out waiting for ' + what);
}

async function players(expected) {
  await until(async () => {
    const metrics = await (await fetch('http://127.0.0.1:' + roomPort + '/q/metrics')).text();
    return Number(/^jhive_players ([\d.]+)/m.exec(metrics)?.[1]) === expected;
  }, expected + ' players');
  console.log('jhive_players', expected);
}

await players(0);
const browser = await chromium.launch({executablePath, args: ['--disable-gpu', '--mute-audio', '--disable-features=Vulkan']});
try {
  const page = await browser.newPage({viewport: {width: 320, height: 800}, reducedMotion: 'reduce'});
  const el = id => page.locator('#' + id);
  const text = id => el(id).textContent();
  const click = id => el(id).click({timeout: 5000});
  const fits = async () => assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'overflow');
  const posts = [], errors = [], scenes = [];
  let sockets = 0;
  page.on('pageerror', error => errors.push(error.message));
  page.on('request', r => { if (r.method() === 'POST') posts.push(r); });
  page.on('websocket', ws => {
    sockets++;
    ws.on('framereceived', ({payload}) => {
      if (typeof payload !== 'string') return;
      const message = JSON.parse(payload);
      if (message.t === 'scene') scenes.push(message.scene);
    });
  });
  const url = 'http://127.0.0.1:' + voicePort;
  const {voice} = await (await page.request.get(url + '/status')).json();
  await page.goto(url);
  await until(async () => await text('model') === (voice ? 'LFM3-Omni · CPU' : 'Captions only'), 'local model status');
  assert.equal(await el('pause').getAttribute('aria-label'), 'Resume motion');
  await page.locator('[data-example="2"]').press('Enter');
  await fits();
  assert.equal(sockets, 0);
  await el('port').fill(roomPort);
  await click('connect');
  await players(1);
  await until(async () => (await text('source')).includes('1 player') && scenes.length > 0, 'live frames');
  await fits();
  assert.equal(sockets, 1);
  if (voice) {
    await until(() => el('send').isEnabled(), 'room director', 60000);
    await page.setViewportSize({width: 1280, height: 800});
    await click('pause');
    const before = scenes.length;
    await click('send');
    await until(() => scenes.length > before && scenes.at(-1).mood === 'vortex', 'new galaxy scene', 60000);
    console.log('room scene', scenes.at(-1));
    assert.equal(posts.length, 0, 'unexpected automatic generation');
    const response = page.waitForResponse(r => r.url() === url + '/speak', {timeout: 65000});
    await click('speak');
    const reply = await (await response).json();
    assert.deepEqual(posts[0].postDataJSON(), scenes.at(-1));
    assert(reply.caption && reply.wav && reply.firstAudioMs >= 0 && reply.totalMs >= reply.firstAudioMs);
    const wav = Buffer.from(reply.wav, 'base64');
    assert.equal(wav.toString('ascii', 0, 4), 'RIFF');
    assert.equal(wav.toString('ascii', 8, 12), 'WAVE');
    assert.equal(wav.readUInt32LE(24), 24000);
    await until(() => el('audio').evaluate(a => !a.paused && a.currentTime > 0), 'audio playback');
    assert.equal(await text('caption'), reply.caption);
    console.log(reply.caption, {firstAudioMs: reply.firstAudioMs, totalMs: reply.totalMs, wavBytes: wav.length,
      seconds: await el('audio').evaluate(a => a.duration)});
    await click('speak');
    await click('replay');
    await until(() => el('audio').evaluate(a => !a.paused && a.currentTime > 0), 'replay');
    await click('speak');
    assert.equal(posts.length, 1, 'replay requested fresh inference');
    await click('speak');
    await until(() => posts.length === 2, 'second generation');
    await delay(150);
  } else {
    assert(await el('speak').isHidden());
    assert((await text('caption')).includes(scenes.at(-1).palette));
    assert.equal(posts.length, 0);
    console.log('captions only', await text('caption'));
  }
  await click('connect');
  await players(0);
  if (voice) await until(() => posts.some(r => r.url() === url + '/cancel'), 'cancellation');
  await click('connect');
  await players(1);
  await until(async () => (await text('source')).includes('1 player'), 'reconnection');
  assert.equal(sockets, 2);
  assert(await el('audio').evaluate(a => a.paused && !a.src));
  assert(await el('download').isHidden());
  assert.deepEqual(errors, []);
} finally {
  await browser.close();
  await players(0);
}
console.log('PASS');
