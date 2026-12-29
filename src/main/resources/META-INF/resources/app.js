// The stars, the flight and the answers. The server does the thinking; here it is drawn, in plain WebGL 2.
const $ = id => document.getElementById(id);
const canvas = $('space'), gl = canvas.getContext('webgl2', {antialias: true, alpha: false});
const COLOURS = ['#5fd38a', '#ff7eb6', '#c08bff', '#7f8fb8', '#ff9f5a', '#a4d65e', '#4fc3f7', '#ff6b6b', '#f3a6a0', '#8fa8ff', '#e8c547', '#3fd6c4', '#6d6a80'];
const IDEAS = ['a painting that was stolen', 'how do bees make honey', 'birds that cannot fly'];
const HOME = 1.9, LINES = 3, calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
const rgb = COLOURS.map(c => [1, 3, 5].map(i => parseInt(c.slice(i, i + 2), 16) / 255));

let count = 0, places = null, picture = 0, news = null, coloured = false;
let round = -1, linked = 0, asking = false; // the links that are here
let trip = null, chosen = null, start = -1, waiting = false;
const eye = {at: [0, 0, 0], yaw: .5, pitch: .3, far: 3.4}, aim = {at: [0, 0, 0], far: HOME};
let turning = !calm, touched = 0;

// ---- the server
let line;
const say = (ask, more = {}) => line?.readyState === 1 && line.send(JSON.stringify({ask, picture, from: 0, id: -1, text: '', ...more}));
const connect = () => {
  line = new WebSocket(`ws://${location.host}/world`);
  line.binaryType = 'arraybuffer';
  line.onopen = () => { round = -1; coloured = false; asking = false; picture = 0; say('news'); };
  line.onclose = () => { $('said').textContent = 'The demo has ended. Start it again, and this page comes back.'; waiting = false; setTimeout(connect, 2000); };
  line.onmessage = ({data}) => typeof data === 'string' ? hear(JSON.parse(data)) : take(data);
  new WebSocket(`ws://${location.host}/here`);
};

const hear = ({kind, is}) => {
  if (kind === 'news') {
    news = is;
    if (is.count && !coloured) { coloured = true; say('colours'); }
    if (is.round !== round) { round = is.round; if (is.phase === 'build') { linked = 0; leave(); } else linked = -1; }
    if (!asking && is.linked > Math.max(0, linked)) { asking = true; say('links', {from: Math.max(0, linked)}); }
    tell();
    setTimeout(() => say('news'), is.phase === 'ready' && places ? 60 : 40);
  } else if (kind === 'answer') {
    waiting = false;
    is ? fly(is) : tell();
  } else if (kind === 'article' && is) {
    read(is);
  }
};

const take = data => {
  const kind = new Int32Array(data, 0, 1)[0];
  if (kind === 1) {
    picture = new Int32Array(data, 4, 1)[0];
    places = new Int16Array(data, 8);
    count = places.length / 3;
    gl.bindBuffer(gl.ARRAY_BUFFER, placeBuffer);
    gl.bufferData(gl.ARRAY_BUFFER, places, gl.DYNAMIC_DRAW);
  } else if (kind === 2) {
    const [, of, from, many] = new Int32Array(data, 0, 4), to = new Int32Array(data, 16), pairs = new Uint32Array(many * LINES * 2);
    asking = false;
    if (of !== round) return;
    for (let i = 0; i < to.length; i++) { pairs[2 * i] = from + (i / LINES | 0); pairs[2 * i + 1] = to[i]; }
    gl.bindVertexArray(null);
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, linkBuffer);
    if (linkRoom !== count) { linkRoom = count; gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, count * LINES * 8, gl.DYNAMIC_DRAW); }
    gl.bufferSubData(gl.ELEMENT_ARRAY_BUFFER, from * LINES * 8, pairs);
    linked = from + many;
  } else if (kind === 3) {
    gl.bindBuffer(gl.ARRAY_BUFFER, colourBuffer);
    gl.bufferData(gl.ARRAY_BUFFER, new Uint8Array(data, 4), gl.STATIC_DRAW);
  }
};

