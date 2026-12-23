// The final character count distinguishes a whole remark from the tail seen by
// a late visitor. Java String.length() and JS string.length both count UTF-16 units.
class Captions {
  constructor(display, completed, interrupted, timeout = 12000) {
    this.display = display;
    this.completed = completed;
    this.interrupted = interrupted;
    this.timeout = timeout;
    this.reset();
  }

  reset() {
    clearTimeout(this.timer);
    this.line = null;
  }

  receive({id, text, done, chars}, listener) {
    if (!Number.isSafeInteger(id) || id < 1 || typeof text !== 'string') return;
    if (!this.line || id > this.line.id) {
      this.line = {id, text: '', listener, closed: false};
    }
    const line = this.line;
    if (line.id !== id || line.closed) return;
    clearTimeout(this.timer);
    line.text += text;
    if (line.text.length > 512) {
      line.closed = true;
      this.display(line.text.slice(0, 512) + '…');
      return this.interrupted('The caption is too long to read aloud.');
    }
    if (line.text) this.display(line.text);
    if (done === true) {
      line.closed = true;
      if (chars !== line.text.length) {
        return this.interrupted(chars == null ? 'This room lacks the final character count. Update jHive to hear live lines.'
          : 'Only part of this line arrived. Waiting for the next one.');
      }
      if (line.text.trim() && listener && line.listener === listener) this.completed(line.text);
      return;
    }
    this.timer = setTimeout(() => {
      line.closed = true;
      this.interrupted();
    }, this.timeout);
  }
}

// The browser owns playback. A new listening session cannot inherit a pending
// sentence, a request in flight or an old audio element.
class Reader {
  constructor() {
    this.queue = [];
    this.captions = new Captions(
      line => this.caption(line),
      line => this.enqueue(line),
      reason => this.note(reason || 'No complete line arrived. Keeping the caption silent.')
    );
    this.select = document.getElementById('voice');
    this.toggle = document.getElementById('listen');
    this.toggle.onclick = () => this.listen(!this.listener);
    this.select.onchange = () => this.listen(!!this.listener);
    document.getElementById('play').onclick = () => this.play(this.job);
    this.findVoices();
  }

  async findVoices() {
    if (location.protocol !== 'http:' || location.hostname !== '127.0.0.1') return;
    try {
      const response = await fetch('/voices');
      if (!response.ok || !response.headers.get('Content-Type')?.startsWith('text/plain')) return;
      const names = (await response.text()).split('\n').filter(Boolean);
      if (!names.length) return;
      const labels = names.map(name => name.replace(/^[a-z]{2}_(?=.)/, '').replaceAll('_', ' ').replace(/^./, c => c.toUpperCase()));
      labels.forEach((label, i) => {
        const unique = labels.indexOf(label) === labels.lastIndexOf(label);
        this.select.add(new Option(unique ? label : names[i], String(i)));
      });
      document.getElementById('speaker').hidden = false;
      this.available = true;
      this.listen(false);
    } catch { /* The same page works without the speech server. */ }
  }

  caption(value) { document.getElementById('caption').textContent = value; }
  note(value) { document.getElementById('voice-note').textContent = value; }
  status(value) { document.getElementById('state').textContent = value; }

  listen(on) {
    this.listener = on && this.available ? {} : null;
    this.queue.length = 0;
    this.release();
    this.toggle.setAttribute('aria-pressed', !!this.listener);
    this.toggle.textContent = this.listener ? 'Mute now' : 'Turn voice on';
    this.status(this.listener ? 'Listening' : this.available ? 'Muted' : 'Captions only');
    this.note(this.listener ? 'Only complete new lines are read aloud in this tab.' :
      this.available ? 'Kokoro can read these captions locally. Sound starts off.' :
      'Start ReadRoom with local model and voice files to enable speech.');
  }

  reset(keepChoice = false) {
    this.captions.reset();
    this.listen(keepChoice && this.listener);
  }

  receive(message) {
    this.captions.receive(message, this.listener);
  }

