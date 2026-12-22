// Browser illustrations. Positions use the canvas's 1080 × 720 coordinate system.
const W = 1080, H = 720;
const TAU = Math.PI * 2;

function layer(w, h) {
  const c = document.createElement('canvas');
  c.width = w;
  c.height = h;
  return c.getContext('2d');
}

function glow(g, x, y, radius, colour) {
  const light = g.createRadialGradient(x, y, 0, x, y, radius);
  light.addColorStop(0, colour);
  light.addColorStop(1, 'transparent');
  g.fillStyle = light;
  g.fillRect(x - radius, y - radius, radius * 2, radius * 2);
}

function spark(g, x, y, r) {
  glow(g, x, y, r * 9, '#95dcff99');
  g.fillStyle = '#e7faff';
  g.beginPath();
  g.arc(x, y, r, 0, TAU);
  g.fill();
  g.fillRect(x - r * 3, y - .5, r * 6, 1);
  g.fillRect(x - .5, y - r * 3, 1, r * 6);
}

function sprite(colour) {
  const g = layer(24, 24);
  glow(g, 12, 12, 12, colour + '70');
  g.fillStyle = colour;
  g.beginPath();
  g.arc(12, 12, 3.2, 0, TAU);
  g.fill();
  return g.canvas;
}

function skyBackground() {
  const g = layer(W, H);
  g.fillStyle = '#05050f';
  g.fillRect(0, 0, W, H);
  glow(g, 310, 420, 470, '#28165388');
  glow(g, 690, 270, 450, '#13265480');
  for (let i = 0; i < 1900; i++) {
    const x = Math.random() * W, y = Math.random() * H, r = .5 + Math.random() ** 3;
    g.fillStyle = i % 4 ? '#bfbef88a' : '#f1f3ffbb';
    g.fillRect(x, y, r, r);
    if (i % 61 === 0) spark(g, x, y, 1.1 + Math.random());
  }
  return g.canvas;
}

// Rasterise once per word. Particles subsequently move independently towards the sampled points.
function letters(word) {
  const g = layer(W, H);
  g.font = '900 340px sans-serif';
  const scale = Math.min(1, (W - 176) / g.measureText(word).width);
  g.font = '900 ' + Math.floor(340 * scale) + 'px sans-serif';
  const bounds = g.measureText(word);
  g.fillText(word, (W - bounds.width) / 2, (H + bounds.actualBoundingBoxAscent) / 2);
  const rgba = g.getImageData(0, 0, W, H).data;
  const points = [];
  for (let i = 0; i < W * H; i += 2) if (rgba[4 * i + 3] > 128) points.push(i);
  return points;
}

class Sky {
  constructor(canvas) {
    this.g = canvas.getContext('2d', {alpha: false});
    this.background = skyBackground();
    this.bloom = layer(180, 120);
    this.bloom.imageSmoothingQuality = 'medium';
    this.gold = ['#a066ff','#ff7a56','#ffb54d','#ffe399','#fff8e4'].map(sprite);
    this.neon = ['#6451ff','#865dfa','#ed5be5','#ffa1ef','#fff0ff'].map(sprite);
    this.ice = ['#3056f1','#4185ff','#59c4ff','#7bf5ff','#f0ffff'].map(sprite);
    this.mint = ['#256cbb','#2988ae','#43cbbb','#87edcf','#eeffff'].map(sprite);
    this.stars = Array.from({length: 12000}, (_, i) => {
      const r = Math.random() ** 1.13;
      const noise = () => Math.random() + Math.random() + Math.random() - 1.5;
      return {
        r: r * 438,
        angle: i % 3 * TAU / 3 + 7.6 * r + noise() * (.42 + r * .24),
        z: noise() * (50 - r * 16), depth: noise() * 18,
        size: 3.5 + Math.random() ** 3 * 7,
        tint: i % 6 === 0 ? 4 : Math.min(3, Math.floor(4.4 - 4.3 * r)),
        x: W / 2, y: H / 2, vx: 0, vy: 0
      };
    });
    this.turn = 0;
    this.time = 0;
    this.galaxy();
  }

  galaxy(word = '', palette = 'gold', snap = true) {
    this.mode = 'galaxy';
    this.palette = palette;
    this.word = word;
    this.settle = snap ? 0 : 125;
    if (word) {
      const points = letters(word);
      for (const p of this.stars) {
        const pos = points[Math.floor(Math.random() * points.length)];
        const spray = Math.random() ** 12 * 8;
        p.tx = pos % W + Math.random() * 2 + p.depth * spray;
        p.ty = Math.floor(pos / W) + p.z * spray * .35;
      }
    }
    this.draw(snap ? 0 : 1);
  }

