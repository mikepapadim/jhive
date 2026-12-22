// Draws the server's density field: smooth upscale, palette, light trails and bloom.
const VERTEX = `#version 300 es
out vec2 uv;
void main(){ vec2 p = vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv = p; gl_Position = vec4(p*2.-1.,0,1); }`;

const FIELD = `#version 300 es
precision highp float;
in vec2 uv; out vec4 color;
uniform sampler2D before, after, trail;
uniform float blend, decay;
uniform vec2 size;
uniform vec3 cold, mid, hot;
// Bicubic B-spline from four bilinear taps.
vec2 smoothField(sampler2D t, vec2 p){
  p = p*size - .5; vec2 f = fract(p); p -= f;
  vec2 f2=f*f, f3=f2*f;
  vec2 w0=(1.-f)*(1.-f)*(1.-f)/6., w1=(4.-6.*f2+3.*f3)/6., w3=f3/6., w2=1.-w0-w1-w3;
  vec2 g0=w0+w1, g1=w2+w3;
  vec2 a=(p-.5+w1/g0+.0)/size, b=(p+1.5+w3/g1)/size;
  return (texture(t,vec2(a.x,a.y)).rg*g0.x+texture(t,vec2(b.x,a.y)).rg*g1.x)*g0.y
       + (texture(t,vec2(a.x,b.y)).rg*g0.x+texture(t,vec2(b.x,b.y)).rg*g1.x)*g1.y;
}
void main(){
  vec2 p = vec2(uv.x, 1.-uv.y);
  vec2 s = mix(smoothField(before,p), smoothField(after,p), blend);
  float d = s.r, v = min(1., smoothstep(0.,.85,s.g) + d*d*.62);
  vec3 tint = v<.5 ? mix(cold,mid,v*2.) : mix(mid,hot,v*2.-1.);
  float light = pow(d,2.2)*1.35;
  vec3 c = tint*light + mix(tint,vec3(1.),.7)*pow(d,9.)*1.2;
  color = vec4(max(c, texture(trail,uv).rgb*decay - .002),1);
}`;

const BLUR = `#version 300 es
precision highp float;
in vec2 uv; out vec4 color; uniform sampler2D image; uniform vec2 step_;
void main(){
  vec3 c = texture(image,uv).rgb*.227;
  c += (texture(image,uv+step_*1.385).rgb+texture(image,uv-step_*1.385).rgb)*.316;
  c += (texture(image,uv+step_*3.231).rgb+texture(image,uv-step_*3.231).rgb)*.0703;
  color = vec4(c,1);
}`;

const FINAL = `#version 300 es
precision highp float;
in vec2 uv; out vec4 color; uniform sampler2D image, b0, b1, b2; uniform float time;
float hash(vec2 p){ return fract(sin(dot(p,vec2(12.9898,78.233))+time)*43758.5453); }
void main(){
  vec3 c = texture(image,uv).rgb*.85 + texture(b0,uv).rgb*.34 + texture(b1,uv).rgb*.38 + texture(b2,uv).rgb*.5;
  vec2 q = uv-.5; c *= 1.-dot(q,q)*.75;
  c = (c*(2.51*c+.03))/(c*(2.43*c+.59)+.14);
  color = vec4(c + (hash(gl_FragCoord.xy)-.5)/200., 1);
}`;

const PALETTES = {
  ember: [[.32,.03,.05],[1.,.30,.05],[1.,.82,.36]],
  aurora: [[.02,.16,.40],[.03,.72,.62],[.42,1.,.48]],
  ice: [[.03,.10,.38],[.12,.50,1.],[.78,.95,1.]],
  neon: [[.12,.10,.62],[.62,.10,.95],[1.,.30,.70]],
  gold: [[.26,.10,.02],[.96,.58,.10],[1.,.95,.66]],
};