const n = x => Math.round(x).toLocaleString('en');
const tell = () => {
  const ready = news?.phase === 'ready';
  $('question').disabled = $('go').disabled = !ready || waiting;
  $('again').disabled = !ready;
  machine();
  if (news?.problem) $('said').textContent = `This went wrong: ${news.problem}`;
  else if (news?.phase === 'build') $('said').textContent = `${n(news.linked)} of ${n(news.count)} articles have found their neighbours. ${news.seconds.toFixed(0)} s`;
  else if (ready) $('said').textContent = `${n(news.count)} Wikipedia articles, linked in ${news.seconds.toFixed(1)} s on the ${news.where}.`;
  else $('said').textContent = news?.doing ?? 'Waking up';
};

// ---- who does the work
const work = {TornadoVM: g => g ? 'moves the stars, compares' : 'rests', jitNN: g => `reads your question on the ${g ? 'GPU' : 'CPU'}`, JVector: g => g ? 'links and searches' : 'links, searches, compares', Quarkus: () => 'serves this page', Java: g => g ? 'runs it all' : 'runs it all, moves the stars'};
let shown = '';
const machine = () => {
  if (!news) return;
  const {gpu, load, gpuMillis, cpuMillis, software, count} = news, what = JSON.stringify([gpu, load, gpuMillis.toFixed(1), cpuMillis.toFixed(1), count]);
  if (what === shown) return;
  shown = what;
  $('gpu').setAttribute('aria-pressed', gpu); $('cpu').setAttribute('aria-pressed', !gpu);
  $('gpu').disabled = $('cpu').disabled = !count;
  for (const one of ['cpu', 'gpu']) {
    $(`${one}Load`).textContent = load[one] < 0 ? '?' : `${load[one]}%`;
    $(`${one}Bar`).style.transform = `scaleX(${Math.max(0, load[one]) / 100})`;
  }
  const took = [['CPU', cpuMillis], ['GPU', gpuMillis]].filter(([, ms]) => ms).map(([who, ms]) => `${who} ${ms.toFixed(1)} ms`);
  $('took').textContent = took.length ? `Moving all stars: ${took.join(', ')}` : 'The stars do not move yet';
  $('software').replaceChildren(...software.map(s => {
    const li = document.createElement('li'), role = document.createElement('span');
    role.textContent = work[s.name](gpu); li.append(`${s.name} ${s.version}`, role);
    return li;
  }));
};
for (const one of ['cpu', 'gpu']) $(one).onclick = () => say(one);

// ---- drawing
const program = (vertex, fragment) => {
  const p = gl.createProgram();
  for (const [type, text] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const s = gl.createShader(type);
    gl.shaderSource(s, '#version 300 es\nprecision highp float;\n' + text);
    gl.compileShader(s);
    if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
    gl.attachShader(p, s);
  }
  gl.linkProgram(p);
  const at = {};
  for (let i = 0; i < gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i++) { const u = gl.getActiveUniform(p, i).name; at[u] = gl.getUniformLocation(p, u); }
  return {p, at};
};
const LOOK = `uniform mat4 see; uniform vec3 colours[13]; uniform float dim;
layout(location=0) in vec3 place; layout(location=1) in uint topic;`;
const stars = program(`${LOOK} uniform float dot, linked; out vec3 c;
void main() { gl_Position = see * vec4(place / 16000., 1.); float near = 1. / max(gl_Position.w, .02);
  gl_PointSize = clamp(dot * near, 1., 26.); float fog = clamp(near * 1.7, .12, 1.);
  c = colours[topic] * fog * dim * (float(gl_VertexID) < linked ? 1. : .3) * min(1., .35 + dot * near * .4); }`,
  `in vec3 c; out vec4 o; void main() { float r = length(gl_PointCoord - .5) * 2.; o = vec4(c * smoothstep(1., .1, r), 1.); }`);
