// Records docs/demo.gif from a running jHive: four real browsers, one shared swarm.
// Usage: npm i --no-save playwright-core && node scripts/record.mjs [url] [chrome]   (needs ffmpeg)
import {chromium} from 'playwright-core';
import {execFileSync} from 'node:child_process';
import {mkdtempSync, writeFileSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';

const url = process.argv[2] ?? 'http://localhost:8080';
const dir = mkdtempSync(join(tmpdir(), 'jhive-'));
const browser = await chromium.launch({executablePath: process.argv[3] ?? '/usr/bin/google-chrome', args: ['--use-angle=gl', '--enable-gpu', '--ignore-gpu-blocklist']});
const pages = {};
for (const name of ['Ada', 'Grace', 'Duke', 'Alan']) {
  pages[name] = await browser.newPage({viewport: {width: 1280, height: 720}});
  await pages[name].goto(`${url}/?name=${name}`);
}
const {Ada, Grace, Duke, Alan} = pages;
const wait = ms => Ada.waitForTimeout(ms);
await Ada.waitForFunction(() => document.getElementById('brain-state').textContent.startsWith('trained'), null, {timeout: 60000});

// Someone circling with the button held down.
async function orbit(page, cx, cy, r, ms, direction = 1) {
  const start = Date.now();
  await page.mouse.move(cx+r, cy); await page.mouse.down();
  while (Date.now()-start < ms) {
    const a = (Date.now()-start)/450*direction;
    await page.mouse.move(cx+Math.cos(a)*r, cy+Math.sin(a)*r*.8); await page.waitForTimeout(30);
  }
  await page.mouse.up();
  await page.mouse.move(cx, cy);
}
async function heart(cx, cy, size) {
  await Ada.keyboard.press('3');
  for (let i = 0; i <= 44; i++) {
    const t = i/44*2*Math.PI, x = cx+size*Math.sin(t)**3, y = cy-size*(13*Math.cos(t)-5*Math.cos(2*t)-2*Math.cos(3*t)-Math.cos(4*t))/16;
    await Ada.mouse.move(x, y);
    if (i === 0) await Ada.mouse.down();
    await wait(16);
  }
  await Ada.mouse.up();
}
async function say(text) {
  await Ada.locator('#chat-text').click();
  await Ada.keyboard.type(text, {delay: 38}); await Ada.keyboard.press('Enter');
}

const frames = [];
const cdp = await Ada.context().newCDPSession(Ada);
cdp.on('Page.screencastFrame', f => {
  frames.push([f.metadata.timestamp, Buffer.from(f.data, 'base64')]);
  cdp.send('Page.screencastFrameAck', {sessionId: f.sessionId}).catch(() => {});
});
await cdp.send('Page.startScreencast', {format: 'jpeg', quality: 95, everyNthFrame: 2});

await Promise.all([orbit(Grace, 400, 330, 90, 2800), orbit(Duke, 830, 400, 110, 2800, -1), orbit(Alan, 620, 200, 60, 2400)]);
await heart(600, 360, 150);
await wait(2000);
await Ada.locator('#classes button').nth(10).click();
await wait(1500);
await heart(560, 340, 120);
await wait(2000);
console.log('second heart recognised:', await Ada.locator('#classes button').nth(10).evaluate(b => b.classList.contains('best')));
await say('spin like a pink galaxy');
await wait(3600);
await say('collapse into a black hole');
await wait(4200);
await Ada.locator('#xray-open').click();
await wait(2600);
await Ada.keyboard.press('Escape');
await say('write JAVA in gold');
await wait(4200);
await cdp.send('Page.stopScreencast');
await browser.close();

let list = '';
frames.forEach(([t, data], i) => {
  const file = join(dir, `${i}.jpg`);
  writeFileSync(file, data);
  list += `file '${file}'\nduration ${Math.max(.01, (frames[i+1]?.[0] ?? t+.07)-t).toFixed(4)}\n`;
});
writeFileSync(join(dir, 'list.txt'), list);
const input = ['-y', '-loglevel', 'error', '-f', 'concat', '-safe', '0', '-i', join(dir, 'list.txt')];
execFileSync('ffmpeg', [...input, '-vf', 'fps=30', '-c:v', 'libx264', '-crf', '20', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', 'docs/demo.mp4']);
execFileSync('ffmpeg', [...input, '-vf', 'fps=10,scale=680:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=96:stats_mode=full[p];[b][p]paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle', 'docs/demo.gif']);
rmSync(dir, {recursive: true});
console.log(`${frames.length} frames, ${(frames.at(-1)[0]-frames[0][0]).toFixed(1)} s`);
