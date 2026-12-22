const el = id => document.getElementById(id);
const show = (id, yes) => el(id).hidden = !yes;
const text = (id, value) => {
  if (el(id).textContent !== value) el(id).textContent = value;
};
const reduced = matchMedia('(prefers-reduced-motion: reduce)');
let room, screen, view, paused = reduced.matches, frame, decoding, changesShown;
const phase = () => room?.phase ?? 'offline';
const drawing = new Drawing(el('pad'), (warning = '') => {
  text('warning', warning);
  controls();
});

function controls() {
  const empty = !drawing.strokes.length;
  el('clear').disabled = el('undo').disabled = empty;
  if (view === 'pad') text('source', drawing.example ? 'Local example' : drawing.editable ? 'Your drawing' : 'Submitted drawing');
  el('action').disabled = phase() === 'label' ? !el('target').value : drawing.editable && empty;
}
function percent(number) {
  if (number > 0 && number < .0005) return '<0.1%';
  if (number < 1 && number > .9995) return '>99.9%';
  return (number * 100).toFixed(1) + '%';
}
const nameOf = index => room.classes[index];
const label = () => nameOf(room.target);
const guess = result => nameOf(result.top) + ' · ' + percent(result.scores[result.top]);

function scoreCard(id, result, index) {
  const card = el(id);
  const known = result && index != null;
  card.querySelector('strong').textContent = result ? nameOf(result.top) : '—';
  card.querySelector('span').textContent = result ? 'Top · ' + percent(result.scores[result.top]) : 'After lesson';
  card.querySelector('.track').hidden = !known;
  card.querySelector('.track div').style.width = known ? result.scores[index] * 100 + '%' : '0';
  card.querySelector('small').textContent = known ? nameOf(index) + ' ' + percent(result.scores[index]) : '';
}
function scores() {
  const {before, after, target} = room;
  const index = target ?? (el('target').value ? Number(el('target').value) : null);
  scoreCard('before', before, index);
  scoreCard('after', after, index);
  if (!after) return text('delta', '');
  const difference = (after.scores[index] - before.scores[index]) * 100;
  const magnitude = Math.abs(difference) > 99.95 ? 'over 99.9' : Math.abs(difference).toFixed(1);
  const movement = !difference ? 'stayed the same' : Math.abs(difference) < .05 ? 'changed by under 0.05 points'
    : (difference > 0 ? 'rose' : 'fell') + ' by ' + magnitude + ' percentage points';
  text('delta', 'Same drawing. The ' + label() + ' score ' + movement + '.');
}
function choices() {
  const target = el('target');
  target.replaceChildren(new Option('Choose a label', ''));
  for (const [index, name] of room.classes.entries()) {
    const option = new Option(name, String(index));
    option.selected = drawing.example && name === 'heart';
    target.add(option);
  }
  target.onchange = () => {
    controls();
    scores();
  };
}

function instructions() {
  const title = text => el('title').textContent = text;
  const guide = text => el('guide').textContent = text;
  switch (phase()) {
    case 'offline':
      title('What will it see?');
      guide('Join an empty local jHive room with learning enabled. Your drawing stays here until you ask for a guess.');
      break;
    case 'join':
      title('Getting ready');
      guide('Waiting for a solo room and a trained network. The first run can take a moment.');
      break;
    case 'draw':
      title('What will it see?');
      guide('Ask jitNN to classify the drawing. You’ll see its first guess before you tell it the answer.');
      break;
    case 'first':
    case 'checking':
      title('Reading the drawing');
      guide('Waiting for the network’s guess.');
      break;
    case 'label':
      title('It sees “' + nameOf(room.before.top) + '”.');
      guide('Choose the correct label to teach it.');
      break;
    case 'learning':
      title('Learning from you');
      guide('The network is practising. The replay starts when the lesson finishes.');
      break;
    case 'replaying':
      title('Trying it again');
      guide('The same strokes went back to the network. Waiting for the second guess.');
      break;
    case 'compare': {
      const was = room.before.top === room.target, now = room.after.top === room.target;
      title(now ? was ? 'Right both times.' : 'It got it this time!' : was ? 'A miss on replay.' : 'It missed again.');
      guide('You taught it “' + label() + '”. Will it recognise a different one?');
      break;
    }
    case 'test':
      title('Draw “' + label() + '” again.');
      guide('Draw it a little differently. This check won’t teach the network again.');
      break;
    case 'result':
      title(room.fresh.top === room.target ? 'It recognised the new one!' : 'It missed the new one.');
      guide('One new drawing is a spot check. It can’t tell you the model’s overall accuracy.');
      text('fresh', 'New drawing · ' + guess(room.fresh) + (room.fresh.top === room.target ? ''
        : ' · ' + label() + ' ' + percent(room.fresh.scores[room.target])));
      break;
  }
}