const threads = program(`${LOOK} out vec3 c;
void main() { gl_Position = see * vec4(place / 16000., 1.); c = colours[topic] * dim * clamp(1. / max(gl_Position.w, .05), .1, 2.2); }`,
  `in vec3 c; out vec4 o; void main() { o = vec4(c, 1.); }`);
const marks = program(`uniform mat4 see; uniform float dot; layout(location=0) in vec3 place; layout(location=1) in vec4 colour; layout(location=2) in float size; out vec4 c;
void main() { gl_Position = see * vec4(place, 1.); gl_PointSize = size * dot; c = colour; }`,
  `uniform bool round; in vec4 c; out vec4 o; void main() { float r = length(gl_PointCoord - .5) * 2.; o = vec4(c.rgb, c.a * (round ? smoothstep(1., .6, r) : 1.)); }`);

// all light is added up first, and then made to fit the screen without losing its colour
gl.getExtension('EXT_color_buffer_float');
const develop = program(`void main() { gl_Position = vec4(vec2(gl_VertexID & 1, gl_VertexID >> 1) * 4. - 1., 0., 1.); }`,
  `uniform sampler2D light; out vec4 o; void main() { vec3 c = texelFetch(light, ivec2(gl_FragCoord.xy), 0).rgb; float m = max(max(c.r, c.g), max(c.b, 1e-5)), to = 1. - exp(-m * 1.1);
  c = mix(c / m * to, vec3(to), .45 * smoothstep(1.5, 14., m)); o = vec4(vec3(.027, .024, .051) + c * .97, 1.); }`);
const film = gl.createTexture(), camera = gl.createFramebuffer(), empty = gl.createVertexArray();
const newFilm = (w, h) => {
  gl.bindTexture(gl.TEXTURE_2D, film); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, w, h, 0, gl.RGBA, gl.HALF_FLOAT, null);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
  gl.bindFramebuffer(gl.FRAMEBUFFER, camera); gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, film, 0); gl.bindFramebuffer(gl.FRAMEBUFFER, null);
};
const placeBuffer = gl.createBuffer(), colourBuffer = gl.createBuffer(), linkBuffer = gl.createBuffer(), markBuffer = gl.createBuffer();
let linkRoom = 0;
const starShape = gl.createVertexArray(), markShape = gl.createVertexArray();
gl.bindBuffer(gl.ARRAY_BUFFER, colourBuffer);
gl.bindVertexArray(starShape);
gl.enableVertexAttribArray(0); gl.bindBuffer(gl.ARRAY_BUFFER, placeBuffer); gl.vertexAttribPointer(0, 3, gl.SHORT, false, 6, 0);
gl.enableVertexAttribArray(1); gl.bindBuffer(gl.ARRAY_BUFFER, colourBuffer); gl.vertexAttribIPointer(1, 1, gl.UNSIGNED_BYTE, 1, 0);
gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, linkBuffer);
gl.bindVertexArray(markShape);
gl.bindBuffer(gl.ARRAY_BUFFER, markBuffer);
for (const [i, size, at] of [[0, 3, 0], [1, 4, 12], [2, 1, 28]]) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, size, gl.FLOAT, false, 32, at); }
gl.bindVertexArray(null);

