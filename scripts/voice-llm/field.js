// The offline drawings are illustrations. A live frame uses only the room's two byte planes.
const colours = {
  aurora: [[12, 57, 110], [14, 180, 161], [143, 254, 160]],
  ember:  [[103, 20, 38], [247, 66, 22], [255, 215, 91]],
  ice:    [[20, 47, 105], [28, 146, 246], [191, 239, 255]],
  neon:   [[57, 43, 178], [160, 49, 246], [255, 113, 197]],
  gold:   [[106, 49, 11], [249, 146, 27], [255, 240, 158]]
};

export class Field {
  constructor(canvas) {
    this.ctx = canvas.getContext('2d', {alpha: false});
    this.plane = document.createElement('canvas');
    this.layer = this.plane.getContext('2d');
    this.paused = matchMedia('(prefers-reduced-motion: reduce)').matches;
    this.reset();
  }

  reset() {
    this.image = null;
    this.example = null;
    this.ctx.fillStyle = '#060610';
    this.ctx.fillRect(0, 0, this.ctx.canvas.width, this.ctx.canvas.height);
  }

  frame(data, width, height, palette) {
    if (!this.image || this.plane.width !== width || this.plane.height !== height) {
      this.plane.width = width;
      this.plane.height = height;
      this.image = this.layer.createImageData(width, height);
    } else if (this.paused) return;
    const rgb = this.image.data;
    const scale = colours[palette] || colours.aurora;
    const size = width * height;
    for (let i = 0; i < size; i++) {
      const d = data[i] / 255, speed = data[i + size] / 255;
      const t = Math.min(1.999, speed * 2.4 + d * d * 1.4);
      const a = Math.floor(t), f = t - a, glow = d ** 8 * 210;
      for (let k = 0; k < 3; k++) {
        const channel = scale[a][k] * (1 - f) + scale[a + 1][k] * f;
        rgb[4 * i + k] = channel * d * d * 2.3 + glow;
      }
      rgb[4 * i + 3] = 255;
    }
    this.layer.putImageData(this.image, 0, 0);
    const ctx = this.ctx, {width: w, height: h} = ctx.canvas;
    const frameHeight = w * height / width;
    ctx.fillStyle = '#060610';
    ctx.fillRect(0, 0, w, h);
    ctx.drawImage(this.plane, 0, (h - frameHeight) / 2, w, frameHeight);
    ctx.globalCompositeOperation = 'lighter';
    ctx.filter = 'blur(8px)';
    ctx.drawImage(this.plane, 0, (h - frameHeight) / 2, w, frameHeight);
    ctx.filter = 'none';
    ctx.globalCompositeOperation = 'source-over';
  }

  // Pre-render the points once. Only the galaxy's orientation changes between paints.
  illustrate(index) {
    this.reset();
    this.example = index;
    const g = this.layer, n = 1320, mid = n / 2;
    this.plane.width = this.plane.height = n;
    let seed = 2617;
    const random = () => (seed = Math.imul(1664525, seed) + 1013904223 >>> 0) / 4294967296;
    const noise = () => random() + random() + random() - 1.5;
    const dot = (x, y, radius, colour) => {
      g.fillStyle = colour;
      g.beginPath();
      g.arc(x, y, radius, 0, Math.PI * 2);
      g.fill();
    };
    const glow = (x, y, radius, colour) => {
      const grad = g.createRadialGradient(x, y, 0, x, y, radius);
      grad.addColorStop(0, colour);
      grad.addColorStop(1, 'transparent');
      g.fillStyle = grad;
      g.fillRect(x - radius, y - radius, radius * 2, radius * 2);
    };
    g.translate(mid, mid);
    g.globalCompositeOperation = 'lighter';
    for (let i = 0; i < 2900; i++) {
      const x = n * (random() - .5), y = n * (random() - .5);
      dot(x, y, .35 + random() ** 4 * 1.2, '#c2c6ff8c');
    }
    if (index === 0) {
      glow(0, 0, 520, '#411878a0');
      for (let i = 0; i < 21500; i++) {
        const r = 515 * random() ** 1.32;
        const angle = r * .0108 + Math.floor(random() * 3) * Math.PI * 2 / 3 + noise() * (.34 + r / 1600);
        const x = r * Math.cos(angle) + noise() * 39, y = r * Math.sin(angle) + noise() * 39;
        const tone = r < 140 ? '#ff8bbc' : r < 265 ? '#cc61f3' : '#7065ff';
        g.globalAlpha = Math.min(1, (520 - r) / 170) * (.38 + random() * .62);
        if (i % 5 === 0) glow(x, y, 22, tone + '15');
        dot(x, y, .45 + random() ** 5 * 2.4, i % 9 ? tone : '#fff1fd');
        if (i % 67 === 0) glow(x, y, 11, '#ffe2ffc0');
      }
      g.globalAlpha = 1;
      glow(0, 0, 130, '#ffc9ddbd');
      glow(0, 0, 59, '#ffd6bd');
    } else if (index === 1) {
      const mask = document.createElement('canvas');
      mask.width = 800;
      mask.height = 260;
      const m = mask.getContext('2d');
      m.font = 'bold 238px sans-serif';
      m.textAlign = 'center';
      m.fillText('JAVA', 400, 215);
      const pixels = m.getImageData(0, 0, 800, 260).data;
      glow(0, 0, 440, '#a442122d');
      for (let i = 0; i < 33000; i++) {
        const x = Math.floor(random() * 800), y = Math.floor(random() * 260);
        if (pixels[(y * 800 + x) * 4 + 3] === 0) continue;
        const scatter = random() ** 9 * 110;
        const px = x - 400 + noise() * scatter, py = y - 130 + noise() * scatter;
        dot(px, py, .6 + random() * 1.7, i % 4 ? '#ffab3d' : '#fffbc0');
        if (i % 6 === 0) glow(px, py, 18, '#fd851c48');
      }
    } else {
      glow(0, 0, 460, '#076da349');
      for (let arm = 0; arm < 6; arm++) {
        g.rotate(Math.PI / 3);
        for (let i = 0; i < 1400; i++) {
          const r = random() * 245;
          const branch = i % 4 ? Math.floor(r / 60) * 60 : r;
          const x = (r - branch) * (i % 2 ? 1 : -1) + noise() * 6;
          const y = r + noise() * 7;
          dot(x, y, .55 + random() * 1.75, i % 5 ? '#5fbdff' : '#d7fdff');
          if (i % 8 === 0) glow(x, y, 21, '#288dff40');
        }
      }
    }
    this.paint(0);
  }

  paint(angle) {
    const g = this.ctx;
    g.save();
    g.fillStyle = '#060610';
    g.fillRect(0, 0, 960, 600);
    g.translate(480, 272);
    if (this.example === 0) {
      g.rotate(-.27);
      g.scale(1, .63);
      g.rotate(angle);
    }
    g.drawImage(this.plane, -660, -660);
    g.restore();
  }
}