  drawGalaxy(dt) {
    const g = this.g, t = this.time;
    const nx = Math.cos(-.32), ny = Math.sin(-.32);
    if (!this.word) {
      g.save();
      g.translate(W / 2, H / 2);
      g.rotate(-.32);
      g.scale(1, .6);
      glow(g, 0, 0, 361, this.palette === 'gold' ? '#e467224a' : '#7b51e85a');
      g.restore();
    }
    const attraction = .026 * dt, friction = .78 ** dt;
    this.settle -= dt;
    for (const p of this.stars) {
      let x = p.tx, y = p.ty;
      if (!this.word) {
        const a = p.angle + this.turn + t * .00024 + Math.sin(t * .0004 + p.r * .01) * .08;
        const u = p.r * Math.cos(a), v = p.r * Math.sin(a);
        const zoom = 3100 / (3100 + .76 * v + p.z);
        const h = v * .55 + p.z;
        x = W / 2 + (u * nx - h * ny) * zoom;
        y = H / 2 + (u * ny + h * nx) * zoom;
      }
      if (!dt) {
        p.x = x; p.y = y; p.vx = p.vy = 0;
      } else {
        p.vx = (p.vx + (x - p.x) * attraction) * friction;
        p.vy = (p.vy + (y - p.y) * attraction) * friction;
        p.x += p.vx * dt;
        p.y += p.vy * dt;
      }
      const s = this.word ? p.size : p.size * 1.1;
      g.drawImage(this[this.palette][p.tint], p.x - s / 2, p.y - s / 2, s, s);
    }
    if (!this.word) {
      glow(g, W / 2, H / 2, 126, this.palette === 'gold' ? '#ffc27499' : '#ddacff99');
      glow(g, W / 2, H / 2, 44, '#ffe4be');
    }
  }

  // The keyboard and pointer both add strokes to this same list.
  sketch(strokes, lit, cursor) {
    this.mode = 'sketch';
    this.lines = strokes;
    this.lit = lit;
    this.cursor = cursor;
    this.draw(0);
  }

  drawSketch() {
    const g = this.g;
    glow(g, 540, 348, 360, '#116f9536');
    g.lineWidth = this.lit ? 2 : 1.8;
    g.strokeStyle = this.lit ? '#70cfffaf' : '#82cded88';
    for (const line of this.lines) {
      g.beginPath();
      for (const [x,y] of line) g.lineTo(x, y);
      g.stroke();
      let distance = 0;
      for (let i = 0; i < line.length; i++) {
        const [x,y] = line[i];
        if (i) distance += Math.hypot(x - line[i - 1][0], y - line[i - 1][1]);
        if (i && distance < 50 && i !== line.length - 1) continue;
        distance = 0;
        const size = this.lit ? 4.5 + 2.2 * Math.sin(this.time * .002 + x * 17) : 2.2;
        spark(g, x, y, size);
        if (this.lit) {
          for (let j = 0; j < 34; j++) {
            const a = j * 2.4 + this.time * .00016, r = 2 + j * 1.24;
            g.drawImage(this.ice[j % 5], x + r * Math.cos(a), y + r * Math.sin(a), 5, 5);
          }
        }
      }
    }
    if (this.cursor) this.ring(...this.cursor);
  }

  orbit() {
    this.mode = 'orbit';
    this.pointer = null;
    this.dust = this.stars.slice(0, 4200);
    for (const p of this.dust) {
      const a = p.angle * 4, r = 105 + p.r * .65;
      p.x = W / 2 + r * Math.cos(a);
      p.y = H / 2 + .64 * r * Math.sin(a);
      p.vx = -.015 * r * Math.sin(a); p.vy = .015 * r * Math.cos(a);
    }
    this.draw(0);
  }

  ring(x, y) {
    const g = this.g;
    g.beginPath();
    g.arc(x, y, 18, 0, TAU);
    g.strokeStyle = '#bdfaff';
    g.lineWidth = 2;
    g.stroke();
    spark(g, x, y, 3);
  }

  drawOrbit(dt) {
    const force = this.pointer;
    for (const p of this.dust) {
      const x = W / 2 - p.x, y = H / 2 - p.y;
      // Gentle central spring and a softened cursor force. Drag keeps the orbit bounded.
      let ax = .00022 * x + .00027 * y, ay = .00022 * y - .00027 * x;
      if (force) {
        const dx = force.x - p.x, dy = force.y - p.y;
        const strength = (force.push ? -110 : 160) / (dx * dx + dy * dy + 2300);
        ax += dx * strength;
        ay += dy * strength;
      }
      p.vx = (p.vx + ax * dt) * .982 ** dt;
      p.vy = (p.vy + ay * dt) * .982 ** dt;
      p.x += p.vx * dt;
      p.y += p.vy * dt;
      const s = p.size + 2;
      this.g.drawImage(this.mint[p.tint], p.x - s / 2, p.y - s / 2, s, s);
    }
    if (force) this.ring(force.x, force.y);
  }

  draw(dt) {
    this.time += dt * (1000 / 60);
    this.g.drawImage(this.background, 0, 0);
    this.g.globalCompositeOperation = 'lighter';
    if (this.mode === 'galaxy') this.drawGalaxy(dt);
    if (this.mode === 'sketch') this.drawSketch();
    if (this.mode === 'orbit') this.drawOrbit(dt);
    this.bloom.drawImage(this.g.canvas, 0, 0, 180, 120);
    this.g.globalAlpha = .68;
    this.g.drawImage(this.bloom.canvas, 0, 0, W, H);
    this.g.globalAlpha = 1;
    this.g.globalCompositeOperation = 'source-over';
  }
}