const minus = (a, b) => a.map((x, i) => x - b[i]), mix = (a, b, t) => a.map((x, i) => x + (b[i] - x) * t);
const inner = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
const place = id => [0, 1, 2].map(k => places[3 * id + k] / 16000);
const look = () => {
  const {at, yaw, pitch, far} = eye, cp = Math.cos(pitch), sp = Math.sin(pitch), cy = Math.cos(yaw), sy = Math.sin(yaw);
  const back = [cp * sy, sp, cp * cy], right = [cy, 0, -sy], up = [-sp * sy, cp, -sp * cy], from = at.map((x, i) => x + back[i] * far);
  const f = 1.6, w = canvas.width / canvas.height, zn = .004, zf = 30, a = (zf + zn) / (zn - zf), b = 2 * zf * zn / (zn - zf);
  const rows = [right.map(x => x * f / w), up.map(x => x * f), back.map(x => x * a), back.map(x => -x)];
  const last = [-inner(right, from) * f / w, -inner(up, from) * f, -inner(back, from) * a + b, inner(back, from)];
  return new Float32Array([0, 1, 2].flatMap(k => rows.map(r => r[k])).concat(last));
};
const onScreen = (see, p) => {
  const w = see[3] * p[0] + see[7] * p[1] + see[11] * p[2] + see[15];
  if (w < .004) return null;
  return [(see[0] * p[0] + see[4] * p[1] + see[8] * p[2] + see[12]) / w * .5 + .5, .5 - (see[1] * p[0] + see[5] * p[1] + see[9] * p[2] + see[13]) / w * .5, w];
};

// ---- the flight
const FLY = calm ? 0 : 1; // seconds
const stay = hops => Math.max(.35, Math.min(1.4, 17 / hops - FLY)); // a long way does not take longer than a short film
const leave = () => { trip = null; chosen = null; $('way').replaceChildren(); $('card').hidden = $('found').hidden = true; };
const fly = answer => {
  leave();
  trip = {answer, hop: 0, since: performance.now() / 1000, done: false};
  turning = false;
  $('way').replaceChildren(...answer.hops.map((h, i) => {
    const li = document.createElement('li'), b = document.createElement('button'), s = document.createElement('small');
    b.type = 'button'; b.textContent = h.title; b.onclick = () => { trip.done = true; $('found').hidden = false; $('card').hidden = true; arrive(i); };
    s.textContent = `${Math.round(h.score * 100)}% alike${h.level ? `, floor ${h.level}` : ''}`;
    li.append(b, s); li.hidden = i > 0;
    return li;
  }));
  arrive(0);
};
/** Close enough to see the neighbours whose links are compared here. */
const wide = hop => {
  const here = place(hop.id), far = hop.seen.map(i => Math.hypot(...minus(place(i), here))).sort((a, b) => a - b);
  return Math.min(1.5, Math.max(.12, 2.2 * (far[far.length * .6 | 0] ?? .1)));
};
const arrive = i => {
  const {answer} = trip, hop = answer.hops[i], last = i === answer.hops.length - 1;
  trip.hop = i;
  trip.since = performance.now() / 1000;
  trip.from = {at: [...eye.at], far: eye.far};
  aim.at = place(hop.id); aim.far = last ? .3 : wide(hop);
  [...$('way').children].forEach((li, k) => { li.className = k === i ? 'here' : ''; if (k <= i) li.hidden = false; });
  if (!trip.done) read(hop, i === 0 ? 'Start' : last ? `Hop ${i}, arrived` : hop.level ? `Hop ${i}, on floor ${hop.level}` : `Hop ${i}`);
};
const finish = () => {
  const a = trip.answer, hops = a.hops.length - 1;
  trip.done = true;
  $('card').hidden = true;
  $('found').hidden = false;
  $('found').firstElementChild.textContent = `${hops} ${hops === 1 ? 'hop' : 'hops'} to \u201c${a.question}\u201d`;
  $('hits').replaceChildren(...a.hits.map(h => {
    const li = document.createElement('li'), b = document.createElement('button'), s = document.createElement('span');
    b.type = 'button'; b.append(h.title, s); s.textContent = `${Math.round(h.score * 100)}%`;
    b.onclick = () => { trip.done = true; aim.at = place(h.id); aim.far = .12; read(h); };
    li.append(b);
    return li;
  }));
  $('check').textContent = `The search looked at ${n(a.seen)} of ${n(news.count)} articles and took ${(a.micros / 1000).toFixed(1)} ms. Comparing all of them on the ${a.gpu ? 'GPU' : 'CPU'} took ${a.exactMillis.toFixed(1)} ms, and ${a.right} of these ${a.hits.length} are truly the closest.`;
  turning = !calm;
};

