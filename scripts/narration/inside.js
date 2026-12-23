const get = id => document.getElementById(id);
const set = (id, value) => {
  if (get(id).textContent !== value) get(id).textContent = value;
};
const sky = new Sky(get('sky')), reader = new Reader();
const motion = matchMedia('(prefers-reduced-motion: reduce)');
const examples = [
  {mood: 'vortex', palette: 'neon', text: ''},
  {mood: 'calm', palette: 'gold', text: 'JAVA'},
  {mood: 'freeze', palette: 'ice', text: ''}
];
let room, pending, welcome, cooldown, paused = motion.matches, frozen = false;
let lastPaint = 0, pointer, key = [W/2, H/2], pulling = false;
const describe = scene => scene ? [scene.mood, scene.palette, scene.text].filter(Boolean).join(' · ') : 'Waiting for scene';
const notice = text => set('notice', text);

function pause(value) {
  paused = value;
  const button = get('pause');
  button.title = value ? 'Resume motion' : 'Pause motion';
  button.setAttribute('aria-label', button.title);
  button.querySelector('path').setAttribute('d', value ? 'M6 4l9 6-9 6Z' : 'M6 4v12m8-12v12');
  if (paused) {
    release();
    if (!room) sky.draw(0);
  }
  readings();
}
get('pause').onclick = () => pause(!paused);
get('still').onclick = () => room?.paint(sky.g);
motion.onchange = event => pause(event.matches);

function readings() {
  const count = room?.players.length;
  get('still').hidden = !(room?.planes && paused);
  get('source').toggleAttribute('data-on', !!room?.planes);
  set('source', !room ? 'Browser illustration' : !room.planes ? 'Waiting for frames'
    : (paused ? 'Still' : 'Live') + ' · ' + count + (count === 1 ? ' player' : ' players'));
  set('hint', room ? 'Hold to pull · Arrows steer' : sky.word ? 'Try another scene' : 'Drag or use arrows to turn');
  const engine = room?.engine, jvm = room?.jvm;
  const live = engine?.state === 'live';
  set('engine', !room ? 'Local preview' : !live ? 'Starting swarm'
    : (engine.gpu ? 'GPU' : 'CPU') + ' · ' + engine.solver + ' · ' + engine.particles.toLocaleString('en') + ' particles');
  set('telemetry', !room ? 'No room connected' : room.fps ? room.fps + ' frames/s decoded' : '');
  set('jvm', jvm ? 'JDK ' + jvm.java.split(/[+-]/)[0] + ' · ' + jvm.heapMb + ' MB heap · ' +
      jvm.virtualThreads.toLocaleString('en') + ' virtual threads started' : '');
  set('solver', !live ? 'Swarm' : engine.gpu ? 'TornadoVM · GPU' : 'Swarm · CPU');
  const logo = engine?.gpu ? 'tornadovm.png' : 'quarkus.svg';
  if (!get('solver-logo').src.endsWith(logo)) get('solver-logo').src = '../src/main/resources/META-INF/resources/logos/' + logo;
}

function controls() {
  const live = !!room, ready = room?.llm === 'ready';
  get('connect').hidden = live;
  get('leave').hidden = !live;
  set('leave', room?.id ? 'Leave room' : 'Cancel connection');
  get('introduce').hidden = get('request').hidden = get('request').labels[0].hidden = !live;
  get('sample').hidden = get('example').hidden = get('example').labels[0].hidden = live;
  get('example').disabled = live;
  get('request').disabled = !ready;
  get('introduce').querySelector('button').disabled = !ready || !!welcome || !!cooldown;
  const send = get('direct').querySelector('button');
  send.disabled = live && (!ready || !!pending);
  send.textContent = !live ? 'Run example' : pending ? 'Waiting for room…' : 'Send to room';
  const states = {
    loading: 'The language model is loading. Try pulling the particles while you wait.',
    failed: 'The model failed to load. You can still pull the swarm or leave to try the examples.',
    off: 'The room model is off. Pull the particles or leave to run a scripted example.',
    ready: 'Send a prompt to change the scene. Introduce yourself for a line of commentary.'
  };
  set('lead', !live ? 'Try a scripted scene here or join a local room to ask the language model.'
    : states[room.llm] || 'Waiting for the room.');
  set('mode', live ? 'Local room' : 'Scripted example');
  set('director', !live ? 'Offline' : pending ? 'Thinking' : room.llm);
  readings();
}

function trace(ask, answer, result, ms) {
  set('ask', ask);
  set('answer', answer);
  set('result', result);
  set('time', ms == null ? '' : ms + ' ms');
}

function clearPending() {
  clearTimeout(pending);
  pending = null;
}
get('direct').onsubmit = event => {
  event.preventDefault();
  notice('');
  if (!room) {
    const sample = examples[get('example').selectedIndex];
    frozen = sample.mood === 'freeze';
    sky.galaxy(sample.text, sample.palette, true);
    trace('Example · “' + get('example').value + '”', describe(sample), 'Illustration in this browser');
    readings();
    return;
  }
  const text = get('request').value.trim();
  if (!text || pending || room.llm !== 'ready' || !room.send({t: 'chat', text})) return;
  const ask = 'Your request · “' + text + '”';
  trace(ask, 'Waiting for the director', describe(room.scene));
  pending = setTimeout(() => {
    clearPending();
    trace(ask, 'No reply yet', describe(room.scene));
    notice('The room has not answered. Try again when ready.');
    controls();
  }, 60000);
  controls();
};

