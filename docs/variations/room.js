// A single loopback connection owns all live views. A late frame belongs only to its original socket.
class Room {
  constructor(port, message, frame, closed) {
    this.llm = 'loading';
    this.players = [];
    this.pane = layer(480, 270);
    this.pixels = this.pane.createImageData(480, 270);
    this.message = message;
    this.frame = frame;
    this.closed = closed;
    this.socket = new WebSocket('ws://127.0.0.1:' + port + '/hive');
    this.socket.binaryType = 'arraybuffer';
    this.socket.onclose = () => this.close('Connection closed. Check the port and try again.');
    this.socket.onmessage = event => this.receive(event.data);
    this.timeout = setTimeout(() => this.close('No jHive greeting. Check your local server.'), 8000);
    this.since = performance.now();
    this.count = 0;
  }

  send(data) {
    if (this.socket?.readyState !== WebSocket.OPEN) return false;
    this.socket.send(JSON.stringify(data));
    return true;
  }

  close(reason) {
    if (!this.socket) return;
    clearTimeout(this.timeout);
    this.socket.close();
    this.socket = null;
    this.closed(reason);
  }

  async receive(data) {
    if (!this.socket) return;
    if (typeof data === 'string') {
      let m;
      try { m = JSON.parse(data); } catch { return; }
      switch (m?.t) {
        case 'hello':
          if (m.width !== 480 || m.height !== 270) return this.close('Unexpected jHive frame dimensions.');
          clearTimeout(this.timeout);
          this.id = m.id;
          break;
        case 'engine':
          if (m.state === 'failed') return this.close('The swarm stopped. Check the server log.');
          this.engine = m;
          break;
        case 'llm': this.llm = m.state; break;
        case 'scene': this.scene = m.scene; break;
        case 'jvm': this.jvm = m; break;
        case 'tick': this.players = m.players; return;
        case 'directed': this.last = m; break;
        case 'busy': break;
        default: return;
      }
      this.message(m);
      return;
    }
    if (!this.id || this.decoding) return;
    this.decoding = true;
    try {
      const stream = new Blob([data]).stream().pipeThrough(new DecompressionStream('deflate'));
      const planes = new Uint8Array(await new Response(stream).arrayBuffer());
      if (!this.socket) return;
      if (planes.length !== 480 * 270 * 2) throw new Error('unexpected frame length');
      this.planes = planes;
    } catch {
      return this.close('Cannot unpack this room. Use a browser with DecompressionStream.');
    } finally {
      this.decoding = false;
    }
    const now = performance.now();
    this.count++;
    if (now - this.since >= 1000) {
      this.fps = Math.round(1000 * this.count / (now - this.since));
      this.count = 0;
      this.since = now;
    }
    this.frame();
  }

  // The wire format is a density plane followed by speed. Only the colouring is local.
  paint(g) {
    g.fillStyle = '#05050f';
    g.fillRect(0, 0, W, H);
    if (!this.planes) return;
    const colour = {
      gold: [255, 155, 40], ice: [52, 140, 255], ember: [255, 66, 22],
      neon: [183, 62, 255], aurora: [26, 217, 171]
    }[this.scene?.palette] || [26, 217, 171];
    const rgba = this.pixels.data, n = 480 * 270;
    for (let i = 0; i < n; i++) {
      const d = this.planes[i] / 255, speed = this.planes[n + i] / 255;
      const light = d * d * (1.45 + speed * 1.6);
      const white = 155 * d ** 8;
      for (let j = 0; j < 3; j++) rgba[i * 4 + j] = light * colour[j] + white;
      rgba[i * 4 + 3] = 255;
    }
    this.pane.putImageData(this.pixels, 0, 0);
    const h = W * 270 / 480, top = (H - h) / 2;
    g.drawImage(this.pane.canvas, 0, top, W, h);
    g.save();
    g.filter = 'blur(7px)';
    g.globalCompositeOperation = 'lighter';
    g.drawImage(this.pane.canvas, 0, top, W, h);
    g.restore();
    g.font = 'bold 19px system-ui';
    for (const p of this.players) {
      if (!p.active) continue;
      const x = p.x * h, y = top + p.y * h;
      g.beginPath();
      g.arc(x, y, p.down ? 13 : 7, 0, TAU);
      g.strokeStyle = 'hsl(' + p.hue + ' 90% 73%)';
      g.lineWidth = 3;
      g.stroke();
      g.fillStyle = '#fff';
      g.textAlign = x > W * .75 ? 'right' : 'left';
      g.fillText(p.id === this.id ? 'You' : p.name, x + (x > W * .75 ? -21 : 21), y + 6);
    }
  }
}