const read = (article, step = '') => {
  chosen = article;
  $('card').hidden = false; $('found').hidden = true;
  $('step').textContent = step; $('step').hidden = !step;
  $('title').textContent = article.title; $('text').textContent = article.text;
  $('begin').hidden = !!step; $('back').hidden = !trip?.done;
};

// ---- every picture
const topicLabels = new Map(), tag = (text, colour) => { const s = document.createElement('span'); s.textContent = text; s.style.color = colour; $('labels').append(s); return s; };
const put = (span, at, shift = 0) => { span.hidden = !at; if (at) span.style.transform = `translate(${at[0] * innerWidth + shift}px, ${at[1] * innerHeight}px) translate(${shift ? '0' : '-50%'}, -50%)`; };
let stops = [], before = performance.now();
const draw = now => {
  requestAnimationFrame(draw);
  const dt = Math.min(.1, (now - before) / 1000), t = now / 1000;
  before = now;
  const w = canvas.clientWidth * Math.min(devicePixelRatio, 2) | 0, h = canvas.clientHeight * Math.min(devicePixelRatio, 2) | 0;
  if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; newFilm(w, h); }
  if (turning && t - touched > 2) eye.yaw += dt * .06;
  if (trip) {
    aim.at = trip.done && chosen && !$('card').hidden ? place(chosen.id) : place(trip.answer.hops[trip.hop].id); // the stars may still move
    const s = t - trip.since, go = FLY ? Math.min(1, s / FLY) : 1, soft = go * go * (3 - 2 * go);
    if (!trip.done) {
      eye.at = mix(trip.from.at, aim.at, soft);
      eye.far = trip.from.far + (aim.far - trip.from.far) * soft + Math.sin(go * Math.PI) * .25 * Math.hypot(...minus(aim.at, trip.from.at));
      eye.yaw += dt * .12;
      if (s > FLY + stay(trip.answer.hops.length)) trip.hop < trip.answer.hops.length - 1 ? arrive(trip.hop + 1) : finish();
    }
  }
  if (!trip || trip.done) { const k = 1 - Math.exp(-dt * 4); eye.at = mix(eye.at, aim.at, k); eye.far += (aim.far - eye.far) * k; }
  gl.viewport(0, 0, w, h);
  gl.bindFramebuffer(gl.FRAMEBUFFER, places ? camera : null);
  if (!places) { gl.clearColor(.027, .024, .051, 1); gl.clear(gl.COLOR_BUFFER_BIT); return; }
  gl.clearColor(0, 0, 0, 1);
  gl.clear(gl.COLOR_BUFFER_BIT);
  const see = look(), dots = Math.min(devicePixelRatio, 2);
  gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE);
  gl.bindVertexArray(starShape);
  const have = Math.max(0, linked);
  if (have) {
    gl.useProgram(threads.p); gl.uniformMatrix4fv(threads.at.see, false, see); gl.uniform3fv(threads.at['colours[0]'], rgb.flat());
    gl.uniform1f(threads.at.dim, trip ? .022 : .035);
    gl.drawElements(gl.LINES, have * LINES * 2, gl.UNSIGNED_INT, 0);
  }
  gl.useProgram(stars.p); gl.uniformMatrix4fv(stars.at.see, false, see); gl.uniform3fv(stars.at['colours[0]'], rgb.flat());
  gl.uniform1f(stars.at.dim, trip ? .4 : .6); gl.uniform1f(stars.at.dot, 2.1 * dots); gl.uniform1f(stars.at.linked, news?.phase === 'build' ? news.linked : count);
  gl.drawArrays(gl.POINTS, 0, count);
  gl.bindFramebuffer(gl.FRAMEBUFFER, null); gl.disable(gl.BLEND);
  gl.useProgram(develop.p); gl.bindVertexArray(empty); gl.bindTexture(gl.TEXTURE_2D, film); gl.drawArrays(gl.TRIANGLES, 0, 3);
  gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);
  drawTrip(see, t, dots);
  label(see);
};

