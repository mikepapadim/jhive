// Records docs/demo.gif from a running jHive: four real browsers, one shared swarm.
// Usage: npm i --no-save playwright-core && node scripts/record.mjs [url] [chrome]   (needs ffmpeg)
// ANGLE=swiftshader draws the pages without a GPU; EVERY=1 then keeps every frame it manages.
import {chromium} from 'playwright-core';
import {execFileSync} from 'node:child_process';
import {mkdtempSync, writeFileSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';

const url = process.argv[2] ?? 'http://localhost:8080';
const dir = mkdtempSync(join(tmpdir(), 'jhive-'));
const browser = await chromium.launch({executablePath: process.argv[3] ?? '/usr/bin/google-chrome', args: [`--use-angle=${process.env.ANGLE ?? 'gl'}`, '--enable-gpu', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist']});
const pages = {};
for (const name of ['Ada', 'Grace', 'Duke', 'Alan']) {
  pages[name] = await browser.newPage({viewport: {width: 1280, height: 720}});
  // Only Ada's page is filmed, so the others need not draw.
  if (name !== 'Ada') await pages[name].addInitScript(() => { window.requestAnimationFrame = () => 0; });
  await pages[name].goto(`${url}/?name=${name}`);
}
const {Ada, Grace, Duke, Alan} = pages;
// Blurring what is behind the panels costs a software renderer most of its frames.
if (process.env.ANGLE === 'swiftshader') for (const page of Object.values(pages)) await page.addStyleTag({content: '* { backdrop-filter: none !important }'});
const wait = ms => Ada.waitForTimeout(ms);
const trained = () => Ada.waitForFunction(() => document.getElementById('brain-state').textContent.startsWith('trained'), null, {timeout: 60000});
const scene = text => Ada.waitForFunction(t => document.getElementById('k-scene').textContent.includes(t), text, {timeout: 20000});
await trained();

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
  await Ada.evaluate(() => document.activeElement.blur());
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

// Before filming: the first answer of a language model is slow.
await Ada.waitForFunction(() => document.getElementById('k-llm').textContent.includes('ready'), null, {timeout: 60000});
await say('spin like a blue galaxy'); await scene('vortex');
await Ada.evaluate(() => document.activeElement.blur());
await wait(14500);

const frames = [], marks = [];
let filming = true;
const mark = name => marks.push([name, frames.length]);
const cdp = await Ada.context().newCDPSession(Ada);
cdp.on('Page.screencastFrame', f => {
  if (filming) frames.push([f.metadata.timestamp, Buffer.from(f.data, 'base64')]);
  cdp.send('Page.screencastFrameAck', {sessionId: f.sessionId}).catch(() => {});
});
await cdp.send('Page.startScreencast', {format: 'jpeg', quality: 95, everyNthFrame: Number(process.env.EVERY ?? 2)});

mark('start');
await wait(300);
await say('write JAVA FOR AI in gold');
await scene('JAVA FOR AI');
mark('java');
await wait(4000);
mark('orbit');
await Promise.all([orbit(Grace, 400, 330, 90, 2800), orbit(Duke, 830, 400, 110, 2800, -1), orbit(Alan, 620, 200, 60, 2400)]);
mark('heart');
await heart(600, 360, 150);
await wait(1800);
mark('teach');
await Ada.locator('#classes button').nth(10).click();
await wait(1200);
filming = false; // The lesson takes a moment, longer on a CPU.
await trained();
filming = true;
await heart(560, 340, 120);
await wait(1800);
console.log('second heart recognised:', await Ada.locator('#classes button').nth(10).evaluate(b => b.classList.contains('best')));
mark('galaxy');
await say('spin like a pink galaxy');
await scene('vortex');
await wait(3800);
mark('hole');
await say('collapse into a black hole');
await scene('gravity');
await wait(4000);
// Without a GPU there is no generated code to show.
if (await Ada.evaluate(() => document.getElementById('s-unit').textContent.startsWith('GPU'))) {
  mark('xray');
  await Ada.locator('#xray-open').click();
  await wait(2600);
}
mark('end');
await cdp.send('Page.stopScreencast');
await browser.close();

let list = '', length = 0;
const starts = [];
frames.forEach(([t, data], i) => {
  const file = join(dir, `${i}.jpg`);
  writeFileSync(file, data);
  // At most 0.2 s, which closes the gap where filming paused.
  const shown = Math.min(.2, Math.max(.01, (frames[i+1]?.[0] ?? t+.07)-t));
  starts.push(length); length += shown;
  list += `file '${file}'\nduration ${shown.toFixed(4)}\n`;
});
writeFileSync(join(dir, 'list.txt'), list);
const input = ['-y', '-loglevel', 'error', '-f', 'concat', '-safe', '0', '-i', join(dir, 'list.txt')];
execFileSync('ffmpeg', [...input, '-vf', 'fps=30', '-c:v', 'libx264', '-crf', '20', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', 'docs/demo.mp4']);
// From the video and not from the frames: it has less noise, which makes the file smaller.
execFileSync('ffmpeg', ['-y', '-loglevel', 'error', '-i', 'docs/demo.mp4', '-vf', 'fps=10,scale=640:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=80:stats_mode=full[p];[b][p]paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle', 'docs/demo.gif']);
rmSync(dir, {recursive: true});
console.log(`${frames.length} frames, ${length.toFixed(1)} s`);
console.log(marks.map(([name, i]) => `${name} ${(starts[i] ?? length).toFixed(2)}`).join('  '));
