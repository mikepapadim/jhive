import {Renderer} from './render.js';

const $ = id => document.getElementById(id);
const overlay = $('overlay'), pen = overlay.getContext('2d');
let renderer;
try {
  renderer = new Renderer($('swarm'));
} catch (e) {
  $('device').textContent = ''; $('offline').textContent = e.message; $('offline').hidden = false;
  throw e; // Nothing below works without it.
}
const ICONS = {
  heart: 'M12 20C4 14 3 9 5 6.500c2-2.500 5.500-2 7 1 1.500-3 5-3.500 7-1 2 2.500 1 7.500-7 13.500z',
  star: 'M12 3l2.700 6 6.300.600-4.800 4.300 1.500 6.500L12 17l-5.700 3.400 1.500-6.500L3 9.600 9.300 9z',
  bolt: 'M13 2L5 14h6l-1 8 9-13h-7z',
  smile: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM8 14c1.500 3 6.500 3 8 0M9 9v.500M15 9v.500',
};
const state = {me: 0, tool: 'pull', players: [], strokes: [], stroke: null, fade: 1, losses: [], fps: 0, frames: 0, canTeach: false, imagines: [], aspect: 16/9};
let socket, retry = 500;

function connect() {
  socket = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/hive`);
  socket.binaryType = 'arraybuffer';
  socket.onopen = () => {
    retry = 500; $('offline').hidden = true;
    const name = new URLSearchParams(location.search).get('name') || localStorage.getItem('name');
    if (name) send({t: 'name', name});
  };
  socket.onclose = () => { $('offline').hidden = false; setTimeout(connect, retry = Math.min(retry*1.6, 8000)); };
  socket.onmessage = async e => typeof e.data === 'string' ? on[JSON.parse(e.data).t]?.(JSON.parse(e.data)) : frame(e.data);
}
const send = m => { if (socket.readyState === 1) socket.send(JSON.stringify(m)); };

async function frame(buffer) {
  const stream = new Blob([buffer]).stream().pipeThrough(new DecompressionStream('deflate'));
  const planes = new Uint8Array(await new Response(stream).arrayBuffer());
  if (planes.length === renderer.w*renderer.h*2) { renderer.frame(planes); state.frames++; }
}

const on = {
  hello(m) {
    state.me = m.id; state.aspect = m.width/m.height;
    renderer.setSize(m.width, m.height);
    state.mapSide = m.mapSide; state.classes = m.classes;
    $('maps').replaceChildren(...Array.from({length: m.maps}, () => Object.assign(document.createElement('canvas'), {width: m.mapSide, height: m.mapSide})));
    $('classes').replaceChildren(...m.classes.map((name, i) => {
      const li = document.createElement('li'), b = document.createElement('button');
      b.innerHTML = `<i></i><span>${ICONS[name] ? `<svg viewBox="0 0 24 24"><path d="${ICONS[name]}"/></svg>` : name}</span>`;
      b.ariaLabel = `This is a ${name}`; b.disabled = true;
      b.onclick = () => { send({t: state.canTeach ? 'teach' : 'imagine', label: i}); canTeach(false); };
      li.append(b); return li;
    }));
  },
  engine(m) {
    $('device').textContent = {compiling: 'Compiling GPU kernels', failed: 'The simulation stopped. See the server log.'}[m.state]
      ?? `${m.device}, gravity by ${m.solver}, first frame ${(m.firstFrameMs/1000).toFixed(2)} s after JVM start`;
    if (m.particles) $('s-particles').textContent = m.particles.toLocaleString('en');
    $('s-unit').textContent = m.gpu === false ? 'CPU step' : 'GPU step';
    $('x-language').textContent = m.language ?? 'Code';
  },
  tick(m) {
    state.players = m.players;
    state.ms = state.ms ? state.ms*.93 + m.ms*.07 : m.ms;
  },
  brain(m) {
    $('brain').classList.toggle('off', m.state === 'off');
    if (m.state === 'off') $('teach-hint').textContent = 'Guessing and teaching are off. The swarm still takes the shape you draw.';
    if (m.loss !== undefined) {
      state.losses.push(m.loss); if (state.losses.length > 240) state.losses.shift();
      plotLoss();
    }
    const accuracy = m.accuracy >= 0 ? `, ${(m.accuracy*100).toFixed(1)}% on MNIST` : '';
    $('k-net').textContent = {off: 'Network off', starting: 'Network starting', failed: 'Network stopped'}[m.state] ?? `${m.state === 'learning' ? 'Learning' : 'Trained'}, step ${m.steps}${m.accuracy >= 0 ? `, ${(m.accuracy*100).toFixed(0)}% right` : ''}`;
    if (m.state === 'learning') pulse('jitnn');
    if (m.imagines) { state.imagines = m.imagines; canTeach(state.canTeach); }
    if (m.writes !== undefined) $('writer').hidden = !m.writes;
    $('brain-state').textContent = {off: 'off', starting: 'starting', failed: 'stopped, see the server log'}[m.state] ?? `${m.state === 'learning' ? 'learning' : 'trained'}, step ${m.steps}${accuracy}`;
  },
  imagined(m) { pulse('jitnn'); line(m.name, 40, `asked the network to imagine a ${state.classes[m.label]}`); },
  guess(m) {
    show(m);
    if (m.player === state.me) { $('again').hidden = true; canTeach(false); canTeach(true); }
  },
  // The same drawing before and after a lesson about it.
  again(m) {
    if (!state.canTeach) show(m);
    const percent = p => p > .999 ? 'over 99.9%' : p < .001 ? 'under 0.1%' : `${(100*p).toFixed(1)}%`;
    const row = (when, p) => {
      const top = p.indexOf(Math.max(...p)), line = document.createElement('p'), b = document.createElement('b');
      b.textContent = state.classes[top]; b.className = top === m.label ? 'right' : '';
      line.append(`${when}: `, b, ` (${top === m.label ? '' : `${state.classes[m.label]} `}${percent(p[m.label])})`); return line;
    };
    $('written').hidden = true; // The panel has room for one of the two; the next sample brings it back.
    $('again').replaceChildren('The same drawing', row('Before', m.before), row('Now', m.probabilities)); $('again').hidden = false;
  },
  // What the tiny GPT writes after some training steps, with the word that the swarm spells.
  writes(m) {
    if (m.available === false) { $('writer').hidden = true; return; }
    pulse('jitnn');
    $('again').hidden = true; $('written').hidden = false; $('write').disabled = !m.done;
    $('write').textContent = m.done ? 'Teach a new one' : 'It is learning';
    $('write-step').textContent = `step ${m.step.toLocaleString('en')} of ${m.of.toLocaleString('en')}`;
    const text = m.text.trimEnd().replace(/^ +/gm, s => s.slice(s.length/2)); // Half the indentation fits the panel better.
    const at = m.word ? text.search(new RegExp(`(?<![A-Za-z])${m.word}(?![A-Za-z])`)) : -1;
    const word = Object.assign(document.createElement('b'), {textContent: m.word});
    $('write-text').replaceChildren(...at < 0 ? [text] : [text.slice(0, at), word, text.slice(at + m.word.length)]);
  },
  taught(m) { line(m.name, 40, `taught the network a new ${state.classes[m.label]}`); },
  scene(m) {
    renderer.setPalette(m.scene.palette); pulse('langchain');
    $('k-scene').textContent = `Scene: ${m.scene.mood}, ${m.scene.palette}${m.scene.text ? `, “${m.scene.text}”` : ''}`;
  },
  chat(m) { line(m.name, m.hue, m.text); },
  // What the LLM made of a request.
  directed({scene, ms}) { line('LLM', 40, `${scene.text ? `word: ${scene.text}, ` : ''}movement: ${scene.mood}, colours: ${scene.palette} (${(ms/1000).toFixed(1)} s)`); },
  jvm(m) {
    $('s-pause').textContent = m.collections ? `${m.worstPauseMs.toFixed(1)} ms` : 'none yet';
    $('s-threads').textContent = m.virtualThreads.toLocaleString('en');
    $('k-java').textContent = `OpenJDK ${m.java.split(/[-+]/)[0]}`; $('k-aot').textContent = `Leyden AOT cache ${m.aot ? 'on' : 'off'}`;
    $('jvm').textContent = [`JDK ${m.java}`, `Leyden AOT cache ${m.aot ? 'on' : 'off'}`, `compact object headers ${m.compactHeaders ? 'on' : 'off'}`,
      `${m.heapMb} MB heap`, `${m.collections} collections`].join('   ');
  },
  busy() { line('jHive', 40, 'The LLM is not available right now.'); },
  llm(m) {
    state.llm = m.state === 'ready'; ideas();
    $('k-llm').textContent = {ready: 'LLM ready, on the CPU', loading: 'LLM loading'}[m.state] ?? 'LLM off';
    $('chat-text').placeholder = {ready: 'Tell the swarm what to do: “spin like a galaxy”', loading: 'The LLM is loading'}[m.state] ?? 'Chat with the room';
  },
  say(m) {
    pulse('jinfer');
    const p = $('narrator');
    if (state.saying !== m.id) { state.saying = m.id; p.textContent = ''; }
    p.textContent += m.text; p.style.opacity = 1;
    clearTimeout(state.quiet); state.quiet = setTimeout(() => p.style.opacity = 0, 9000);
  },
};

// Shows what the network thinks of a drawing: its guess and its first layer.
function show(m) {
  pulse('jitnn');
  const best = m.probabilities.indexOf(Math.max(...m.probabilities));
  [...$('classes').querySelectorAll('button')].forEach((b, i) => {
    b.querySelector('i').style.setProperty('--p', m.probabilities[i].toFixed(3));
    b.classList.toggle('best', i === best);
  });
  const side = state.mapSide, max = Math.max(...m.maps, .01);
  [...$('maps').children].forEach((c, k) => {
    const g = c.getContext('2d'), image = g.createImageData(side, side);
    for (let i = 0; i < side*side; i++) {
      const v = m.maps[k*side*side+i]/max;
      image.data.set([255*Math.min(1, v*1.5), 180*v, 84*v*v, 255*Math.min(1, v*2)], i*4);
    }
    g.putImageData(image, 0, 0);
  });
}
// Lights up a framework's logo when it has just done something.
function pulse(id) {
  const row = $(`k-${id}`); row.classList.add('on');
  clearTimeout(row.timer); row.timer = setTimeout(() => row.classList.remove('on'), 120);
}
let forget;
function canTeach(yes) {
  // An unanswered question expires, so that a later click does not teach the wrong thing.
  if (yes !== state.canTeach) { clearTimeout(forget); if (yes) forget = setTimeout(() => canTeach(false), 15_000); }
  state.canTeach = yes;
  $('classes').querySelectorAll('button').forEach((b, i) => { b.disabled = !yes && !state.imagines.includes(i); b.ariaLabel = `${yes ? 'This is a' : 'Imagine a'} ${state.classes[i]}`; });
  $('teach-hint').classList.toggle('ask', yes);
  $('teach-hint').textContent = yes ? 'What did you draw? Click it to teach the network.' : state.imagines.length ? 'Click one: the network imagines it. Or draw something and teach it.' : 'Draw something, then click what it is. The last four are blank until you teach them.';
}
function line(name, hue, text) {
  const li = document.createElement('li'), b = document.createElement('b');
  b.textContent = name; b.style.color = `hsl(${hue} 85% 70%)`;
  li.append(b, ' ', text); $('feed').append(li);
  while ($('feed').children.length > 5) $('feed').firstChild.remove();
  setTimeout(() => li.style.opacity = 0, 14000); setTimeout(() => li.remove(), 15000);
}
function plotLoss() {
  const c = $('loss'), g = c.getContext('2d'), v = state.losses, top = Math.max(.5, ...v);
  g.clearRect(0, 0, c.width, c.height);
  g.beginPath();
  v.forEach((l, i) => g.lineTo(i/239*c.width, c.height-3-l/top*(c.height-8)));
  g.strokeStyle = '#ffb454'; g.lineWidth = 2.5; g.stroke();
}

// The world covers the window, like CSS object-fit: fill, so every browser sees all of it.
const world = e => [e.clientX/innerWidth*state.aspect, e.clientY/innerHeight];
const screen = (x, y) => [x/state.aspect*innerWidth, y*innerHeight];
function setTool(tool) {
  state.tool = document.body.dataset.tool = tool;
  document.querySelectorAll('#tools [data-tool]').forEach(b => b.ariaPressed = String(b.dataset.tool === tool));
}
document.querySelectorAll('#tools [data-tool]').forEach(b => b.onclick = () => setTool(b.dataset.tool));
addEventListener('keydown', e => {
  if (e.target === $('chat-text')) { if (e.key === 'Escape') e.target.blur(); return; }
  if (e.ctrlKey || e.metaKey || e.altKey) return;
  const tool = {1: 'pull', 2: 'push', 3: 'draw'}[e.key];
  if (document.querySelector('dialog[open]') && !/^[xh]$/i.test(e.key)) return;
  if (/^x$/i.test(e.key)) xray();
  else if (/^h$/i.test(e.key)) about();
  else if (tool) setTool(tool);
  else if (e.key === 'Enter' && e.target === document.body) { e.preventDefault(); $('chat-text').focus(); }
});

// Shows the kernel's source beside what TornadoVM made of it.
function highlight(source) {
  const html = source.replace(/&/g, '&amp;').replace(/</g, '&lt;');
  return html.replace(/(\/\/[^\n]*|\/\*[\s\S]*?\*\/)|\b(static|public|private|final|return|if|else|for|while|do|break|void|int|float|long|bool|char|unsigned|uint|double|const|__global__|extern|inline|__device__)\b|\b(ctx\.\w+|atomicAdd|atomic_\w+|get_global_id|blockIdx\.\w|blockDim\.\w|threadIdx\.\w|TornadoMath\.\w+|sinf?|cosf?|sqrtf?|fminf?|fmaxf?)\b|\b(0x[\dA-Fa-f]+|\d+(?:\.\d+)?(?:[eE][-+]?\d+)?[fFuUlL]*)\b/g,
    (all, c, k, g, n) => `<span class="${c ? 'c' : k ? 'k' : g ? 'g' : 'n'}">${all}</span>`);
}
async function xray() {
  if ($('about').open) return;
  if ($('xray').open) return $('xray').close();
  $('xray').showModal();
  if (state.xray) return;
  const {java, generated} = await (await fetch('api/xray')).json();
  state.xray = true;
  const lines = java.split('\n'), indent = lines.map(l => l.replace(/^ {4}/, ''));
  const cut = name => { const from = lines.findIndex(l => new RegExp(`^    (public )?static \\w+ ${name}\\(`).test(l)), to = lines.findIndex((l, i) => i > from && l === '    }'); return indent.slice(from-1, to+1).join('\n'); };
  $('x-java').innerHTML = highlight(`${cut('step')}\n\n${cut('integrate')}`);
  // Start at the kernel that moves the particles; the file also holds the other two.
  const kernel = generated.split(/(?=^extern "C"|^kernel void|^__global__|^#include[^\n]*\n(?![\s\S]*^#include))/m).find(k => /void\s+\w*step\w*\s*\(/.test(k)) ?? generated;
  $('x-cuda').innerHTML = generated ? highlight(kernel.trim()) : 'No GPU here: the Java on the left is running on the CPU.';
}
function about() { $('about').open ? $('about').close() : $('xray').open || $('about').showModal(); }
$('about-open').onclick = about; $('about-close').onclick = () => $('about').close();
$('write').onclick = () => { $('write').disabled = true; $('write').textContent = 'Starting'; send({t: 'write'}); };
$('xray-open').onclick = xray; $('xray-close').onclick = () => $('xray').close();

let moved = 0, finish;
function move(e, down) {
  const now = performance.now();
  if (e.type === 'pointermove' && now-moved < 25) return;
  moved = now;
  const [x, y] = world(e);
  send({t: 'move', x, y, down: down && state.tool !== 'draw', push: state.tool === 'push', active: state.tool !== 'draw'});
  state.mine = [x, y];
}
overlay.onpointerdown = e => {
  overlay.setPointerCapture(e.pointerId); document.activeElement.blur();
  if (state.tool === 'draw') {
    clearTimeout(finish);
    if (state.done) { state.strokes = []; state.done = false; }
    state.fade = 1; state.strokes.push(state.stroke = world(e));
  }
  move(e, true);
};
overlay.onpointermove = e => {
  if (state.stroke) for (const c of e.getCoalescedEvents?.() ?? [e]) {
    const p = world(c), s = state.stroke, n = s.length;
    // The server takes 2000 points in a doodle.
    if (Math.hypot(p[0]-s[n-2], p[1]-s[n-1]) > .006 && n < 1200 && state.strokes.flat().length < 4000) s.push(...p);
  }
  move(e, e.buttons > 0);
};
overlay.onpointerup = overlay.onpointercancel = e => {
  if (state.stroke) {
    state.stroke = null;
    // A short pause ends the doodle, so that shapes may take several strokes.
    finish = setTimeout(() => { send({t: 'doodle', strokes: state.strokes.map(s => s.map(v => +v.toFixed(3)))}); state.done = true; }, 650);
  }
  move(e, false);
};
overlay.onpointerleave = () => { if (state.mine) send({t: 'move', x: state.mine[0], y: state.mine[1], active: false}); state.mine = null; };

$('ideas').onclick = e => {
  if (e.target.tagName !== 'BUTTON') return;
  if (e.target.id === 'tour') return tour();
  $('chat-text').value = e.target.textContent; $('chat').requestSubmit();
};
$('chat').onsubmit = e => {
  e.preventDefault();
  const text = $('chat-text').value.trim();
  if (text) { send({t: 'chat', text}); state.asked = true; ideas(); }
  $('chat-text').value = '';
};

// Suggestions, until the visitor has asked for something. Without an LLM, only the tour is left.
function ideas() {
  $('ideas').hidden = state.asked || !!state.tour;
  $('ideas').classList.toggle('offline', !state.llm);
}

// Plays jHive for a newcomer. Any click or key ends it.
async function tour() {
  const run = state.tour = {}, input = $('chat-text');
  const sleep = ms => new Promise((next, stop) => setTimeout(() => state.tour === run ? next() : stop(run), ms));
  const say = text => $('caption').textContent = text;
  const ask = async text => {
    for (let i = 1; i <= text.length; i++) { input.value = text.slice(0, i); await sleep(45); }
    await sleep(300); send({t: 'chat', text}); input.value = '';
  };
  const end = e => { if (e.isTrusted) state.tour = null; };
  ideas();
  await new Promise(next => setTimeout(next)); // Past the click that started it.
  addEventListener('pointerdown', end, true); addEventListener('keydown', end, true);
  try {
    say('Hold and drag: the dots follow you');
    for (let i = 0; i < 110; i++) {
      const [x, y] = state.mine = [state.aspect/2+.4*Math.cos(i/14), .5+.25*Math.sin(i/14)];
      send({t: 'move', x, y, down: true, push: false, active: true}); await sleep(33);
    }
    send({t: 'move', x: state.mine[0], y: state.mine[1], active: false}); state.mine = null;
    say('Draw a shape: the dots become it');
    state.strokes = []; state.done = false; state.fade = 1; state.strokes.push(state.stroke = []);
    for (let i = 0; i <= 60; i++) {
      const a = i/60*2*Math.PI;
      state.stroke.push(state.aspect/2+.2*Math.sin(a)**3, .5-.2*(13*Math.cos(a)-5*Math.cos(2*a)-2*Math.cos(3*a)-Math.cos(4*a))/16); await sleep(28);
    }
    state.stroke = null; send({t: 'doodle', strokes: state.strokes}); state.done = true;
    await sleep(5000); say('Then its corners become stars'); await sleep(4000);
    if (state.imagines.includes(3)) {
      say('Ask for a 3: the network imagines one');
      send({t: 'imagine', label: 3}); await sleep(8000);
    }
    if (state.llm) {
      say('Type a wish: the LLM moves the dots');
      await ask('write JAVA in gold'); await sleep(6000);
      await ask('spin like a pink galaxy'); await sleep(6000);
    }
    say('Your turn'); await sleep(2500);
  } catch (e) {
    if (e !== run) throw e;
    input.value = ''; state.stroke = null; state.done = true;
    if (state.mine) send({t: 'move', x: state.mine[0], y: state.mine[1], active: false});
  } finally {
    removeEventListener('pointerdown', end, true); removeEventListener('keydown', end, true);
    say(''); state.mine = state.tour = null; ideas();
  }
}

const shown = new Map();
function drawOverlay() {
  const ratio = Math.min(devicePixelRatio || 1, 2);
  if (overlay.width !== (innerWidth*ratio | 0) || overlay.height !== (innerHeight*ratio | 0)) { overlay.width = innerWidth*ratio; overlay.height = innerHeight*ratio; }
  pen.setTransform(ratio, 0, 0, ratio, 0, 0);
  pen.clearRect(0, 0, innerWidth, innerHeight);
  if (state.done) state.fade = Math.max(0, state.fade-.03);
  pen.lineCap = pen.lineJoin = 'round'; pen.lineWidth = 7;
  pen.strokeStyle = `rgba(255,255,255,${state.fade})`;
  for (const s of state.strokes) {
    pen.beginPath();
    for (let i = 0; i < s.length; i += 2) pen.lineTo(...screen(s[i], s[i+1]));
    pen.stroke();
  }
  for (const p of state.players) {
    if (!p.active) { shown.delete(p.id); continue; }
    const mine = p.id === state.me && state.mine;
    const at = shown.get(p.id) ?? [p.x, p.y];
    at[0] += ((mine ? mine[0] : p.x)-at[0])*(mine ? 1 : .35); at[1] += ((mine ? mine[1] : p.y)-at[1])*(mine ? 1 : .35);
    shown.set(p.id, at);
    const [x, y] = screen(...at), r = p.down ? 15 : 8;
    pen.strokeStyle = pen.fillStyle = `hsl(${p.hue} 90% 70%)`; pen.lineWidth = 2;
    pen.beginPath(); pen.arc(x, y, r, 0, 7); pen.stroke();
    pen.beginPath(); pen.arc(x, y, 2.5, 0, 7); pen.fill();
    pen.font = '600 13px "Avenir Next","Segoe UI",Ubuntu,system-ui,sans-serif'; pen.strokeStyle = '#04060ad0'; pen.lineWidth = 4;
    pen.strokeText(p.name, x+r+6, y+4); pen.fillText(p.name, x+r+6, y+4);
  }
}
function loop(now) { renderer.draw(now); drawOverlay(); requestAnimationFrame(loop); }
setInterval(() => {
  $('s-fps').textContent = state.frames; state.frames = 0;
  $('s-step').textContent = state.ms ? `${state.ms.toFixed(1)} ms` : '–';
  $('s-players').textContent = state.players.length || '–';
}, 1000);
connect();
requestAnimationFrame(loop);
