// node scripts/render_acoustic_music.mjs [output-directory]
// Three original scores. Instruments are generated from delay lines, oscillators and
// seeded noise; there are no MIDI files, patches, sample banks or other source media.
// The only executable dependency is FFmpeg. Use the same Node/FFmpeg versions for a
// byte-identical encode (checked with Node 24.3.0 and FFmpeg 9.0.1 on macOS arm64).
// This renderer never touches the first three PocketCut Originals.
import { mkdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const output = process.argv[2] ?? fileURLToPath(new URL('../app/src/main/res/raw/', import.meta.url));
mkdirSync(output, { recursive: true });
const sr = 44100, tau = 2 * Math.PI;
const hz = note => 440 * 2 ** ((note - 69) / 12);
const { sin, exp, min, max } = Math;

// A delay-line string with fractional tuning and a one-pole loss at the bridge.
// Initial displacement and pick noise change with pluck position, not just pitch.
function plucked(freq, random, upright) {
  const loss = upright ? .48 : .31, period = sr / freq - loss;
  const n = Math.floor(period), fraction = period - n;
  const line = new Float64Array(n + 1), pick = (upright ? .28 : .13) + random() * .08;
  const damping = exp(-(upright ? 3.2 : 1.65) / freq);
  let mean = 0;
  for (let i = 0; i < line.length; i++) {
    const x = i / line.length;
    line[i] = (x < pick ? x / pick : (1 - x) / (1 - pick)) - .5 + (random() - .5) * (upright ? .07 : .24);
    mean += line[i] / line.length;
  }
  for (let i = 0; i < line.length; i++) line[i] -= mean;
  let head = 0, prev = 0;
  return t => {
    const next = (head + 1) % line.length;
    const y = line[next] * (1 - fraction) + line[head] * fraction;
    line[head] = damping * ((1 - loss) * y + loss * prev);
    prev = y; head = next;
    // Brief body modes at the bridge: different cavities for guitar and double bass.
    const body = t < .16 ? exp(-37 * t) * (.13 * sin(tau * (upright ? 88 : 103) * t) + .08 * sin(tau * (upright ? 143 : 212) * t)) : 0;
    return (1.8 * y + body) * min(1, t / .004);
  };
}

// Hammered, slightly stiff strings: faster fading upper partials, soft unison
// beating, keyboard-dependent decay and brightness that follows the strike.
function piano(freq, velocity) {
  const partials = [1, .49, .24, .12, .085, .047, .026].map((amp, i) => {
    const k = i + 1;
    const omega = tau * freq * k * Math.sqrt(1 + .00010 * (k * k - 1));
    const decay = .32 + .25 * freq / 440 + .37 * i;
    return [omega, amp * (i ? .52 + velocity : 1), decay];
  });
  return t => {
    let value = 0;
    for (const [w, a, d] of partials) value += a * sin(w * t) * exp(-d * t);
    const unison = .28 * sin(tau * freq * 1.00085 * t) * exp(-.72 * t);
    return (value + unison) * min(1, t / .006);
  };
}

// Cup-muted brass: lip attack, a delayed shallow vibrato and a warm midrange formant.
function trumpet(freq, velocity) {
  return t => {
    const p = tau * freq * t + .18 * min(1, t * 3) * sin(tau * 5.3 * t) - 1.1 * (1 - exp(-28 * t));
    const brightness = .7 + velocity * .35 + .25 * exp(-12 * t);
    return (.73 * sin(p) + brightness * (.47 * sin(2 * p) + .30 * sin(3 * p) + .13 * sin(4 * p) + .11 * sin(5 * p))) *
      min(1, t / .038) * (.82 + .18 * exp(-5 * t));
  };
}
function kit(kind, random) {
  let prev = 0;
  return t => {
    const noise = random() * 2 - 1, high = (noise - prev) * .46; prev = noise;
    if (kind === 'kick') return sin(tau * (51 * t + 1.3 * (1 - exp(-39 * t)))) * exp(-17 * t);
    if (kind === 'rim') return (.62 * sin(tau * 462 * t) * exp(-60 * t) + high * exp(-36 * t)) * min(1, t / .002);
    // A stick attack and several inharmonic metallic modes under a noise wash.
    return (high * (.26 * exp(-10 * t) + exp(-66 * t)) + .14 * exp(-6 * t) *
      (sin(tau * 3127 * t) + .73 * sin(tau * 4733 * t) + .52 * sin(tau * 6271 * t))) * min(1, t / .0015);
  };
}

function studio(bpm, beats, seed) {
  const beat = 60 / bpm, count = Math.round(beats * beat * sr);
  const l = new Float32Array(count), r = new Float32Array(count);
  const random = () => (seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0) / 4294967296;
  function voice(kind, at, note, length, velocity, pan = 0) {
    const start = Math.round(at * beat * sr), seconds = length * beat;
    const end = min(count - start, Math.round(seconds * sr));
    const freq = hz(note);
    const sample = kind === 'guitar' || kind === 'bass' ? plucked(freq, random, kind === 'bass') :
      kind === 'piano' ? piano(freq, velocity) : kind === 'trumpet' ? trumpet(freq, velocity) : kit(kind, random);
    const gl = velocity * Math.sqrt((1 - pan) / 2), gr = velocity * Math.sqrt((1 + pan) / 2);
    const release = kind === 'piano' ? .14 : kind === 'trumpet' ? .055 : .032;
    for (let i = 0; i < end; i++) {
      const t = i / sr, v = sample(t) * min(1, (seconds - t) / release);
      l[start + i] += v * gl; r[start + i] += v * gr;
    }
  }
  function pcm() {
    // Early reflections in a small stereo room. Master in floating point.
    const leftTap = Math.round(.019 * sr), rightTap = Math.round(.031 * sr), lateTap = Math.round(.067 * sr);
    const buf = Buffer.alloc(count * 8);
    for (let i = 0; i < count; i++) {
      if (i >= lateTap) {
        l[i] += .13 * r[i - leftTap] + .07 * l[i - lateTap];
        r[i] += .14 * l[i - rightTap] + .07 * r[i - lateTap];
      }
      const fade = min(1, i / (.01 * sr), (count - 1 - i) / (.22 * sr));
      buf.writeFloatLE(l[i] * fade, 8 * i); buf.writeFloatLE(r[i] * fade, 8 * i + 4);
    }
    return buf;
  }
  return { voice, pcm };
}

// Alternating thumb in open D (D A D F# A D). Arrays go low to high by string;
// a null string is muted. The fingers carry the moving top voice. A–A'–B–A/coda.
function postcards({ voice }) {
  const D = [38,45,50,54,57,62], Bm = [null,47,50,54,57,62], G = [43,47,50,55,59,64];
  const A = [null,45,52,57,59,64], Em = [40,47,52,55,59,64], Fs = [42,49,54,57,61,64];
  const verse = [D,Bm,G,A,D,Fs,G,A], bridge = [Em,G,D,Bm,Em,Fs,G,A];
  const patterns = [
    [[0,-1],[0,5],[.5,3],[1,2],[1.5,4],[1.75,5],[2,-1],[2.5,3],[3,2],[3.5,4]],
    [[0,-1],[.25,4],[.75,5],[1,2],[1.5,3],[2,-1],[2.25,5],[2.75,4],[3,2],[3.5,5]],
    [[0,-1],[0,4],[.5,5],[1,2],[1.75,3],[2,-1],[2.5,4],[2.75,5],[3,2],[3.5,3]],
  ];
  const lines = Array.from({ length: 6 }, () => []);
  for (let bar = 0; bar < 32; bar++) {
    const m = bar % 8, middle = bar >= 16 && bar < 24, c = bar === 31 ? D : (middle ? bridge : verse)[m];
    const bass = c[0] == null ? 1 : 0, events = patterns[(bar + Math.floor(bar / 8)) % 3];
    function pick(time, string, pitch, strength) {
      lines[string].push([bar * 4 + time, pitch, strength * (middle ? .82 : 1)]);
    }
    if (bar === 31) {
      for (let s = 0; s < 6; s++) pick(s * .035, s, D[s], .68 - s * .03);
      continue;
    }
    for (const [b, s] of events) {
      const string = s < 0 ? bass : s;
      const embellish = middle ? [3,0,2,4,0,2,3,0] : [2,0,3,0,4,2,0,0];
      const pitch = c[string] + (s === 5 && b < 2 ? embellish[m] : 0);
      pick(b + (s === 5 ? .014 : 0), string, pitch, s < 0 ? .66 : s === 5 ? .62 : b % 1 ? .40 : .48);
    }
  }
  lines.forEach((events, string) => events.forEach(([at, pitch, level], i) => {
    // Damp a string as the same fingerboard course is fretted or picked again.
    voice('guitar', at, pitch, min((events[i + 1]?.[0] ?? 128) - at, 4), level, (string - 2.5) * .065);
  }));
}

// Solo in Ab, 3/4. The left hand changes from open tenths to rolled chords in
// the middle eight; the right hand answers a four-note rising question in octaves.
function intervals({ voice }) {
  const Ab = [44,51,60,63], Fm = [41,48,56,63], Db = [37,44,53,60], Eb = [39,46,55,62];
  const Cm = [36,43,51,58], Bbm = [34,41,49,56], Gb = [42,49,58,65];
  const verse = [Ab,Fm,Db,Eb,Cm,Fm,Db,Eb], bridge = [Bbm,Gb,Db,Ab,Bbm,Fm,Db,Eb];
  // Each pair gives a beat offset and a melody note; spaces between phrases matter.
  const a = [[[.5,72],[1.5,75],[2.25,77]],[[0,79],[1.75,75]],[[0,77],[1,72],[2,68]],[[.5,70],[1.5,72]],
    [[0,75],[1.5,79],[2.25,82]],[[0,80],[2,77]],[[0,75],[1,73],[2.5,68]],[[0,70],[1.75,67]]];
  const b = [[[0,77],[1.75,80]],[[0,82],[1,85],[2.5,82]],[[0,80],[2,77]],[[0,75],[1.75,72]],
    [[.5,73],[1.5,77],[2.25,80]],[[0,84],[1.5,82]],[[0,80],[1,77],[2,73]],[[0,74],[1.5,70]]];
  function key(at, n, hold, v) { voice('piano', at, n, hold, v, max(-.46, min(.46, (n - 60) * .014))); }
  for (let bar = 0; bar < 32; bar++) {
    const m = bar % 8, at = bar * 3, middle = bar >= 16 && bar < 24;
    const c = bar === 31 ? Ab : (middle ? bridge : verse)[m];
    const swell = .86 + .15 * Math.sin(Math.PI * m / 7) + (middle ? .12 : 0);
    key(at, c[0], 3.15, .41 * swell);
    if (bar === 31) {
      [c[1],c[2],c[3],68,72,80].forEach((n, i) => key(at + .12 + i * .06, n, 2.65 - i * .06, i === 5 ? .44 : .22));
      continue;
    }
    if (middle) c.slice(1).forEach((n, i) => key(at + 1 + .038 * i, n, 2, .22 * swell));
    else {
      key(at + (m % 2 ? .75 : 1), c[1], 2.14, .26 * swell);
      key(at + 1.52, c[2], 1.55, .19 * swell);
      if (m % 2 === 0 || bar >= 8) key(at + 2.03, c[3], 1.12, .21 * swell);
    }
    const melody = (middle ? b : a)[m];
    melody.forEach(([t, n], i) => {
      const start = at + t + .026, hold = (melody[i + 1]?.[0] ?? 3.18) - t;
      key(start, n, hold + .10, (.47 + (i === 0 ? .09 : 0)) * swell);
      if ((middle || bar >= 24) && i === 0) key(start + .014, n - 12, hold, .18 * swell);
      if (bar >= 8 && bar < 16 && i === melody.length - 1 && t < 2) key(at + 2.55, n + 2, .58, .34);
    });
  }
}

// 4-bar count-in groove, two choruses of the head, bridge, return and a 4-bar tag.
// Concert Bb. Each chord supplies the walking changes plus rootless piano voicing.
function corner({ voice }) {
  const Bb = [34,38,41,[57,62,65,67]], Gm = [31,34,38,[53,58,62,69]], Cm = [36,39,43,[58,63,67,74]];
  const F = [29,33,36,[57,63,67,74]], D = [38,42,45,[54,60,64,69]], Eb = [39,43,46,[55,62,65,70]];
  const Ab = [32,36,39,[54,60,65,70]], G = [31,35,38,[53,59,64,69]];
  const head = [Bb,Gm,Cm,F,Bb,D,Gm,F], bridge = [Eb,Ab,Bb,G,Cm,D,Gm,F];
  const chords = [Bb,Gm,Cm,F,...head,...head,...bridge,...head,Cm,F,Bb,Bb];
  const tune = [[[.5,65],[1,67],[1.5,70],[3,74]],[[0,72],[1.5,70],[2,67]],[[.5,67],[1,70],[2,75],[3.5,74]],[[0,72],[2,69]],
    [[0,70],[.5,74],[1.5,77],[3,74]],[[.5,76],[1,74],[2,72],[2.5,69]],[[0,70],[1.5,67],[2.5,65]],[[.5,63],[1,65],[2.5,69]]];
  const answer = [[[0,75],[1.5,79],[2,77]],[[.5,78],[1,75],[3,72]],[[0,74],[1,77],[2.5,79]],[[0,77],[1.5,74],[2,71]],
    [[.5,72],[1.5,75],[2.5,79]],[[0,78],[1,76],[2.5,74]],[[0,77],[1.5,74],[3,70]],[[0,69],[1.5,67],[2.5,65]]];
  const swing = b => Number.isInteger(b) ? b : Math.floor(b) + 2/3;
  chords.forEach(([root, third, fifth, keys], bar) => {
    const at = bar * 4, next = chords[bar + 1]?.[0] ?? root;
    if (bar === 39) {
      voice('bass', at, root, 3.3, .83);
      keys.forEach(n => voice('piano', at + .025, n, 3.1, .29, -.36));
      voice('trumpet', at + .034, 70, 2.4, .45, .26); voice('ride', at, 0, 3, .4, .42);
      return;
    }
    [root, bar % 2 ? fifth : third, bar % 2 ? third + 12 : fifth, next + (bar % 3 ? 1 : -1)].forEach((n, i) =>
      voice('bass', at + i, n, i === 3 ? .78 : .91, i === 0 ? .83 : .68, -.08));
    const stabs = [[.5,2],[1.5,3.5],[0,2.5],[1,2.5]][bar % 4];
    stabs.forEach((t, j) => keys.forEach((n, k) => voice('piano', at + swing(t) + k * .009, n,
      j && bar % 2 === 0 ? .86 : .43, .22 - k * .009, -.36)));
    for (const t of [0,1,1.5,2,3,3.5]) voice('ride', at + swing(t), 0, t % 1 ? .39 : .94, t % 1 ? .16 : .28, .42);
    for (const t of [1,3]) voice('rim', at + t + .028, 0, .35, .25, .14);
    voice('kick', at, 0, .53, .28); voice('kick', at + 2, 0, .48, .22);
    if (bar < 3) return;
    const middle = bar >= 20 && bar < 28, m = (bar + 4) % 8;
    const phrase = bar === 3 ? [[3,62],[3.5,63]] : bar === 38 ? [[0,74],[1.5,72],[3,67]] : (middle ? answer : tune)[m];
    phrase.forEach(([b,n], i) => {
      if (bar >= 12 && bar < 20 && (bar + i) % 6 === 0) return; // rests on the second pass
      const t = swing(b), gap = swing(phrase[i + 1]?.[0] ?? 4) - t;
      voice('trumpet', at + t + .023, n, min(gap * .89, i === 0 ? 1.55 : 1.20), i === 0 ? .47 : .40, .26);
    });
  });
}

function encode(id, title, pcm) {
  const input = ['-hide_banner','-nostats','-f','f32le','-ar',String(sr),'-ac','2','-i','pipe:0'];
  function ffmpeg(args) {
    const p = spawnSync('ffmpeg', [...input, ...args], { input: pcm, encoding: 'utf8' });
    if (p.error || p.status !== 0) throw p.error ?? new Error(p.stderr);
    return p.stderr;
  }
  // Match the older library's -16 LUFS integrated level. A look-ahead limiter
  // catches occasional transients and reserves peak headroom before lossy encoding.
  const stats = ffmpeg(['-af','ebur128=framelog=verbose','-f','null','-']);
  const loudness = stats.match(/Integrated loudness:\s*I:\s*([-\d.]+) LUFS/);
  if (!loudness) throw new Error('Cannot read FFmpeg integrated loudness');
  const gain = (-16 - Number(loudness[1])).toFixed(2);
  ffmpeg(['-loglevel','error','-af',`volume=${gain}dB,alimiter=limit=0.82:attack=4:release=60:level=false:latency=true`,
    '-c:a','aac','-b:a','112k','-threads:a','1','-fflags','+bitexact','-flags:a','+bitexact','-movflags','+faststart',
    '-metadata',`title=${title}`,'-metadata','artist=PocketCut Originals','-metadata',
    'comment=Original synthesized music. Royalty-free for personal and commercial videos; no attribution required.',
    '-y',resolve(output, `music_${id}.m4a`)]);
  console.log(`${title}: ${pcm.length / (8 * sr)} s`);
}
for (const [id,title,bpm,beats,score] of [
  ['cedar_postcards','Cedar Postcards',96,32*4,postcards],
  ['intervals_of_light','Intervals of Light',64,32*3,intervals],
  ['corner_table_hop','Corner Table Hop',150,40*4,corner],
]) {
  const mix = studio(bpm, beats, bpm * 7919);
  score(mix);
  encode(id, title, mix.pcm());
}