// The first layer is a set of paired heatmaps. Use the same scale on both rows.
function heatmaps(difference = false) {
  changesShown = difference;
  const {before, after, fresh, side, maps} = room;
  const rows = fresh ? [['New drawing', fresh.maps]] : [['Before', before.maps]];
  if (difference) {
    const change = after.maps.map((v, i) => v - before.maps[i]);
    rows[0] = ['Weaker after teaching', change.map(v => Math.max(-v, 0))];
    rows.push(['Stronger after teaching', change.map(v => Math.max(v, 0))]);
  } else if (after && !fresh) rows.push(['Replay', after.maps]);
  const ceiling = Math.max(...rows.flatMap(([,r]) => r)) || 1;
  text('difference', difference ? 'Show both' : 'Show changes');
  text('hint', difference ? 'Each cell shows the change in one filter’s response. Both rows use the largest absolute change as their scale.'
    : 'Each tile shows a filter. Brighter cells mean a stronger response. Paired rows share a scale.');
  el('maps').replaceChildren();
  for (const [index, [name, values]] of rows.entries()) {
    const row = document.createElement('section'), heading = document.createElement('b');
    heading.textContent = name;
    row.append(heading);
    for (let k = 0; k < maps; k++) {
      const tile = document.createElement('canvas');
      tile.width = tile.height = side;
      tile.setAttribute('aria-label', name + ' · Feature map ' + (k + 1));
      const g = tile.getContext('2d');
      for (let i = 0; i < side * side; i++) {
        const value = values[k * side * side + i] / ceiling;
        const hue = difference && index === 1 ? 195 - 40 * value : 265 + 130 * value;
        g.fillStyle = 'hsl(' + hue + ' 97% ' + (8 + 78 * value) + '%)';
        g.fillRect(i % side, Math.floor(i / side), 1, 1);
      }
      row.append(tile);
    }
    el('maps').append(row);
  }
}
function canShowMaps() {
  const {maps, side, before, after, fresh} = room;
  return !!before && maps === 8 && side === 14 && [before, after, fresh].every(r => !r ||
    (Array.isArray(r.maps) && r.maps.length === maps * side * side && r.maps.every(Number.isFinite)));
}

async function paintFrame() {
  if (!frame || view !== 'swarm' || decoding) return;
  const owner = room;
  decoding = true;
  try {
    const stream = frame.stream().pipeThrough(new DecompressionStream('deflate'));
    const bytes = new Uint8Array(await new Response(stream).arrayBuffer());
    if (owner !== room || view !== 'swarm') return;
    if (bytes.length !== 2 * 480 * 270) throw Error('Wrong frame size');
    const g = el('swarm').getContext('2d');
    const image = g.createImageData(480, 270);
    for (let i = 0; i < 480 * 270; i++) {
      const v = bytes[i] / 255, shine = 196 * v ** 6;
      image.data[4*i] = 9 + 380 * v * v;
      image.data[4*i + 1] = 9 + 101 * v * v + shine;
      image.data[4*i + 2] = 21 + 257 * v * v + shine;
      image.data[4*i + 3] = 255;
    }
    g.putImageData(image, 0, 0);
  } catch {
    if (owner === room) {
      chooseView('pad');
      text('warning', 'Cannot decode the swarm. You can still compare scores.');
    }
  } finally {
    decoding = false;
  }
}
function setMotion(value) {
  paused = value;
  text('pause', paused ? 'Play' : 'Pause');
  if (view === 'swarm') text('source', paused ? 'Room snapshot' : 'Live swarm');
}
function chooseView(next) {
  view = next;
  for (const button of document.querySelectorAll('[data-view]')) {
    show(button.dataset.view, button.dataset.view === next);
    button.setAttribute('aria-pressed', button.dataset.view === next);
  }
  show('pause', next === 'swarm');
  show('difference', next === 'maps' && !!room.after && !room.fresh);
  if (next === 'maps') {
    heatmaps();
    text('source', 'jitNN · First layer');
  } else if (next === 'swarm') {
    setMotion(paused);
    text('hint', 'The swarm follows your strokes, even when the classifier guesses wrong.');
    paintFrame();
  } else {
    controls();
    text('hint', drawing.editable ? 'Draw here. With the canvas focused, use the arrows to move and Space to start or end a stroke.'
      : 'These are the strokes you submitted.' + (canShowMaps() ? ' Switch to First layer to see the network’s response.' : ''));
  }
}
for (const button of document.querySelectorAll('[data-view]')) button.onclick = () => chooseView(button.dataset.view);
el('pause').onclick = () => setMotion(!paused);
el('difference').onclick = () => heatmaps(!changesShown);
reduced.onchange = event => setMotion(event.matches);

