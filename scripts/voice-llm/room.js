import {Field} from './field.js';

const $ = id => document.getElementById(id);
const field = new Field($('field'));
const audio = $('audio');
const examples = [
  {mood: 'vortex', palette: 'neon', text: ''},
  {mood: 'calm', palette: 'gold', text: 'JAVA'},
  {mood: 'freeze', palette: 'ice', text: ''}
];
const names = ['Neon galaxy', 'Java in gold', 'Frozen light'];
let current, socket, pending, clip, peaks, canSpeak = false;
let angle = 0, lastPaint = 0, lastSample = 0, frames = 0, redrawWave = true;
const note = message => $('feedback').textContent = message;
const status = message => $('phase').textContent = message;

function controls() {
  redrawWave = true;
  const busy = pending || !audio.paused;
  $('speak').disabled = !canSpeak || !current;
  $('speak').hidden = !canSpeak;
  $('speak').toggleAttribute('data-stop', !!busy);
  $('speak').querySelector('span').textContent = busy ? 'Stop' : clip ? 'Speak again' : 'Speak scene';
  $('replay').hidden = !clip || !!busy;
  $('download').hidden = !clip;
}

function stop() {
  if (pending) {
    const {id, controller} = pending;
    pending = null;
    controller.abort();
    fetch('/cancel', {method: 'POST', headers: headers(id), keepalive: true}).catch(() => {});
    $('caption').textContent = 'Generation stopped. Choose a scene or try again.';
  }
  audio.pause();
  audio.currentTime = 0;
  status('Stopped');
  controls();
}

function clearClip() {
  stop();
  if (clip) {
    audio.removeAttribute('src');
    audio.load();
    URL.revokeObjectURL(clip);
    clip = peaks = null;
    $('download').removeAttribute('href');
  }
  $('details').textContent = canSpeak ? '' : 'Start VoiceRoom with local model files to hear the scene.';
  $('caption').textContent = canSpeak ? 'Let the model describe this scene in its own voice.' :
    'Read the scene and any room commentary here. Voice is off.';
  status(canSpeak ? 'Ready' : 'Captions');
  controls();
}

function show(scene, title) {
  current = scene;
  clearClip();
  $('title').textContent = title;
  $('description').textContent = scene ? [scene.mood, scene.palette, scene.text].filter(Boolean).join(' · ') : '';
  if (!canSpeak && scene) $('caption').textContent = title + ' · ' + $('description').textContent;
}

const headers = id => ({'Content-Type': 'application/json', 'X-Request-Id': id});
const seconds = ms => (ms / 1000).toFixed(2) + ' s';

async function play() {
  const requested = clip;
  try {
    await audio.play();
  } catch {
    if (requested === clip) {
      status('Clip ready');
      note('Playback was blocked. Press Replay or save the WAV file.');
    }
  }
  controls();
}

async function speak() {
  if (pending || !audio.paused) return stop();
  if (!current || !canSpeak) return;
  clearClip();
  const id = crypto.randomUUID(), controller = new AbortController();
  pending = {id, controller};
  status('Generating');
  $('caption').textContent = 'Composing a spoken reaction…';
  controls();
  try {
    const response = await fetch('/speak', {
      method: 'POST', headers: headers(id), body: JSON.stringify(current), signal: controller.signal
    });
    if (response.status === 204) throw new Error('Generation stopped.');
    const reply = await response.json();
    if (pending?.id !== id) return;
    if (!response.ok) throw new Error(reply.error || 'The model could not finish this reply.');
    $('caption').textContent = reply.caption;
    if (!reply.wav) {
      status('Caption only');
      $('details').textContent = 'The model did not return usable audio.';
      return;
    }
    const bytes = Uint8Array.from(atob(reply.wav), c => c.charCodeAt(0));
    peaks = envelope(bytes);
    clip = URL.createObjectURL(new Blob([bytes], {type: 'audio/wav'}));
    $('details').textContent = (reply.firstAudioMs < 0 ? '' : 'First audio ' + seconds(reply.firstAudioMs) + ' · ') +
      'Total ' + seconds(reply.totalMs);
    audio.src = $('download').href = clip;
    pending = null;
    await play();
  } catch (error) {
    if (pending?.id !== id) return;
    status('Unavailable');
    $('caption').textContent = error.message;
  } finally {
    if (pending?.id === id) pending = null;
    controls();
  }
}
$('speak').onclick = speak;
$('replay').onclick = play;
audio.onplaying = () => { status('Playing'); controls(); };
audio.onended = () => { status('Clip ready'); controls(); };
audio.onerror = () => {
  if (!clip) return;
  status('Caption only');
  note('This browser could not play the clip. You can still save the WAV.');
  controls();
};

