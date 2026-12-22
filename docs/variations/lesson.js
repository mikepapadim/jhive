// One connection, one player, at most one unanswered drawing. The wire protocol has
// player IDs on guesses but no request IDs, so a timeout ends the session.
class Lesson {
  constructor(port, changed, frame, closed) {
    this.changed = changed;
    this.frame = frame;
    this.closed = closed;
    this.phase = 'join';
    this.socket = new WebSocket('ws://127.0.0.1:' + port + '/hive');
    this.socket.onclose = () => this.close('Connection closed. Check the local port and try again.');
    this.socket.onmessage = event => {
      if (!this.socket) return;
      if (typeof event.data !== 'string') return this.frame(event.data);
      let m;
      try { m = JSON.parse(event.data); } catch { return; }
      this.receive(m);
    };
    this.watch(15, 'No jHive greeting. Check the local port.');
  }

  watch(seconds, warning) {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.close(warning), seconds * 1000);
  }

  close(reason) {
    if (!this.socket) return;
    clearTimeout(this.timer);
    this.socket.close();
    this.socket = null;
    this.closed(reason);
  }

  reset() {
    this.original = this.before = this.after = this.fresh = null;
    this.target = null;
    this.phase = 'draw';
    this.changed();
  }

  send(phase, text) {
    if (this.socket?.readyState !== WebSocket.OPEN) return this.close('Room unavailable. Please reconnect.');
    this.phase = phase;
    this.watch(phase === 'learning' ? 120 : 25, 'No answer in time. Reconnect for a new lesson.');
    this.socket.send(text);
    this.changed();
  }

  ask(text) {
    if (this.phase === 'draw') {
      this.original = text;
      this.send('first', text);
    } else if (this.phase === 'test' && text !== this.original) this.send('checking', text);
  }

  teach(index) {
    if (this.phase !== 'label' || this.classes[index] == null) return;
    this.target = index;
    this.baseline = this.brain.steps;
    this.accepted = false;
    this.send('learning', JSON.stringify({t: 'teach', label: index}));
  }

  receive(m) {
    switch (m?.t) {
      case 'hello':
        if (!m.id || m.width !== 480 || m.height !== 270 || !Array.isArray(m.classes) || !m.classes.length) {
          return this.close('Incompatible jHive greeting.');
        }
        this.id = m.id;
        this.classes = m.classes;
        this.maps = m.maps;
        this.side = m.mapSide;
        this.watch(180, 'The learner is still starting. Check the server and its training data.');
        break;
      case 'engine':
        if (m.state === 'failed') return this.close('The swarm stopped. Check the server log.');
        this.engine = m;
        break;
      case 'tick':
        if (!this.id) return;
        if (m.players?.length !== 1 || m.players[0].id !== this.id) {
          return this.close('Another player is in this room. Use an empty room for a fair comparison.');
        }
        if (this.player) return;
        this.player = m.players[0].name;
        break;
      case 'brain':
        if (m.state === 'failed') return this.close('The learner stopped. Check the server log.');
        if (m.state === 'off' && this.engine?.state === 'live') {
          return this.close('Learning is off. Start a room with learning enabled.');
        }
        if (m.state === 'learning' && m.steps > (this.brain?.steps ?? 0)) {
          this.watch(120, 'Training stalled. Check the server and reconnect.');
        }
        this.brain = m;
        if (m.state === 'learning' && this.phase !== 'join' && this.phase !== 'learning') {
          return this.close('Another lesson started. Reconnect to compare one lesson at a time.');
        }
        break;
      case 'taught':
        if (this.phase !== 'learning' || m.name !== this.player || m.label !== this.target) {
          return this.close('Another lesson was accepted. Use an empty room and try again.');
        }
        this.accepted = true;
        break;
      case 'guess': {
        if (m.player !== this.id) return;
        const key = {first: 'before', replaying: 'after', checking: 'fresh'}[this.phase];
        if (!key) return;
        const p = m.probabilities;
        if (!Array.isArray(p) || p.length !== this.classes.length || !p.every(v => Number.isFinite(v) && v >= 0 && v <= 1)
            || Math.abs(p.reduce((a,b) => a+b, 0) - 1) > .001) return this.close('The room returned invalid scores.');
        clearTimeout(this.timer);
        this[key] = {scores: p, top: p.indexOf(Math.max(...p)), maps: m.maps};
        this.phase = {before: 'label', after: 'compare', fresh: 'result'}[key];
        break;
      }
      default: return;
    }

    const ready = this.brain?.state === 'ready' && Number.isInteger(this.brain.steps);
    if (this.phase === 'join' && this.player && ready) {
      clearTimeout(this.timer);
      return this.reset();
    }
    // 'taught' acknowledges queueing. The learner publishes 'ready' at the end of training.
    if (this.phase === 'learning' && this.accepted && ready && this.brain.steps > this.baseline) {
      return this.send('replaying', this.original);
    }
    this.changed();
  }
}
