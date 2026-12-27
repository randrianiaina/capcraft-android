// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 the CapCraft contributors

// The sound of an animation, made here out of numbers: nothing recorded,
// nothing downloaded, nobody's rights. A script asks for it with
//   const SOUND = { music: 'upbeat', effects: [{ name: 'whoosh', at: 0.2 }] };
'use strict';

const RATE = 32000;

function makeSound(seconds, spec) {
  const N = Math.max(1, Math.round(seconds * RATE)), L = new Float32Array(N), R = new Float32Array(N), wet = new Float32Array(N);
  let seed = 7;
  const noise = () => { seed = (Math.imul(seed, 1103515245) + 12345) & 0x7fffffff; return seed / 0x3fffffff - 1; };
  const unit = (v, or) => (Number.isFinite(v) ? Math.min(1.5, Math.max(0, v)) : or);
  /** Adds a sound `long` seconds from `at`; `f` gives its value at a time of its own. */
  const put = (at, long, volume, pan, echo, f) => {
    const from = Math.round(at * RATE), n = Math.round(long * RATE), l = volume * Math.min(1, 1 - pan), r = volume * Math.min(1, 1 + pan);
    for (let i = 0; i < n; i++) {
      const v = f(i / RATE, i / n), k = from + i;
      if (k < 0 || k >= N) continue;
      L[k] += v * l; R[k] += v * r; wet[k] += v * volume * echo;
    }
  };
  const sin = x => Math.sin(2 * Math.PI * x);
  /** Noise through a band that moves: `hz(p)` its middle, `q` how narrow. */
  const band = (hz, q = 1.2) => {
    let one = 0, two = 0;
    return p => {
      const g = Math.tan(Math.PI * Math.min(0.45, hz(p) / RATE)), a = 1 / (1 + g * (g + 1 / q));
      const mid = a * (one + g * (noise() - two)), low = two + g * mid;
      one = 2 * mid - one; two = 2 * low - two;
      return mid;
    };
  };
  const swell = p => Math.sin(Math.PI * Math.min(1, Math.max(0, p)));
  const pip = (at, hz, long, volume, pan = 0, echo = 0.3) => { let ph = 0; put(at, long, volume, pan, echo, (s, p) => { ph += (typeof hz === 'function' ? hz(p) : hz) / RATE; return sin(ph) * Math.min(1, s * 400) * (1 - p) ** 2; }); };

  const EFFECTS = {
    whoosh: (at, v) => { const b = band(p => 300 + 2600 * swell(p), 1.4); put(at - 0.15, 0.7, v * 0.5, 0, 0.2, (s, p) => b(p) * swell(p) ** 2); },
    pop: (at, v) => pip(at, p => 900 - 650 * p, 0.12, v * 0.7),
    click: (at, v) => pip(at, 1800, 0.03, v * 0.5, 0, 0.1),
    ding: (at, v) => [1, 2.76, 5.4].forEach((m, i) => pip(at, 1046 * m, 1.6 / (1 + i), (v * 0.3) / (1 + i), 0, 0.5)),
    sparkle: (at, v) => { for (let i = 0; i < 9; i++) pip(at + i * 0.055, 1400 * 2 ** ((i * 5 % 12) / 12 + i / 12), 0.5, v * 0.13, i / 4.5 - 1, 0.6); },
    impact: (at, v) => { let ph = 0; put(at, 0.9, v * 0.95, 0, 0.35, (s, p) => { ph += (42 + 110 * Math.exp(-s * 22)) / RATE; return (sin(ph) + noise() * 0.25 * Math.exp(-s * 60)) * Math.exp(-s * 5) * (1 - p); }); },
    riser: (at, v) => { const b = band(p => 250 + 5000 * p * p, 2); put(at, 1.2, v * 0.4, 0, 0.3, (s, p) => b(p) * p * p * Math.min(1, (1 - p) * 30)); },
    cash: (at, v) => { EFFECTS.click(at, v); [0.07, 0.16].forEach((d, i) => [2093, 2637, 3136].forEach(hz => pip(at + d, hz * (1 + i * 0.12), 0.7, v * 0.13, 0, 0.4))); },
    drop: (at, v) => pip(at, p => 500 + 900 * p * p, 0.16, v * 0.6, 0, 0.6),
    cork: (at, v) => { pip(at, p => 420 - 250 * p, 0.09, v * 0.95); const b = band(() => 5200, 0.8); put(at + 0.03, 0.9, v * 0.24, 0, 0.2, (s, p) => b(p) * Math.exp(-s * 4) * (1 - p)); },
    fizz: (at, v, long = 2) => { const b = band(() => 6200, 0.9); put(at, long, v * 0.14, 0, 0.2, (s, p) => b(p) * swell(p) ** 0.4 * (0.6 + 0.4 * Math.abs(noise()))); },
    splash: (at, v) => { const b = band(p => 2600 - 1900 * p, 0.8); put(at, 0.9, v * 0.6, 0, 0.35, (s, p) => b(p) * Math.min(1, s * 60) * Math.exp(-s * 5)); for (let i = 0; i < 7; i++) EFFECTS.drop(at + 0.15 + i * 0.09, v * 0.3); },
    pour: (at, v, long = 2.5) => {
      const b = band(p => 700 + 700 * p, 1.6), c = band(() => 3200, 0.8);
      put(at, long, v * 0.4, 0, 0.25, (s, p) => (b(p) * (0.75 + 0.25 * sin(s * 9 + sin(s * 2.3))) + c(p) * 0.3) * Math.min(1, s * 8, (1 - p) * 12));
      for (let s = 0.1; s < long - 0.1; s += 0.09 + 0.07 * Math.abs(noise())) pip(at + s, 380 + 500 * (s / long) + 160 * noise(), 0.07, v * 0.13, noise() * 0.4, 0.3);
    },
    wave: (at, v, long = 4) => { const b = band(p => 350 + 1500 * swell(p), 0.7), c = band(() => 4300, 0.7); put(at, long, v * 0.5, 0, 0.3, (s, p) => b(p) * swell(p) ** 1.5 + c(p) * 0.35 * swell((p - 0.35) / 0.65) ** 2); },
    bubbles: (at, v, long = 1.5) => { for (let s = 0; s < long; s += 0.05 + 0.08 * Math.abs(noise())) { const hz = 400 + 700 * Math.abs(noise()); pip(at + s, p => hz * (1 + 0.6 * p), 0.06, v * 0.22, noise() * 0.6, 0.4); } },
    applause: (at, v, long = 2.5) => { for (let i = 0; i < long * 90; i++) { const s = long * Math.abs(noise()), b = band(() => 1300 + 600 * noise(), 1.5); put(at + s, 0.03, v * 0.3 * swell(s / long) ** 0.4, noise() * 0.7, 0.3, (x, p) => b(p) * (1 - p) ** 2); } },
  };

  // Four bars that come round: roots and thirds as semitones above a key.
  const MUSIC = {
    upbeat: { bpm: 118, key: 48, chords: [[0, 4, 7], [7, 11, 14], [9, 12, 16], [5, 9, 12]], drums: 1, pluck: [0, 2, 3, 5, 6], pad: 0.5 },
    calm: { bpm: 76, key: 45, chords: [[0, 4, 7, 11], [5, 9, 12, 16], [9, 12, 16, 19], [7, 11, 14]], drums: 0, pluck: [0, 3, 5], pad: 1 },
    elegant: { bpm: 88, key: 46, chords: [[0, 3, 7, 10], [8, 12, 15], [3, 7, 10, 14], [10, 14, 17]], drums: 0.35, pluck: [0, 3, 6], pad: 0.9 },
    fresh: { bpm: 104, key: 50, chords: [[0, 4, 7], [5, 9, 12], [2, 5, 9], [7, 11, 14]], drums: 0.6, pluck: [0, 1, 3, 4, 6], pad: 0.5 },
    epic: { bpm: 92, key: 43, chords: [[0, 3, 7], [8, 12, 15], [3, 7, 10], [10, 14, 17]], drums: 1, pluck: [0, 4], pad: 1.2 },
  };
  const music = (m, v) => {
    const beat = 60 / m.bpm, hz = n => 440 * 2 ** ((n - 69) / 12);
    for (let bar = 0; bar * 4 * beat < seconds; bar++) {
      const at = bar * 4 * beat, chord = m.chords[bar % 4];
      chord.forEach((n, i) => {
        const f = hz(m.key + 12 + n);
        put(at, 4 * beat + 0.3, v * 0.055 * m.pad, i % 2 ? 0.4 : -0.4, 0.5, (s, p) => (sin(f * s) + sin(f * 1.004 * s) + 0.35 * sin(f * 2.002 * s)) * Math.min(1, s * 3, (1 - p) * 8));
      });
      const low = hz(m.key - 12 + chord[0]);
      for (const b of m.drums > 0.5 ? [0, 1.5, 2, 3.5] : [0, 2]) put(at + b * beat, beat * 1.2, v * 0.24, 0, 0, (s, p) => (sin(low * s) + 0.3 * sin(low * 2 * s)) * Math.min(1, s * 80) * (1 - p) ** 1.5);
      for (const e of m.pluck) {
        const f = hz(m.key + 24 + chord[(e + bar) % chord.length]);
        put(at + (e * beat) / 2, 0.7, v * 0.1, e % 2 ? 0.35 : -0.35, 0.6, s => (sin(f * s) + 0.4 * sin(2 * f * s) + 0.15 * sin(3 * f * s)) * Math.min(1, s * 300) * Math.exp(-s * 6));
      }
      if (m.drums) for (let b = 0; b < 4; b++) {
        if (b % 2 === 0 || m.drums === 1) { let ph = 0; put(at + b * beat, 0.3, v * 0.42 * m.drums, 0, 0, s => { ph += (48 + 90 * Math.exp(-s * 38)) / RATE; return sin(ph) * Math.exp(-s * 12); }); }
        if (b % 2) { const c = band(() => 1900, 0.8); put(at + b * beat, 0.18, v * 0.2 * m.drums, 0, 0.3, (s, p) => c(p) * Math.exp(-s * 24)); }
        for (const h of [0, 0.5]) { const c = band(() => 6800, 0.9); put(at + (b + h) * beat, 0.05, v * 0.07 * m.drums, 0.2, 0.05, (s, p) => c(p) * (1 - p) ** 2); }
      }
    }
  };

  const loud = unit(spec.volume, 1), talk = Array.isArray(spec.voice) && spec.voice.length > 0;
  if (MUSIC[spec.music]) music(MUSIC[spec.music], loud * (talk ? 0.45 : 0.9));
  // the end of the music is its own, the effects over it keep their level
  const tail = Math.min(1.4, seconds / 3) * RATE;
  for (let i = 0; i < N; i++) { const g = Math.min(1, i / (0.05 * RATE), (N - i) / tail); L[i] *= g; R[i] *= g; wet[i] *= g; }
  for (const e of (Array.isArray(spec.effects) ? spec.effects : []).slice(0, 60)) {
    if (e && EFFECTS[e.name] && Number.isFinite(e.at)) EFFECTS[e.name](e.at, unit(e.volume, 1) * loud, Number.isFinite(e.long) ? Math.min(20, Math.max(0.2, e.long)) : undefined);
  }
  // a small room: four echoes that feed themselves
  [[1557, 0.74, 1], [1617, 0.72, -1], [1491, 0.75, 1], [1422, 0.73, -1]].forEach(([d, g, side]) => {
    const n = Math.round((d * RATE) / 44100), line = new Float32Array(n);
    for (let i = 0, k = 0; i < N; i++, k = (k + 1) % n) { const out = line[k]; line[k] = wet[i] + out * g; if (side > 0) L[i] += out * 0.22; else R[i] += out * 0.22; }
  });
  let peak = 0;
  for (let i = 0; i < N; i++) peak = Math.max(peak, Math.abs(L[i]), Math.abs(R[i]));
  if (!(peak >= 1e-4 && peak < 1e6)) return null;
  const gain = Math.min(1.6, 0.89 / peak), view = new DataView(new ArrayBuffer(44 + N * 4));
  const word = (at, s) => [...s].forEach((c, i) => view.setUint8(at + i, c.charCodeAt(0)));
  word(0, 'RIFF'); view.setUint32(4, 36 + N * 4, true); word(8, 'WAVEfmt '); view.setUint32(16, 16, true); view.setUint16(20, 1, true); view.setUint16(22, 2, true);
  view.setUint32(24, RATE, true); view.setUint32(28, RATE * 4, true); view.setUint16(32, 4, true); view.setUint16(34, 16, true); word(36, 'data'); view.setUint32(40, N * 4, true);
  for (let i = 0; i < N; i++) { view.setInt16(44 + i * 4, L[i] * gain * 32767, true); view.setInt16(46 + i * 4, R[i] * gain * 32767, true); }
  return new Uint8Array(view.buffer);
}