const WAY = [1, .82, .4], WHITE = [1, 1, 1];
const drawTrip = (see, t, dots) => {
  const lines = [], points = [], point = (to, p, c, a, size = 0) => to.push(...p, ...c, a, size);
  if (trip) {
    const {answer: {hops, hits}, hop, done} = trip, here = place(hops[hop].id), s = t - trip.since;
    const reach = done ? 0 : Math.max(0, Math.min(1, (s - FLY * .7) / .5));
    if (reach) for (const id of hops[hop].seen) { const to = place(id); point(lines, here, WHITE, .3 * reach); point(lines, mix(here, to, reach), WHITE, .3 * reach); point(points, to, WHITE, .5 * reach, 6); }
    const shown = done ? hops.length - 1 : hop;
    for (let i = 1; i <= shown; i++) {
      const a = place(hops[i - 1].id), b = place(hops[i].id), part = i === shown && !done && FLY ? Math.min(1, s / FLY) : 1;
      for (let k = 1; k < 160 * part; k++) point(points, mix(a, b, k / 160), WAY, .75, 3.2);
    }
    for (let i = 0; i <= shown; i++) point(points, place(hops[i].id), WAY, .95, i === hop ? 17 : 11);
    if (done) for (const hit of hits) point(points, place(hit.id), WHITE, .8, 9);
  }
  if (chosen && !$('card').hidden && (!trip || trip.done)) point(points, place(chosen.id), WAY, .95, 15);
  if (!points.length) return;
  gl.bindVertexArray(markShape); gl.useProgram(marks.p); gl.uniformMatrix4fv(marks.at.see, false, see); gl.uniform1f(marks.at.dot, dots);
  gl.bindBuffer(gl.ARRAY_BUFFER, markBuffer);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([...lines, ...points]), gl.STREAM_DRAW);
  gl.uniform1i(marks.at.round, 0); gl.drawArrays(gl.LINES, 0, lines.length / 8);
  gl.uniform1i(marks.at.round, 1); gl.drawArrays(gl.POINTS, lines.length / 8, points.length / 8);
};

const middle = ids => [0, 1, 2].map(k => ids.map(i => places[3 * i + k]).sort((a, b) => a - b)[ids.length >> 1] / 16000);
const label = see => {
  const names = [];
  (news?.topics ?? []).forEach((topic, i) => {
    if (!topicLabels.has(topic.name)) topicLabels.set(topic.name, tag(topic.name, COLOURS[i]));
    let at = !trip && !chosen ? onScreen(see, middle(topic.typical)) : null;
    if (at && names.some(o => Math.abs(o[1] - at[1]) * innerHeight < 20 && Math.abs(o[0] - at[0]) * innerWidth < 92)) at = null;
    if (at) names.push(at);
    put(topicLabels.get(topic.name), at);
  });
  const want = trip ? trip.answer.hops.slice(0, trip.done ? undefined : trip.hop + 1) : [];
  if (chosen && !$('card').hidden && !want.some(h => h.id === chosen.id)) want.push(chosen);
  if (stops.length !== want.length || stops.some((s, i) => s.id !== want[i].id)) {
    stops.forEach(s => s.span.remove());
    stops = want.map(h => { const span = tag(h.title, ''); span.className = 'stop'; return {id: h.id, span}; });
  }
  const taken = [];
  for (const s of [...stops].reverse()) { // the newest stop is the most important one
    let at = onScreen(see, place(s.id));
    if (at && taken.some(o => Math.abs(o[1] - at[1]) * innerHeight < 18 && Math.abs(o[0] - at[0]) * innerWidth < 170)) at = null;
    if (at) taken.push(at);
    put(s.span, at, 14);
  }
};

