// Optional maintainer tool: node scripts/render_sample_music.mjs (Node + FFmpeg).
// Every note and drum below is synthesized. No samples, soundfonts or transcribed songs.
// Outputs are checked into res/raw; building or using PocketCut never runs this script.
import { mkdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const dir = fileURLToPath(new URL('../app/src/main/res/raw/', import.meta.url));
mkdirSync(dir, { recursive: true });
const sr = 44100, tau = 2 * Math.PI;
const scores = [
  { id: 'paper_lanterns', title: 'Paper Lanterns', bpm: 80, bars: 24,
    chords: [[50,57,60,65], [55,59,64,69], [48,55,59,64], [53,57,60,64]],
    motif: [[0.5,2], [1.25,1], [2.75,3], [3.5,2]] },
  { id: 'sidewalk_steps', title: 'Sidewalk Steps', bpm: 120, bars: 48,
    chords: [[45,52,55,60], [53,57,60,67], [48,55,60,64], [55,59,62,69]],
    motif: [[0,1], [0.75,2], [1.5,3], [2.25,1], [3.5,0]] },
  { id: 'blue_hour_drift', title: 'Blue Hour Drift', bpm: 72, bars: 36,
    chords: [[50,57,61,66], [47,54,57,62], [43,50,54,59], [45,52,57,62]],
    motif: [[0.75,2], [2.5,3]] },
];

function render(s, style) {
  const beat = 60 / s.bpm, len = Math.round(s.bars * 4 * beat * sr);
  const l = new Float32Array(len), r = new Float32Array(len);
  let seed = 81411 + style;
  const random = () => (seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0) / 4294967296;
  function voice(kind, at, note, beats, gain, pan = 0) {
    const start = Math.round(at * beat * sr), seconds = beats * beat;
    const count = Math.min(Math.round(seconds * sr), len - start);
    const freq = 440 * 2 ** ((note - 69) / 12), w = tau * freq;
    const gl = gain * Math.sqrt((1 - pan) / 2), gr = gain * Math.sqrt((1 + pan) / 2);
    let last = 0;
    for (let j = 0; j < count; j++) {
      const t = j / sr, p = w * t, sin = Math.sin, exp = Math.exp;
      let v, attack = .009, release = .055;
      switch (kind) {
        case 'keys': v = sin(p + 1.65 * exp(-4*t) * sin(2*p)) * (.72*exp(-2.2*t) + .28*exp(-.65*t)); break;
        case 'pluck': v = (sin(p) + .48*sin(2*p) + .2*sin(3*p) + .1*sin(4*p)) * exp(-5*t); attack = .004; break;
        case 'pad': v = (sin(p) + .48*sin(p*1.003) + .17*sin(2*p + .22*sin(1.1*t))) * (.85 + .15*sin(1.4*t)); attack = .32; release = .45; break;
        case 'bell': v = (sin(p) + .48*exp(-2.7*t)*sin(2.4*p) + .21*exp(-5*t)*sin(4.1*p)) * exp(-1.6*t); break;
        case 'bass': v = (sin(p) + .24*sin(2*p) + .1*exp(-6*t)*sin(3*p)) * exp(-1.5*t); break;
        case 'kick': v = sin(tau * (46*t + 1.9*(1-exp(-38*t)))) * exp(-11*t); attack = .002; break;
        default: {
          const noise = random()*2-1, high = (noise-last)*.6; last = noise;
          v = kind === 'hat' ? high*exp(-52*t) : (high + .36*sin(tau*182*t))*exp(-19*t);
          attack = .002;
        }
      }
      const env = Math.min(1, t/attack) * Math.min(1, Math.max(0, seconds-t)/release);
      l[start+j] += gl*v*env; r[start+j] += gr*v*env;
    }
  }
  for (let bar = 0; bar < s.bars; bar++) {
    const at = bar*4, c = s.chords[bar%4], phrase = Math.floor(bar/4), last = bar === s.bars-1;
    const lift = bar >= s.bars/3 && bar < s.bars*.8;
    if (style === 0) {
      for (const strike of (bar%2 ? [0,2.5] : [0,1.75,3.25]))
        c.forEach((n,i) => voice('keys', at+strike+i*.017, n, strike===0 ? 1.6 : .72, .15, (i-1.5)*.24));
      for (const [b,n,d] of [[0,c[0]-12,1.38],[1.65,c[1]-12,.57],[2.5,c[0]-12,1.05]]) voice('bass',at+b,n,d,.46);
      if (bar>1 && !last) {
        for (const b of [0,2.55]) voice('kick',at+b,0,.62,.55);
        for (const b of [1.03,3.03]) voice('snare',at+b,0,.42,.25,-.16);
        for(let i=0;i<8;i++) voice('hat',at+i/2+(i%2)*.08,0,.21,i%2?.09:.14,.32);
      }
    } else if (style === 1) {
      for (let i=0;i<8;i++) {
        const n = c[[0,2,1,3,1,2,3,2][(i+(bar%2)*2)%8]]+12;
        voice('pluck',at+i/2,n,.44,i%2?.16:.23,i%2?.4:-.4);
        if (bar>1 && !last) voice('hat',at+i/2+.24,0,.2,i%2?.12:.17,.28);
      }
      for (const b of [0,1.5,2,3.25]) voice('bass',at+b,c[b===3.25?1:0]-12,.62,.48);
      if (!last) {
        for (const b of (lift?[0,1,2,3]:[0,2])) voice('kick',at+b,0,.66,.63);
        for (const b of [1,3]) voice('snare',at+b,0,.46,.32,-.1);
      }
    } else {
      c.forEach((n,i) => voice('pad',at+i*.08,n+(i>1?12:0),4.45,.125,(i-1.5)*.42));
      voice('pad',at,c[0]-12,3.85,.26);
      if (lift) voice('keys',at+1.5,c[1]+12,1.4,.11,-.45);
    }
    // Alternate motif, register, accents and empty space over the form, not a tiled recording.
    if (!last && (style===2 || (bar>2 && bar<s.bars-2))) {
      s.motif.forEach(([b,degree],i) => {
        if ((!lift && (i+bar)%3===1) || (bar%4===3 && i>1)) return;
        const k = (degree + (phrase%3===1 && i===1 ? 1:0))%4;
        voice(style===1?'keys':'bell', at+b, c[k]+12+(lift && i===0 && style===2?12:0),
              style===2?2.35:.86, style===2?.18:.16, i%2?.28:-.24);
      });
    }
  }
  // Short stereo reflections, gentle cross-delay and smooth endpoints. Mix below full scale.
  const d1 = Math.round(sr*beat*.75), d2 = Math.round(sr*beat*.5);
  let peak = 0;
  for (let i=0;i<len;i++) {
    if(i>d1) l[i] += r[i-d1]*(style===2?.22:.11);
    if(i>d2) r[i] += l[i-d2]*(style===2?.18:.09);
    const fade = Math.min(1, i/(sr*.04), (len-1-i)/(sr*(style===2?2.5:1.1)));
    l[i] *= fade; r[i] *= fade; peak = Math.max(peak,Math.abs(l[i]),Math.abs(r[i]));
  }
  // Match integrated playback loudness across the percussive and sustained arrangements.
  const trimDb = [0, -.6, -3.5][style];
  const pcm = Buffer.alloc(len*4), scale = 27500/peak * 10**(trimDb/20);
  for(let i=0;i<len;i++) { pcm.writeInt16LE(Math.round(l[i]*scale),i*4); pcm.writeInt16LE(Math.round(r[i]*scale),i*4+2); }
  const enc = spawnSync('ffmpeg',['-hide_banner','-loglevel','error','-y','-f','s16le','-ar',String(sr),'-ac','2','-i','pipe:0',
    '-c:a','aac','-b:a','112k','-movflags','+faststart','-metadata',`title=${s.title}`,'-metadata','artist=PocketCut Originals',
    '-metadata','comment=Original synthesized music. Royalty-free for personal and commercial videos; no attribution required.',
    `${dir}music_${s.id}.m4a`],{input:pcm,stdio:['pipe','inherit','inherit']});
  if(enc.error || enc.status!==0) throw enc.error ?? new Error(`FFmpeg exited ${enc.status}`);
  console.log(`${s.title}: ${len/sr} s, ${s.bpm} BPM`);
}
scores.forEach(render);
