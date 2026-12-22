const byId = id => document.getElementById(id);
const canvas = byId('sky'), sky = new Sky(canvas);
const views = [...document.querySelectorAll('nav button')];
const motion = matchMedia('(prefers-reduced-motion: reduce)');
let view = 'galaxy', paused = motion.matches, room, refresh, pending, pulse;
let pointer, keyPoint, drawing, example = true, strokes = fox(), lit = false;
let pushing = false, auto = false, active = false, phase = 0, lastMove = 0, lastPaint = 0;
const note = text => byId('note').textContent = text;
const live = () => room && (view === 'prompt' || view === 'orbit');

function pauseLabel() {
  const button = byId('pause');
  button.title = paused ? 'Resume motion' : 'Pause motion';
  button.setAttribute('aria-label', button.title);
  button.querySelector('path').setAttribute('d', paused ? 'M6 4l9 6-9 6Z' : 'M6 4v12m8-12v12');
  byId('circle').textContent = paused ? 'Step through orbit' : auto ? 'Stop orbit' : 'Start orbit';
}

function pause(value) {
  paused = value;
  if (paused) {
    release();
    if (!live()) sky.draw(0);
  }
  pauseLabel();
  updateRoom();
}

byId('pause').onclick = () => pause(!paused);
byId('still').onclick = () => room?.paint(sky.g);
motion.onchange = event => pause(event.matches);

function skyHint() {
  return {
    galaxy: sky.word ? 'Form another word or release the stars' : 'Drag or use the arrow keys to turn the galaxy',
    sketch: 'Draw here · Space starts a keyboard stroke',
    prompt: live() ? 'Room scene · ' + describe(room.scene) : 'Scripted illustration · No model running',
    orbit: 'Hold and drag · Arrows move your cursor'
  }[view];
}

function select(next) {
  release();
  keyPoint = null;
  view = next;
  document.body.dataset.view = next;
  views.forEach((b, i) => {
    const active = b.dataset.view === next;
    b.setAttribute('aria-pressed', active);
    byId(b.dataset.view).hidden = !active;
    if (active) byId('number').textContent = 'Experiment 0' + (i + 1) + ' / 04';
  });
  note('');
  if (live()) {
    room.paint(sky.g);
    refresh = !room.planes;
  } else if (view === 'sketch') sketch();
  else if (view === 'orbit') sky.orbit();
  else sky.galaxy();
  if (view === 'galaxy') updateWord();
  if (view === 'prompt') resetTrace();
  if (view === 'orbit') byId('orbit-info').textContent = live()
    ? 'Other players see your cursor. Start an orbit to guide the swarm by yourself.'
    : 'Connect to the same jHive as a friend to play together. One cursor works on its own.';
  updateRoom();
  pauseLabel();
}
for (const button of views) button.onclick = () => select(button.dataset.view);

// Galaxy
const word = byId('word');
function updateWord() {
  const value = word.value.trim().toUpperCase();
  word.setCustomValidity(/^[a-zA-Z0-9 !]+$/.test(word.value.trim()) ? '' : 'Use letters, digits, spaces or !');
  byId('count').textContent = word.value.length + ' / 12';
  byId('type').querySelector('button').textContent = sky.word === value && value ? 'Release stars' : 'Form word';
  byId('hint').textContent = skyHint();
}
word.oninput = updateWord;
byId('type').onsubmit = event => {
  event.preventDefault();
  const next = word.value.trim().toUpperCase();
  sky.galaxy(next === sky.word ? '' : next, 'gold', paused);
  updateWord();
};

// Constellation
function fox() {
  return [
    [[540,580],[306,396],[255,144],[449,246],[631,246],[825,144],[774,396],[540,580]],
    [[255,144],[406,355],[306,396]], [[825,144],[674,355],[774,396]],
    [[449,246],[406,355],[479,406],[540,543],[601,406],[674,355],[631,246]],
    [[363,366],[479,406]], [[717,366],[601,406]],
    [[508,526],[572,526],[540,556],[508,526]]
  ];
}