function changed() {
  const next = phase(), brain = room?.brain;
  const waiting = next === 'join', edit = ['offline','join','draw','test'].includes(next);
  text('status', !room ? 'Offline' : waiting ? 'Connecting' : 'Solo room');
  el('status').toggleAttribute('data-on', !!room?.player);
  const engine = room?.engine;
  text('device', engine?.state === 'live' ? 'Swarm · ' + (engine.gpu ? 'GPU' : 'CPU') + ' · ' + engine.solver : 'jitNN · Classifier');
  text('steps', brain?.steps != null ? 'Training steps · ' + brain.steps.toLocaleString('en') : '');
  show('progress', brain?.state === 'learning');
  if (brain?.state === 'learning') text('progress', 'jitNN · Training step ' + brain.steps.toLocaleString('en'));
  if (next === screen) return;
  screen = next;
  document.body.toggleAttribute('data-joined', !!room);
  const step = ['label','learning','replaying'].includes(next) ? 1 : ['compare','test','checking','result'].includes(next) ? 2 : 0;
  document.querySelectorAll('li').forEach((item, i) => {
    if (i === step) item.setAttribute('aria-current', 'step');
    else item.removeAttribute('aria-current');
  });
  const button = {draw: 'Ask for a guess', label: 'Teach and replay', compare: 'Try a fresh drawing',
    test: 'Check new drawing', result: 'Try another drawing'}[next];
  text('warning', '');
  instructions();
  show('leave', !!room);
  show('connect', !room);
  show('tools', edit);
  show('heart', next !== 'test');
  show('views', !edit);
  show('label', next === 'label');
  show('scores', !!room?.before);
  show('fresh', next === 'result');
  show('reset', ['label','compare','test','result'].includes(next));
  show('action', !!button);
  text('action', button ?? '');
  drawing.setEditable(edit);
  if (next === 'label') choices();
  if (room?.before) scores();
  document.querySelector('[data-view=maps]').disabled = !room || !canShowMaps();
  document.querySelector('[data-view=swarm]').disabled = !frame;
  chooseView(edit ? 'pad' : next === 'compare' && canShowMaps() ? 'maps' : frame ? 'swarm' : 'pad');
  controls();
}

el('heart').onclick = () => drawing.reset(true);
el('undo').onclick = () => drawing.undo();
el('clear').onclick = () => drawing.reset();
el('reset').onclick = () => {
  drawing.reset();
  room.reset();
};
el('action').onclick = () => {
  switch (phase()) {
    case 'draw':
    case 'test': {
      if (!drawing.strokes.length) return;
      const message = drawing.message();
      if (message === room.original) return text('warning', 'Change the drawing a little before trying again.');
      room.ask(message);
      break;
    }
    case 'label':
      if (el('target').value) room.teach(Number(el('target').value));
      break;
    case 'compare':
    case 'result':
      room.fresh = null;
      room.phase = 'test';
      drawing.reset();
      changed();
      el('pad').focus();
      break;
  }
};

function receiveFrame(blob) {
  const first = !frame;
  frame = blob;
  if (first) document.querySelector('[data-view=swarm]').disabled = false;
  if (!paused && view === 'swarm') paintFrame();
}
function disconnected(reason) {
  frame = room = null;
  el('maps').replaceChildren();
  el('swarm').getContext('2d').clearRect(0, 0, 480, 270);
  changed();
  text('warning', reason);
}
el('connect').onsubmit = event => {
  event.preventDefault();
  try {
    room = new Lesson(el('port').valueAsNumber, changed, receiveFrame, disconnected);
    changed();
  } catch {
    disconnected('Could not open a local connection. Check your browser settings.');
  }
};
el('leave').onclick = () => room?.close('');
window.addEventListener('pagehide', () => room?.close(''));
drawing.reset(true);
changed();
