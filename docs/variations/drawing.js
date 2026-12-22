// Local ink only. The room receives the same rounded coordinates on both attempts.
class Drawing {
  constructor(canvas, change) {
    this.canvas = canvas;
    this.g = canvas.getContext('2d');
    this.change = change;
    this.strokes = [];
    this.editable = true;
    this.backdrop = document.createElement('canvas');
    this.backdrop.width = canvas.width;
    this.backdrop.height = canvas.height;
    const g = this.backdrop.getContext('2d');
    const light = g.createRadialGradient(440, 290, 40, 440, 290, 470);
    light.addColorStop(0, '#30152f');
    light.addColorStop(.64, '#17142b');
    light.addColorStop(1, '#090b19');
    g.fillStyle = light;
    g.fillRect(0, 0, canvas.width, canvas.height);
    for (let i = 0; i < 1450; i++) {
      const size = .5 + Math.random() ** 3 * 1.8;
      g.fillStyle = i % 3 ? '#c1abff5e' : '#fff8eca8';
      g.fillRect(Math.random() * canvas.width, Math.random() * canvas.height, size, size);
    }
    const position = e => {
      const r = canvas.getBoundingClientRect();
      return this.bound((e.clientX - r.left) * canvas.width / r.width, (e.clientY - r.top) * canvas.height / r.height);
    };
    canvas.onpointerdown = e => {
      if (!this.editable || !e.isPrimary || e.button !== 0) return;
      canvas.setPointerCapture(e.pointerId);
      this.cursor = null;
      this.start(position(e));
    };
    canvas.onpointermove = e => {
      if (this.line && canvas.hasPointerCapture(e.pointerId)) this.extend(position(e));
    };
    canvas.onpointerup = canvas.onpointercancel = canvas.onlostpointercapture = e => {
      if (e.isPrimary) this.line = null;
    };
    canvas.onkeydown = e => {
      if (!this.editable) return;
      const dx = (e.key === 'ArrowRight') - (e.key === 'ArrowLeft');
      const dy = (e.key === 'ArrowDown') - (e.key === 'ArrowUp');
      if (!dx && !dy && e.key !== ' ' && e.key !== 'Escape') return;
      e.preventDefault();
      const [x,y] = this.cursor ?? [480,270];
      this.cursor = this.bound(x + dx * 18, y + dy * 18);
      if (e.key === 'Escape') this.line = this.cursor = null;
      else if (e.key === ' ' && !e.repeat) {
        if (this.line) this.line = null;
        else return this.start(this.cursor);
      } else if (this.line) return this.extend(this.cursor);
      this.paint();
    };
    canvas.onblur = () => {
      if (this.cursor) {
        this.line = this.cursor = null;
        this.paint();
      }
    };
  }

  bound(x, y) {
    return [Math.max(0, Math.min(960, x)), Math.max(0, Math.min(540, y))];
  }

  setEditable(value) {
    this.editable = value;
    this.canvas.tabIndex = value ? 0 : -1;
    this.canvas.setAttribute('aria-disabled', !value);
    this.canvas.setAttribute('aria-label', value ? 'Draw here' : 'Submitted drawing');
    this.cursor = this.line = null;
    this.paint();
  }

  reset(example = false) {
    this.strokes = [];
    this.line = this.cursor = null;
    this.example = example;
    if (example) {
      const line = [];
      for (let i = 0; i <= 144; i++) {
        const a = i * Math.PI / 72;
        const y = 13 * Math.cos(a) - 5 * Math.cos(2*a) - 2 * Math.cos(3*a) - Math.cos(4*a);
        line.push([480 + 202 * Math.sin(a) ** 3, 240 - y * 12.6]);
      }
      this.strokes.push(line);
    }
    this.paint();
    this.change();
  }

  undo() {
    this.line = this.cursor = null;
    this.strokes.pop();
    this.example = false;
    this.paint();
    this.change();
  }

  start(point) {
    if (this.example) {
      this.example = false;
      this.strokes = [];
    }
    if (this.strokes.length >= 40 || this.full()) return this.change('Drawing full. Undo a stroke or clear to continue.');
    this.line = [point];
    this.strokes.push(this.line);
    this.paint();
    this.change();
  }

  full() {
    return this.strokes.reduce((n, s) => n + s.length, 0) >= 2000;
  }

  extend(point) {
    if (this.full()) return this.change('Drawing full. Undo a stroke or clear to continue.');
    const [x,y] = this.line.at(-1);
    if (Math.hypot(point[0] - x, point[1] - y) < 4) return;
    this.line.push(point);
    this.paint();
  }

  message() {
    const strokes = this.strokes.map(line => line.flatMap(pair => pair.map(v => +(v / 540).toFixed(4))));
    return JSON.stringify({t: 'doodle', strokes});
  }

  paint() {
    const g = this.g;
    g.drawImage(this.backdrop, 0, 0);
    g.save();
    g.lineJoin = g.lineCap = 'round';
    g.globalCompositeOperation = 'lighter';
    const ink = g.createLinearGradient(360, 110, 612, 400);
    ink.addColorStop(0, '#ffb673');
    ink.addColorStop(.5, '#ff5391');
    ink.addColorStop(1, '#a56eff');
    g.beginPath();
    for (const [first, ...rest] of this.strokes) {
      g.moveTo(...first);
      g.lineTo(...first);
      for (const point of rest) g.lineTo(...point);
    }
    for (const [width, alpha] of [[43,.045],[23,.11],[12,.28],[5,.85],[1.8,1]]) {
      g.lineWidth = width;
      g.globalAlpha = alpha;
      g.strokeStyle = width < 2 ? 'white' : ink;
      g.stroke();
    }
    // A repeatable scattering so the drawing stays still between edits.
    let seed = 43;
    const random = () => (seed = seed * 16807 % 2147483647) / 2147483647;
    g.globalAlpha = 1;
    for (const line of this.strokes) {
      for (const [x,y] of line) {
        for (let i = 0; i < 14; i++) {
          const a = random() * Math.PI * 2, r = random() ** 2 * 56, s = .65 + random() ** 3 * 3;
          g.fillStyle = i % 4 ? ink : 'white';
          g.fillRect(x + Math.cos(a)*r, y + Math.sin(a)*r, s, s);
        }
      }
    }
    g.restore();
    if (this.cursor) {
      g.beginPath();
      g.arc(...this.cursor, 12, 0, Math.PI * 2);
      g.strokeStyle = this.line ? '#ffba68' : '#fff';
      g.lineWidth = 3;
      g.stroke();
    }
  }
}