// ---- hands
let down = null, fingers = new Map();
canvas.onpointerdown = e => { canvas.setPointerCapture(e.pointerId); fingers.set(e.pointerId, [e.clientX, e.clientY]); down = {x: e.clientX, y: e.clientY, moved: 0}; };
canvas.onpointermove = e => {
  const was = fingers.get(e.pointerId);
  if (!was) return;
  touched = performance.now() / 1000;
  if (fingers.size === 2) {
    const other = [...fingers].find(([id]) => id !== e.pointerId)[1], d = p => Math.hypot(p[0] - other[0], p[1] - other[1]);
    zoom(d(was) / Math.max(1, d([e.clientX, e.clientY])));
    down.moved = 99;
  } else {
    eye.yaw -= (e.clientX - was[0]) * .005; eye.pitch = Math.max(-1.5, Math.min(1.5, eye.pitch + (e.clientY - was[1]) * .005));
    down.moved += Math.abs(e.clientX - was[0]) + Math.abs(e.clientY - was[1]);
  }
  fingers.set(e.pointerId, [e.clientX, e.clientY]);
};
canvas.onpointercancel = e => fingers.delete(e.pointerId);
canvas.onpointerup = e => {
  fingers.delete(e.pointerId);
  if (!down || down.moved > 5 || !places || (trip && !trip.done)) return;
  const see = look();
  let best = -1, near = 14;
  for (let i = 0; i < count; i++) {
    const at = onScreen(see, place(i));
    if (!at) continue;
    const d = Math.hypot(at[0] * innerWidth - e.clientX, at[1] * innerHeight - e.clientY) + at[2] * 3;
    if (d < near) { near = d; best = i; }
  }
  if (best >= 0) { say('article', {id: best}); if (!trip) aim.at = place(best); }
  else if (trip) { $('card').hidden = true; $('found').hidden = false; }
  else home();
};
const zoom = by => { touched = performance.now() / 1000; aim.far = Math.max(.03, Math.min(6, aim.far * by)); };
canvas.onwheel = e => { e.preventDefault(); zoom(Math.exp(e.deltaY * .0015)); };
canvas.onkeydown = e => {
  const turn = {ArrowLeft: [-.1, 0], ArrowRight: [.1, 0], ArrowUp: [0, .1], ArrowDown: [0, -.1]}[e.key];
  if (turn) { eye.yaw += turn[0]; eye.pitch = Math.max(-1.5, Math.min(1.5, eye.pitch + turn[1])); touched = performance.now() / 1000; }
  if (e.key === '+') zoom(.85);
  if (e.key === '-') zoom(1.18);
};
const home = () => { leave(); aim.at = [0, 0, 0]; aim.far = HOME; turning = !calm; };
onkeydown = e => { if (e.key === 'Escape') trip && !trip.done ? (arrive(trip.answer.hops.length - 1), finish()) : home(); };

$('back').onclick = () => { $('card').hidden = true; $('found').hidden = false; };
const from = article => { start = article ? article.id : -1; $('from').hidden = !article; if (article) $('from').querySelector('b').textContent = article.title; };
const ask = text => { if (!text.trim() || waiting || news?.phase !== 'ready') return; waiting = true; $('question').value = text; tell(); say('find', {text, id: start}); };
$('begin').onclick = () => { from(chosen); $('question').focus(); };
$('from').querySelector('button').onclick = () => from(null);
$('ask').onsubmit = e => { e.preventDefault(); ask($('question').value); };
$('again').onclick = () => { home(); from(null); say('again'); };
$('ideas').append(...IDEAS.map(text => { const b = document.createElement('button'); b.type = 'button'; b.textContent = text; b.onclick = () => ask(text); return b; }));

connect();
requestAnimationFrame(draw);