function sketch() {
  for (const id of ['undo', 'clear', 'light', 'send-drawing']) byId(id).disabled = !strokes.length;
  byId('light').textContent = lit ? 'Return to drawing' : 'Light it up';
  sky.sketch(strokes, lit, keyPoint);
}
function full() {
  // Match the room's stroke limits so sharing never drops part of a drawing.
  const limit = (!drawing && strokes.length >= 40) || strokes.reduce((n, line) => n + line.length, 0) >= 2000;
  note(limit ? 'Drawing full. Undo a stroke or clear the sky to continue.' : '');
  return limit;
}
function begin(point) {
  if (example) strokes = [];
  if (full()) return;
  example = lit = false;
  drawing = [point];
  strokes.push(drawing);
  sketch();
}
function extend(point) {
  if (full()) return;
  const [x,y] = drawing.at(-1);
  if (Math.hypot(point[0] - x, point[1] - y) > 5) drawing.push(point);
  sketch();
}
byId('clear').onclick = () => {
  note('');
  drawing = keyPoint = null;
  strokes = [];
  lit = example = false;
  sketch();
};
byId('fox').onclick = () => {
  note('');
  drawing = keyPoint = null;
  strokes = fox();
  example = true;
  lit = false;
  sketch();
};
byId('undo').onclick = () => {
  note('');
  drawing = null;
  strokes.pop();
  lit = example = false;
  sketch();
};
byId('light').onclick = () => {
  drawing = keyPoint = null;
  lit = !lit;
  sketch();
};
byId('send-drawing').onclick = () => {
  if (!strokes.length || !room?.id) return;
  const lines = strokes.map(line => line.flatMap(([x,y]) => [+(x / H).toFixed(4), +(y / H).toFixed(4)]));
  if (room.send({t: 'doodle', strokes: lines})) {
    select('orbit');
    note(paused ? 'Drawing sent. Resume motion to watch the swarm.' : 'Drawing sent to the swarm.');
  }
};
byId('send-word').onclick = () => {
  if (!word.reportValidity() || room?.llm !== 'ready' || pending) return;
  byId('request').value = 'Write ' + word.value.trim().toUpperCase() + ' in gold';
  select('prompt');
  byId('direct').requestSubmit();
};

// A scripted example is always labelled. Only a 'directed' event carries real model time.
const samples = [
  {mood: 'vortex', palette: 'neon', text: ''},
  {mood: 'calm', palette: 'gold', text: 'JAVA'},
  {mood: 'freeze', palette: 'ice', text: ''}
];
function describe(scene) {
  return scene ? [scene.mood, scene.palette, scene.text].filter(Boolean).join(' · ') : 'Waiting for scene';
}

function step(id, text, done) {
  byId(id).textContent = text;
  byId(id).parentElement.toggleAttribute('data-done', !!done);
}

function resetTrace() {
  step('ask', 'Build the request');
  step('answer', 'Choose a scene');
  step('result', 'Move the particles');
  if (room?.last) showReply(room.last);
  if (pending) waiting();
}
function showReply(message) {
  step('ask', 'Room request', true);
  step('answer', describe(message.scene) + ' · ' + message.ms + ' ms', true);
  step('result', 'Last direction sent to the swarm', true);
}
function waiting() {
  step('ask', 'Sent to room', true);
  step('answer', 'Waiting for room response');
  step('result', 'Current scene still visible');
}
function done() {
  clearTimeout(pending);
  pending = null;
}

byId('direct').onsubmit = event => {
  event.preventDefault();
  if (!room) {
    const sample = samples[byId('example').selectedIndex];
    step('ask', 'Example request', true);
    step('answer', 'Scripted · ' + describe(sample), true);
    step('result', 'Illustration in this browser', true);
    sky.galaxy(sample.text, sample.palette, paused || sample.mood === 'freeze');
    return;
  }
  const text = byId('request').value.trim();
  if (pending || room.llm !== 'ready' || !text || !room.send({t: 'chat', text})) return;
  note('');
  pending = setTimeout(() => {
    done();
    if (view === 'prompt') {
      step('answer', 'No reply yet');
      note('The room has not answered. Try again when ready.');
    }
    updateRoom();
  }, 45000);
  waiting();
  updateRoom();
};