get('sample').onclick = () => reader.sample('The galaxy spins in gold as the stars dance together.');
get('introduce').onsubmit = event => {
  event.preventDefault();
  const name = get('name').value.trim();
  if (!name || welcome || cooldown || room?.llm !== 'ready' || !room.send({t: 'name', name})) return;
  reader.caption('Waiting for the narrator…');
  welcome = setTimeout(() => {
    welcome = null;
    reader.caption('No introduction yet. The narrator takes a short break between lines.');
    controls();
  }, 30000);
  controls();
};

function commentary(event) {
  if (typeof event.data !== 'string' || room?.socket !== event.currentTarget) return;
  let m;
  try { m = JSON.parse(event.data); } catch { return; }
  if (m?.t === 'brain') set('brain', m.state);
  if (m?.t !== 'say') return;
  clearTimeout(welcome);
  welcome = null;
  reader.receive(m);
  clearTimeout(cooldown);
  cooldown = setTimeout(() => { cooldown = null; controls(); }, m.done === true ? 14000 : 12000);
  controls();
}

function message(m) {
  if (m.t === 'llm') {
    set('model', m.model ? 'Room model · ' + m.model : 'No room language model');
    if (m.state !== 'ready') reader.caption('Captions appear when the room narrator is ready.');
    else reader.caption('Introduce yourself to invite a comment from the narrator.');
  }
  if (m.t === 'scene') set('result', 'Current scene · ' + describe(m.scene));
  if (m.t === 'directed') {
    clearPending();
    trace(get('ask').textContent, 'Room reply · ' + describe(m.scene), 'Current scene · ' + describe(room.scene), m.ms);
    notice('');
  }
  if (m.t === 'busy') {
    clearPending();
    trace(get('ask').textContent, 'Director unavailable', 'Current scene · ' + describe(room.scene));
    notice('The director is busy or unavailable. Try again shortly.');
  }
  controls();
}

function frame() {
  const first = !get('source').hasAttribute('data-on');
  if (!paused || first) room.paint(sky.g);
  if (first || room.count === 0) readings();
}

function disconnected(reason) {
  clearPending();
  clearTimeout(welcome);
  clearTimeout(cooldown);
  room = welcome = cooldown = pointer = null;
  pulling = frozen = false;
  reader.reset();
  reader.caption('Try a sample caption or join a room for live commentary.');
  sky.galaxy();
  trace('Build a chat request from your words.', 'Choose a mood, colour and optional word.', 'Move the particles and stream the frames.');
  set('brain', '');
  set('model', 'No language model running on this page.');
  notice(reason);
  controls();
}

get('connect').onsubmit = event => {
  event.preventDefault();
  try {
    room = new Room(get('port').valueAsNumber, message, frame, disconnected);
    room.socket.addEventListener('message', commentary);
  } catch {
    return disconnected('Unable to open the room. Check your browser settings.');
  }
  reader.reset(true);
  reader.caption('Waiting for the room narrator.');
  room.paint(sky.g);
  trace('Ready for a prompt', 'Waiting for the room', 'Waiting for a scene');
  set('model', 'Connecting to the local room…');
  notice('');
  controls();
};
get('leave').onclick = () => room?.close('Left the room. Examples work offline.');
window.addEventListener('pagehide', () => {
  room?.close('');
  reader.reset();
});

const canvas = get('sky');
const clamp = (value, limit) => Math.max(0, Math.min(value, limit));
let lastMove = 0;

function release() {
  if (pulling) room?.send({t: 'move', active: false});
  pulling = false;
  pointer = null;
}

function steer(x, y, turn) {
  key = [clamp(x, W), clamp(y, H)];
  if (room?.id) {
    const now = performance.now(), h = W * 270 / 480;
    if (pulling && now - lastMove < 24) return;
    pulling = room.send({t: 'move', active: true, down: true, push: false,
      x: key[0] / h, y: clamp(key[1] - (H - h) / 2, h) / h});
    lastMove = now;
  } else if (!room && !sky.word) {
    sky.turn += turn / 160;
    if (paused || frozen) sky.draw(0);
  }
}

function aim(event) {
  const box = canvas.getBoundingClientRect();
  const x = (event.clientX - box.left) * W / box.width;
  const y = (event.clientY - box.top) * H / box.height;
  steer(x, y, pointer == null ? 0 : x - pointer);
  pointer = x;
}

canvas.onpointerdown = event => {
  if (!event.isPrimary || event.button !== 0) return;
  canvas.setPointerCapture(event.pointerId);
  aim(event);
};
canvas.onpointermove = event => {
  if (pointer != null && canvas.hasPointerCapture(event.pointerId)) aim(event);
};
canvas.onpointercancel = canvas.onpointerup = canvas.onlostpointercapture = release;
canvas.onkeydown = event => {
  if (event.key === 'Escape') return release();
  const dx = (event.key === 'ArrowRight') - (event.key === 'ArrowLeft');
  const dy = (event.key === 'ArrowDown') - (event.key === 'ArrowUp');
  if (dx || dy) {
    event.preventDefault();
    steer(key[0] + dx * 36, key[1] + dy * 36, (dx || dy) * 27);
  }
};
canvas.onkeyup = event => { if (event.key.startsWith('Arrow')) release(); };
canvas.onblur = window.onblur = release;

function animate(now) {
  requestAnimationFrame(animate);
  if (paused || room || sky.word || frozen || now - lastPaint < 32) return;
  sky.draw(Math.min(2.5, (now - lastPaint) * .06));
  lastPaint = now;
}
pause(paused);
controls();
requestAnimationFrame(animate);