// Only one WebSocket per page. Never open a second connection for narration.
function example(index) {
  field.illustrate(index);
  $('examples').querySelectorAll('button').forEach((b, i) => b.setAttribute('aria-pressed', i === index));
  $('source').textContent = 'Illustration';
  $('source').removeAttribute('data-live');
  $('signal').textContent = '';
  show(examples[index], names[index]);
}

for (const b of $('examples').querySelectorAll('button')) b.onclick = () => example(Number(b.dataset.example));

function offline(reason) {
  const ws = socket;
  socket = null;
  ws?.close();
  $('examples').hidden = false;
  $('command').hidden = true;
  $('send').disabled = $('prompt').disabled = true;
  $('port').disabled = false;
  $('connect').textContent = 'Connect to jHive';
  $('room-caption').hidden = true;
  $('room-caption').querySelector('span').textContent = '';
  example(0);
  note(reason);
}

function join(port) {
  const ws = new WebSocket('ws://127.0.0.1:' + port + '/hive');
  ws.binaryType = 'arraybuffer';
  socket = ws;
  let width, height, saying, engine = '', players = 0, decoding = false;
  frames = 0;
  lastSample = performance.now();
  field.reset();
  show(null, 'Opening room…');
  $('signal').textContent = '';
  $('source').textContent = 'Connecting';
  $('examples').hidden = $('port').disabled = true;
  $('command').hidden = false;
  $('send').disabled = $('prompt').disabled = true;
  $('connect').textContent = 'Disconnect';
  note('Waiting for jHive on port ' + port + '…');
  const timeout = setTimeout(() => {
    if (socket === ws && !width) offline('No jHive greeting. Check your local server and port.');
  }, 8000);
  ws.onclose = () => {
    clearTimeout(timeout);
    if (socket === ws) offline('Connection closed. Check the port and reconnect when ready.');
  };
  ws.onmessage = async event => {
    if (socket !== ws) return;
    if (typeof event.data !== 'string') {
      if (!width || decoding) return;
      decoding = true;
      try {
        const input = new Blob([event.data]).stream().pipeThrough(new DecompressionStream('deflate'));
        const data = new Uint8Array(await new Response(input).arrayBuffer());
        if (socket !== ws) return;
        if (data.length !== width * height * 2) throw new Error('wrong frame length');
        field.frame(data, width, height, current?.palette);
        frames++;
        $('source').textContent = players ? 'Live · ' + players + (players === 1 ? ' player' : ' players') : 'Live';
        $('source').setAttribute('data-live', '');
        const now = performance.now();
        if (now - lastSample >= 1000) {
          $('signal').textContent = engine + ' · ' + Math.round(1000 * frames / (now - lastSample)) + ' frames/s';
          lastSample = now;
          frames = 0;
        }
      } catch {
        if (socket === ws) offline('Could not decode the swarm. Use a browser with DecompressionStream.');
      } finally {
        decoding = false;
      }
      return;
    }
    let m;
    try { m = JSON.parse(event.data); } catch { return; }
    switch (m?.t) {
      case 'hello':
        if (m.width !== 480 || m.height !== 270) return offline('Unrecognised jHive frame dimensions.');
        clearTimeout(timeout);
        width = m.width;
        height = m.height;
        $('source').textContent = 'Waiting for frames';
        break;
      case 'tick': players = m.players.length; break;
      case 'engine':
        if (m.state === 'failed') return offline('The swarm stopped. Check the jHive server log.');
        if (m.state === 'live') engine = (m.gpu ? 'GPU' : 'CPU') + ' · ' + m.solver + ' · ' + m.particles.toLocaleString('en') + ' particles';
        break;
      case 'llm':
        $('send').disabled = $('prompt').disabled = m.state !== 'ready';
        note({
          ready: canSpeak ? 'Send a prompt to the room, then speak the resulting scene.' : 'Send a prompt to change the room scene.',
          off: 'The room director is off. Live frames still work.',
          loading: 'The room director is loading. Live frames still work.',
          failed: 'The room director could not load. The local narrator is independent.'
        }[m.state] || 'Room director unavailable.');
        break;
      case 'busy': note('The room director is busy or unavailable. Try again shortly.'); break;
      case 'scene': {
        if (current) note(canSpeak ? 'New room scene. Select Speak scene for a fresh reaction.' : 'The room scene has changed.');
        const {mood, palette, text} = m.scene;
        if (field.paused) field.reset();
        show({mood, palette, text}, text || (mood === 'vortex' ? 'Spiral swarm' : 'Shared swarm'));
        break;
      }
      case 'say': {
        const caption = $('room-caption').querySelector('span');
        if (saying !== m.id) { saying = m.id; caption.textContent = ''; }
        caption.textContent += m.text;
        $('room-caption').hidden = false;
        break;
      }
    }
  };
}