function updateRoom() {
  const connected = !!room?.id;
  byId('send-word').hidden = !connected || room.llm !== 'ready';
  byId('send-word').disabled = !!pending;
  byId('send-drawing').hidden = !connected;
  byId('connection').toggleAttribute('data-on', connected);
  byId('connection').querySelector('span').textContent = connected ? 'Leave room' : room ? 'Cancel connection' : 'Connect to jHive';
  const frames = live() && room.planes;
  byId('still').hidden = !(paused && frames);
  byId('source').toggleAttribute('data-on', !!frames);
  byId('source').textContent = !live() ? 'Browser illustration' : !frames ? 'Waiting for live frames'
    : (paused ? 'Still' : 'Live') + ' · ' + room.players.length + (room.players.length === 1 ? ' player' : ' players');
  byId('hint').textContent = skyHint();
  canvas.setAttribute('aria-label', byId(view).querySelector('h2').textContent + ' · ' + byId('source').textContent);
  const engine = room?.engine, jvm = room?.jvm;
  byId('context').textContent = !live() ? (connected ? 'Local preview · Room connected in the background' : 'Local preview · No model required')
    : engine?.state === 'live' ? [engine.gpu ? 'GPU' : 'CPU', engine.solver, engine.particles.toLocaleString('en') + ' particles'].join(' · ')
    : 'Waiting for the engine';
  byId('telemetry').textContent = live() ? [room.fps && room.fps + ' frames/s', jvm && 'JDK ' + jvm.java.split(/[+-]/)[0], jvm && jvm.heapMb + ' MB heap'].filter(Boolean).join(' · ') : '';
  if (view !== 'prompt') return;
  const state = {
    ready: 'Send a prompt and see the latest response in the room. Other players can direct the swarm too.',
    loading: 'The room director is loading. Try Shared orbits while you wait.',
    failed: 'The model failed to load. Leave the room for scripted examples.',
    off: 'The room director is off. Leave for examples or play Shared orbits.'
  };
  byId('prompt-info').textContent = room ? state[room.llm] || 'Waiting for the director.'
    : 'Pick a scripted example or connect to a room to try the local language model.';
  for (const id of ['example', 'request']) {
    const hidden = id === 'request' ? !room : !!room;
    byId(id).hidden = byId(id).labels[0].hidden = hidden;
    byId(id).disabled = hidden || (room && room.llm !== 'ready');
  }
  const send = byId('direct').querySelector('button');
  send.disabled = !!room && (room.llm !== 'ready' || !!pending);
  send.textContent = !room ? 'Run example' : pending ? 'Waiting for room…' : 'Send to room';
}

function message(m) {
  if (m.t === 'scene') refresh = true;
  if (m.t === 'directed') {
    done();
    if (view === 'prompt') {
      showReply(m);
      note('');
    }
  }
  if (m.t === 'busy') {
    done();
    if (view === 'prompt') step('answer', 'Director unavailable · Try again');
  }
  updateRoom();
}
function frame() {
  if (!live()) return;
  if (!paused || refresh) room.paint(sky.g);
  if (refresh || room.count === 0) updateRoom();
  refresh = false;
}
function disconnected(reason) {
  done();
  room = null;
  select(view);
  note(reason);
}

byId('connection').onclick = () => room ? room.close('Left the room. Examples work offline.') : byId('join').showModal();
byId('start').onsubmit = event => {
  event.preventDefault();
  byId('join').close();
  try {
    room = new Room(byId('port').valueAsNumber, message, frame, disconnected);
    select(view === 'orbit' ? view : 'prompt');
  } catch {
    disconnected('Could not open a local connection. Check your browser settings.');
  }
};
window.addEventListener('pagehide', () => room?.close('Left the room.'));

// Shared orbits. This page always moves its own cursor, including the circular path.
function release() {
  clearTimeout(pulse);
  if (active) room?.send({t: 'move', active: false});
  active = false;
  sky.pointer = pointer = drawing = null;
  auto = false;
  pauseLabel();
}