  sample(text) {
    this.caption(text);
    if (this.listener && !this.job) this.enqueue(text);
  }

  enqueue(text) {
    this.queue.push(text);
    this.next();
  }

  async next() {
    if (this.job || !this.listener || !this.queue.length) return;
    const job = this.job = {abort: new AbortController()};
    this.status('Making speech');
    this.note('Kokoro is reading the caption on this computer.');
    try {
      const response = await fetch('/read', {
        method: 'POST', signal: job.abort.signal, body: this.queue.shift(),
        headers: {'Content-Type': 'text/plain', 'X-jHive-Voice': this.select.value}
      });
      if (response.status === 429) return this.finish(job, 'The reader is busy. Check whether another tab is listening.');
      if (!response.ok || response.headers.get('Content-Type') !== 'audio/wav') throw Error('Synthesis failed');
      const bytes = await response.arrayBuffer();
      if (this.job !== job) return;
      job.url = URL.createObjectURL(new Blob([bytes], {type: 'audio/wav'}));
      const audio = job.audio = new Audio(job.url);
      document.getElementById('sound').replaceChildren(audio);
      document.getElementById('playback').hidden = false;
      const millis = response.headers.get('X-Synthesis-Ms');
      audio.onloadedmetadata = () => {
        if (this.job === job) document.getElementById('duration').textContent =
          audio.duration.toFixed(1) + ' s audio · ' + millis + ' ms synthesis';
      };
      audio.onended = () => this.finish(job, 'Ready for the next caption.');
      audio.onerror = () => this.finish(job, 'Could not play this clip. The caption stays visible.');
      this.waveform(bytes, audio);
      await this.play(job);
    } catch {
      this.finish(job, 'Speech unavailable for this line. The caption stays visible.');
    }
  }

  async play(job) {
    if (!job?.audio) return;
    document.getElementById('play').hidden = true;
    try {
      await job.audio.play();
      if (this.job === job) {
        this.status('Speaking');
        this.note('Kokoro · Local speech');
      }
    } catch {
      if (this.job === job) {
        document.getElementById('play').hidden = false;
        this.status('Clip ready');
        this.note('Playback was blocked. Press Play clip to listen.');
      }
    }
  }

  finish(job, notice) {
    if (this.job !== job) return;
    this.release();
    this.status('Listening');
    this.note(notice);
    this.next();
  }

  release() {
    const job = this.job;
    this.job = null;
    job?.abort.abort();
    if (job?.audio) {
      job.audio.ontimeupdate = job.audio.onloadedmetadata = job.audio.onended = job.audio.onerror = null;
      job.audio.pause();
      job.audio.removeAttribute('src');
      job.audio.load();
      URL.revokeObjectURL(job.url);
    }
    document.getElementById('sound').replaceChildren();
    document.getElementById('playback').hidden = document.getElementById('play').hidden = true;
    document.getElementById('duration').textContent = '';
  }

  waveform(bytes, audio) {
    // JinferSpeechModel returns a PCM16 WAV. Draw the peaks of this clip only.
    const samples = new Int16Array(bytes, 44);
    const canvas = document.getElementById('wave'), g = canvas.getContext('2d');
    const peaks = Array.from({length: 120}, (_, i) => {
      let high = 0;
      const end = Math.floor((i + 1) * samples.length / 120);
      for (let j = Math.floor(i * samples.length / 120); j < end; j++) high = Math.max(high, Math.abs(samples[j]));
      return high;
    });
    const largest = Math.max(...peaks, 1);
    const draw = () => {
      g.clearRect(0, 0, canvas.width, canvas.height);
      peaks.forEach((peak, i) => {
        const height = 3 + peak / largest * 47;
        g.fillStyle = i < 120 * audio.currentTime / audio.duration ? '#ffa9b7' : '#655989';
        g.fillRect(i * 7, (52 - height) / 2, 4, height);
      });
    };
    draw();
    audio.ontimeupdate = draw;
  }
}