export class Renderer {
  constructor(canvas) {
    const gl = this.gl = canvas.getContext('webgl2', {antialias: false, alpha: false});
    if (!gl) throw new Error('This page needs WebGL 2. Turn on graphics acceleration in the browser, or try another browser.');
    this.canvas = canvas;
    this.prepare();
    this.palette = PALETTES.aurora.map(c => [...c]);
    this.target = PALETTES.aurora;
    this.arrived = 0; this.gap = 33;
    addEventListener('resize', () => this.resize());
    // A GPU reset takes every program and texture away. Without preventDefault the browser never gives a context back.
    canvas.addEventListener('webglcontextlost', e => { e.preventDefault(); this.fields = this.scene = this.bloom = null; });
    canvas.addEventListener('webglcontextrestored', () => { this.prepare(); if (this.w) this.setSize(this.w, this.h); });
  }
  prepare() {
    const gl = this.gl;
    if (gl.isContextLost()) return;
    this.float = !!gl.getExtension('EXT_color_buffer_float');
    this.programs = {field: this.program(FIELD), blur: this.program(BLUR), final: this.program(FINAL)};
    gl.bindVertexArray(gl.createVertexArray());
  }
  setSize(w, h) {
    const gl = this.gl;
    this.w = w; this.h = h; this.pixels = new Uint8Array(w*h*2);
    if (gl.isContextLost()) return;
    this.fields = [0, 1].map(() => {
      const t = this.texture();
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RG8, w, h, 0, gl.RG, gl.UNSIGNED_BYTE, new Uint8Array(w*h*2));
      return t;
    });
    this.resize();
  }
  setPalette(name) { this.target = PALETTES[name] || PALETTES.aurora; }
  frame(planes) {
    if (!this.fields) return;
    const n = this.w*this.h, out = this.pixels, gl = this.gl;
    for (let i = 0; i < n; i++) { out[2*i] = planes[i]; out[2*i+1] = planes[n+i]; }
    this.fields.reverse();
    gl.bindTexture(gl.TEXTURE_2D, this.fields[1]);
    gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, this.w, this.h, gl.RG, gl.UNSIGNED_BYTE, out);
    const now = performance.now();
    this.gap = this.gap*.9 + Math.min(now-this.arrived, 100)*.1;
    this.arrived = now;
  }
  draw(now) {
    if (!this.fields || !this.scene) return;
    const gl = this.gl;
    this.palette.forEach((c, i) => c.forEach((v, k) => c[k] += (this.target[i][k]-v)*.05));
    const [read, write] = this.scene;
    this.pass('field', write, {before: this.fields[0], after: this.fields[1], trail: read.texture}, p => {
      gl.uniform1f(p('blend'), Math.min(1, (now-this.arrived)/this.gap));
      gl.uniform1f(p('decay'), .88);
      gl.uniform2f(p('size'), this.w, this.h);
      ['cold', 'mid', 'hot'].forEach((n, i) => gl.uniform3fv(p(n), this.palette[i]));
    });
    this.scene.reverse();
    let source = write;
    for (const [a, b] of this.bloom) {
      this.pass('blur', a, {image: source.texture}, p => gl.uniform2f(p('step_'), 1/a.w, 0));
      this.pass('blur', b, {image: a.texture}, p => gl.uniform2f(p('step_'), 0, 1/a.h));
      source = b;
    }
    this.pass('final', null, {image: write.texture, b0: this.bloom[0][1].texture, b1: this.bloom[1][1].texture, b2: this.bloom[2][1].texture},
      p => gl.uniform1f(p('time'), now % 1000));
  }
  resize() {
    const ratio = Math.min(devicePixelRatio || 1, 2), gl = this.gl;
    const w = this.canvas.width = Math.max(8, innerWidth*ratio | 0), h = this.canvas.height = Math.max(8, innerHeight*ratio | 0);
    if (!this.fields) return;
    for (const t of [...(this.scene || []), ...(this.bloom || []).flat()]) { gl.deleteTexture(t.texture); gl.deleteFramebuffer(t.buffer); }
    this.scene = [this.surface(w, h), this.surface(w, h)];
    this.bloom = [4, 8, 16].map(k => [this.surface(w/k, h/k), this.surface(w/k, h/k)]);
  }
  pass(name, target, textures, uniforms) {
    const gl = this.gl, program = this.programs[name];
    gl.bindFramebuffer(gl.FRAMEBUFFER, target ? target.buffer : null);
    gl.viewport(0, 0, target ? target.w : this.canvas.width, target ? target.h : this.canvas.height);
    gl.useProgram(program);
    Object.entries(textures).forEach(([n, t], i) => {
      gl.activeTexture(gl.TEXTURE0+i); gl.bindTexture(gl.TEXTURE_2D, t);
      gl.uniform1i(gl.getUniformLocation(program, n), i);
    });
    uniforms(n => gl.getUniformLocation(program, n));
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    gl.activeTexture(gl.TEXTURE0);
  }
  texture() {
    const gl = this.gl, t = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, t);
    for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, k, v);
    return t;
  }
  surface(w, h) {
    const gl = this.gl, texture = this.texture(), buffer = gl.createFramebuffer();
    w = Math.max(1, w | 0); h = Math.max(1, h | 0);
    if (this.float) gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, w, h, 0, gl.RGBA, gl.HALF_FLOAT, null);
    else gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, w, h, 0, gl.RGBA, gl.UNSIGNED_BYTE, null);
    gl.bindFramebuffer(gl.FRAMEBUFFER, buffer);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, texture, 0);
    return {texture, buffer, w, h};
  }
  program(fragment) {
    const gl = this.gl, p = gl.createProgram();
    for (const [type, source] of [[gl.VERTEX_SHADER, VERTEX], [gl.FRAGMENT_SHADER, fragment]]) {
      const s = gl.createShader(type);
      gl.shaderSource(s, source); gl.compileShader(s);
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
      gl.attachShader(p, s);
    }
    gl.linkProgram(p);
    return p;
  }
}