function pointAt(x, y, force = false) {
  if (live()) {
    const now = performance.now(), h = W * 270 / 480;
    if (room.id && (force || now - lastMove > 24)) {
      active = room.send({t: 'move', active: true, down: true, push: pushing, x: x / h, y: (y - (H - h) / 2) / h});
      lastMove = now;
      if (paused) refresh = true;
    }
  } else {
    sky.pointer = {x, y, push: pushing};
    if (paused) sky.draw(2);
  }
}
function circle(step) {
  phase += step;
  pointAt(W / 2 + 270 * Math.cos(phase), H / 2 + 160 * Math.sin(phase), true);
}
byId('circle').onclick = () => {
  if (paused) {
    clearTimeout(pulse);
    circle(.38);
    pulse = setTimeout(release, 180);
  } else if (auto) release();
  else {
    auto = true;
    circle(0);
    pauseLabel();
  }
};
for (const force of ['push', 'pull']) byId(force).onclick = () => {
  pushing = force === 'push';
  byId('push').setAttribute('aria-pressed', pushing);
  byId('pull').setAttribute('aria-pressed', !pushing);
};

function position(event) {
  const box = canvas.getBoundingClientRect();
  const x = (event.clientX - box.left) * W / box.width, y = (event.clientY - box.top) * H / box.height;
  return [Math.max(0, Math.min(W, x)), Math.max(0, Math.min(H, y))];
}
function turn(dx) {
  sky.turn += dx / 160;
  if (paused) sky.draw(0);
}
canvas.onpointerdown = event => {
  if (view === 'prompt' || !event.isPrimary || event.button) return;
  canvas.setPointerCapture(event.pointerId);
  clearTimeout(pulse);
  keyPoint = null;
  auto = false;
  pauseLabel();
  pointer = position(event);
  if (view === 'sketch') begin(pointer);
  if (view === 'orbit') pointAt(...pointer, true);
};
canvas.onpointermove = event => {
  if (!pointer || !canvas.hasPointerCapture(event.pointerId)) return;
  const next = position(event);
  if (view === 'galaxy') turn(next[0] - pointer[0]);
  if (view === 'sketch' && drawing) extend(next);
  if (view === 'orbit') pointAt(...next);
  pointer = next;
};
canvas.onlostpointercapture = release;
canvas.onpointercancel = release;
canvas.onpointerup = release;
canvas.onkeydown = event => {
  const dx = (event.key === 'ArrowRight') - (event.key === 'ArrowLeft');
  const dy = (event.key === 'ArrowDown') - (event.key === 'ArrowUp');
  if (event.key === 'Escape') return release();
  if (view === 'prompt') return;
  if (view === 'sketch' && (event.key === ' ' || event.key === 'Enter')) {
    event.preventDefault();
    if (event.repeat) return;
    if (event.key === 'Enter') byId('light').click();
    else if (drawing) drawing = null;
    else begin(keyPoint ??= [W / 2, H / 2]);
  }
  if (!dx && !dy) return;
  event.preventDefault();
  if (view === 'galaxy') return turn((dx || dy) * 24);
  keyPoint ??= [W / 2, H / 2];
  keyPoint = [Math.min(W, Math.max(0, keyPoint[0] + dx * 22)), Math.min(H, Math.max(0, keyPoint[1] + dy * 22))];
  if (view === 'sketch') drawing ? extend(keyPoint) : sketch();
  if (view === 'orbit') {
    auto = false;
    pauseLabel();
    pointAt(...keyPoint, true);
  }
};
canvas.onkeyup = e => { if (view === 'orbit' && e.key.startsWith('Arrow')) release(); };
canvas.onblur = () => {
  if (keyPoint) {
    keyPoint = null;
    release();
    if (view === 'sketch') sketch();
  }
};
window.addEventListener('blur', release);

function animate(now) {
  requestAnimationFrame(animate);
  if (now - lastPaint < 32) return;
  const dt = Math.min(2.5, (now - lastPaint) * .06);
  lastPaint = now;
  if (paused) return;
  if (auto) circle(dt * .021);
  if (live() || (view === 'sketch' && !lit) || (view === 'prompt' && sky.palette === 'ice')) return;
  if (sky.mode === 'galaxy' && sky.word && sky.settle <= 0) return;
  sky.draw(dt);
}
select(view);
requestAnimationFrame(animate);