$('join').onsubmit = event => {
  event.preventDefault();
  if (socket) return offline('Disconnected. The examples work offline.');
  join($('port').valueAsNumber);
};
$('command').onsubmit = event => {
  event.preventDefault();
  const text = $('prompt').value.trim();
  if (!text || $('send').disabled || socket?.readyState !== WebSocket.OPEN) return;
  socket.send(JSON.stringify({t: 'chat', text}));
  note('Sent to the local director. Waiting for a room scene…');
};
window.addEventListener('pagehide', () => offline('Disconnected. Reconnect for live frames.'));
$('info').onclick = () => $('help').showModal();

function motion() {
  redrawWave = true;
  const label = field.paused ? 'Resume motion' : 'Pause motion';
  $('pause').title = label;
  $('pause').setAttribute('aria-label', label);
  $('pause').querySelector('path').setAttribute('d', field.paused ? 'M6 3l11 7-11 7z' : 'M5 4h3v12H5zm7 0h3v12h-3z');
}
$('pause').onclick = () => { field.paused = !field.paused; motion(); };

// Read the PCM data chunk once and draw its actual peaks during replay.
function envelope(bytes) {
  const view = new DataView(bytes.buffer);
  for (let offset = 12; offset + 8 <= bytes.length;) {
    const length = view.getUint32(offset + 4, true);
    if (offset + 8 + length > bytes.length) break;
    if (view.getUint32(offset) === 0x64617461) { // 'data'
      const levels = new Float32Array(80);
      for (let i = 0; i + 1 < length; i += 2) {
        const bin = Math.floor(i * levels.length / length);
        levels[bin] = Math.max(levels[bin], Math.abs(view.getInt16(offset + 8 + i, true)) / 32768);
      }
      return levels;
    }
    offset += 8 + length + (length % 2);
  }
  return null;
}

function animate(now) {
  requestAnimationFrame(animate);
  if (now - lastPaint > 40) {
    if (!field.paused && field.example === 0) {
      angle += Math.min(80, now - lastPaint) * .000045;
      field.paint(angle);
    }
    lastPaint = now;
    if (!redrawWave && (field.paused || (!pending && audio.paused))) return;
    redrawWave = false;
    const g = $('wave').getContext('2d');
    g.clearRect(0, 0, 720, 130);
    const t = !field.paused && (pending || !audio.paused) ? now * .004 : 0;
    for (let i = 0; i < 80; i++) {
      const centre = Math.exp(-(((i - 40) / 22) ** 2));
      const h = peaks ? 4 + 114 * Math.sqrt(peaks[i]) : 4 + centre * (24 + 70 * Math.sin(i * 3.5 + t) ** 2 + 23 * Math.cos(i * 2.3 - t) ** 2);
      const lit = peaks ? (field.paused || i / 80 < audio.currentTime / audio.duration ? 1 : .45) : .28 + .72 * centre;
      g.fillStyle = 'rgba(255,182,89,' + lit + ')';
      g.beginPath();
      g.roundRect(i * 9 + 1, (130 - h) / 2, 5, h, 3);
      g.fill();
    }
  }
}

try {
  const response = await fetch('/status');
  canSpeak = (await response.json()).voice;
  $('model').textContent = canSpeak ? 'LFM3-Omni · CPU' : 'Captions only';
  $('model').toggleAttribute('data-on', canSpeak);
} catch {
  $('model').textContent = 'Voice process offline';
}
example(0);
motion();
requestAnimationFrame(animate);
