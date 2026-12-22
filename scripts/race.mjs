// Turns docs/startup.json into docs/race.gif. Usage: node scripts/race.mjs [chrome]   (needs playwright-core and ffmpeg)
import {chromium} from 'playwright-core';
import {execFileSync} from 'node:child_process';
import {mkdtempSync, readFileSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join, resolve} from 'node:path';

const FPS = 20, SLOWDOWN = 4;
const data = JSON.parse(readFileSync('docs/startup.json'));
const dir = mkdtempSync(join(tmpdir(), 'race-'));
const browser = await chromium.launch({executablePath: process.argv[2] ?? '/usr/bin/google-chrome'});
const page = await browser.newPage({viewport: {width: 800, height: 300}});
await page.goto('file://' + resolve('docs/race.html'));
await page.evaluate(d => start(d), data);
const frames = Math.ceil(Math.max(data.httpReadyMs.plain.median, data.httpReadyMs.aot.median)*SLOWDOWN/1000*FPS) + 2*FPS;
for (let i = 0; i < frames; i++) {
  await page.evaluate(ms => show(ms), i*1000/FPS/SLOWDOWN);
  await page.screenshot({path: join(dir, `${String(i).padStart(4, '0')}.png`)});
}
await browser.close();
execFileSync('ffmpeg', ['-y', '-loglevel', 'error', '-framerate', String(FPS), '-i', join(dir, '%04d.png'), '-vf', 'split[a][b];[a]palettegen[p];[b][p]paletteuse', 'docs/race.gif']);
rmSync(dir, {recursive: true});
