// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 the CapCraft contributors

// What an animation is drawn with: the canvas's own 2D context, and `k`,
// the things a promo is made of that are long to write by hand - eased
// numbers, framed photos, revealed text, backgrounds, particles. Every
// frame is drawn from its time alone, so the same script is the same film.
'use strict';

function makeKit(ctx, W, H, D, photos) {
  const U = Math.min(W, H) / 1080;
  const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, Number.isFinite(v) ? v : a));
  const lerp = (a, b, p) => a + (b - a) * p;
  const ease = {
    linear: p => p,
    in: p => p * p * p,
    out: p => 1 - Math.pow(1 - p, 3),
    inOut: p => (p < 0.5 ? 4 * p * p * p : 1 - Math.pow(-2 * p + 2, 3) / 2),
    expo: p => (p >= 1 ? 1 : 1 - Math.pow(2, -10 * p)),
    back: p => 1 + 2.2 * Math.pow(p - 1, 3) + 1.2 * Math.pow(p - 1, 2),
    elastic: p => (p <= 0 ? 0 : p >= 1 ? 1 : Math.pow(2, -10 * p) * Math.sin(((p * 10 - 0.75) * 2 * Math.PI) / 3) + 1),
    bounce: p => {
      const n = 7.5625, d = 2.75;
      if (p < 1 / d) return n * p * p;
      if (p < 2 / d) return n * (p -= 1.5 / d) * p + 0.75;
      if (p < 2.5 / d) return n * (p -= 2.25 / d) * p + 0.9375;
      return n * (p -= 2.625 / d) * p + 0.984375;
    },
  };
  const eased = (name, p) => (typeof name === 'function' ? name : ease[name] || ease.out)(clamp(p));

  /** `from` at `start`, `to` at `end`, eased between and held outside. */
  const tween = (t, start, end, from = 0, to = 1, how = 'out') =>
    lerp(from, to, eased(how, end > start ? (t - start) / (end - start) : t >= end ? 1 : 0));

  /** 0 before `start` and after `end`, 1 in between, eased in and out. */
  const during = (t, start, end, fadeIn = 0.4, fadeOut = 0.4) =>
    (end <= start ? 0 : Math.min(
      fadeIn > 0 ? eased('out', (t - start) / fadeIn) : t >= start ? 1 : 0,
      fadeOut > 0 ? eased('out', (end - t) / fadeOut) : t < end ? 1 : 0));

  /** A number from 0 to 1 that is always the same for the same seed. */
  const rand = seed => {
    let x = Math.imul(Math.floor(seed * 1000) ^ 0x9e3779b9, 0x85ebca6b);
    x = Math.imul(x ^ (x >>> 13), 0xc2b2ae35);
    return ((x ^ (x >>> 16)) >>> 0) / 4294967296;
  };

  const gradient = (colors, angle, x, y, w, h) => {
    if (!Array.isArray(colors)) return colors;
    if (colors.length < 2) return colors[0] || '#000';
    const a = (angle * Math.PI) / 180, cx = x + w / 2, cy = y + h / 2;
    const r = (Math.abs(w * Math.cos(a)) + Math.abs(h * Math.sin(a))) / 2;
    const g = ctx.createLinearGradient(cx - Math.cos(a) * r, cy - Math.sin(a) * r, cx + Math.cos(a) * r, cy + Math.sin(a) * r);
    colors.forEach((c, i) => g.addColorStop(i / (colors.length - 1), c));
    return g;
  };

  /** The whole frame painted: a colour, or a list of them as a gradient. */
  const bg = (colors, angle = 90) => {
    ctx.save();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.globalAlpha = 1;
    ctx.fillStyle = gradient(colors, angle, 0, 0, W, H);
    ctx.fillRect(0, 0, W, H);
    ctx.restore();
  };

  /** Slow, soft blobs of colour over the frame. */
  const glow = (t, colors, { speed = 0.25, size = 0.7, alpha = 0.55 } = {}) => {
    ctx.save();
    colors.forEach((c, i) => {
      const x = W * (0.5 + 0.42 * Math.sin(t * speed * (1 + i * 0.3) + i * 2.1));
      const y = H * (0.5 + 0.42 * Math.cos(t * speed * (0.8 + i * 0.25) + i * 1.3));
      const r = Math.max(W, H) * size * 0.6;
      const g = ctx.createRadialGradient(x, y, 0, x, y, r);
      g.addColorStop(0, c);
      g.addColorStop(1, 'rgba(0,0,0,0)');
      ctx.globalAlpha = alpha;
      ctx.globalCompositeOperation = 'lighter';
      ctx.fillStyle = g;
      ctx.fillRect(0, 0, W, H);
    });
    ctx.restore();
  };

  /** Runs `body` moved, turned, sized and faded about (x, y), its own 0, 0. */
  const at = (o, body) => {
    const { x = 0, y = 0, scale = 1, scaleX = 1, scaleY = 1, rotate = 0, alpha = 1, blur = 0, blend } = o;
    if (alpha <= 0.001 || scale === 0) return;
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate((rotate * Math.PI) / 180);
    ctx.scale(scale * scaleX, scale * scaleY);
    ctx.globalAlpha *= clamp(alpha);
    if (blend) ctx.globalCompositeOperation = blend;
    if (blur > 0.2) ctx.filter = `blur(${blur}px)`;
    body();
    ctx.restore();
  };

  const shadowed = shadow => {
    if (!shadow) return;
    const s = shadow === true ? {} : shadow;
    ctx.shadowColor = s.color || 'rgba(0,0,0,0.45)';
    ctx.shadowBlur = s.blur ?? 40 * U;
    ctx.shadowOffsetX = s.x ?? 0;
    ctx.shadowOffsetY = s.y ?? 14 * U;
  };

  /** A rectangle about its centre, its corners rounded. */
  const rect = (o = {}) => {
    const { w = W, h = H, radius = 0, color = '#fff', angle = 90, stroke, lineWidth = 4 * U, shadow } = o;
    at({ x: W / 2, y: H / 2, ...o }, () => {
      ctx.beginPath();
      ctx.roundRect(-w / 2, -h / 2, w, h, Math.max(0, Math.min(radius, Math.abs(w) / 2, Math.abs(h) / 2)));
      shadowed(shadow);
      if (color && color !== 'none') { ctx.fillStyle = gradient(color, angle, -w / 2, -h / 2, w, h); ctx.fill(); }
      if (stroke) { ctx.shadowColor = 'transparent'; ctx.strokeStyle = stroke; ctx.lineWidth = lineWidth; ctx.stroke(); }
    });
  };

  const circle = (o = {}) => {
    const { r = 100 * U, color = '#fff', angle = 90, stroke, lineWidth = 6 * U, from = 0, to = 1, shadow } = o;
    at({ x: W / 2, y: H / 2, ...o }, () => {
      ctx.beginPath();
      ctx.arc(0, 0, Math.max(0, r), from * 2 * Math.PI - Math.PI / 2, to * 2 * Math.PI - Math.PI / 2);
      shadowed(shadow);
      if (stroke) { ctx.lineCap = 'round'; ctx.strokeStyle = stroke; ctx.lineWidth = lineWidth; ctx.stroke(); }
      else { ctx.fillStyle = gradient(color, angle, -r, -r, 2 * r, 2 * r); ctx.fill(); }
    });
  };

  /** A star or, with `inner` 1, a regular polygon. */
  const star = (o = {}) => {
    const { r = 100 * U, points = 5, inner = 0.45, color = '#ffd60a', shadow } = o;
    at({ x: W / 2, y: H / 2, ...o }, () => {
      const n = inner >= 1 ? points : points * 2;
      ctx.beginPath();
      for (let i = 0; i < n; i++) {
        const q = inner >= 1 || i % 2 === 0 ? r : r * inner, a = (i / n) * 2 * Math.PI - Math.PI / 2;
        ctx.lineTo(Math.cos(a) * q, Math.sin(a) * q);
      }
      ctx.closePath();
      shadowed(shadow);
      ctx.fillStyle = gradient(color, 90, -r, -r, 2 * r, 2 * r);
      ctx.fill();
    });
  };

  /** A line through points, drawn up to `progress` of its length. */
  const line = (points, { color = '#fff', width = 6 * U, progress = 1, alpha = 1, closed = false } = {}) => {
    const p = closed ? [...points, points[0]] : points;
    let total = 0;
    for (let i = 1; i < p.length; i++) total += Math.hypot(p[i][0] - p[i - 1][0], p[i][1] - p[i - 1][1]);
    if (!total || progress <= 0 || alpha <= 0) return;
    ctx.save();
    ctx.globalAlpha *= clamp(alpha);
    ctx.strokeStyle = color; ctx.lineWidth = width; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
    ctx.setLineDash([total * clamp(progress), total * 2]);
    ctx.beginPath();
    p.forEach(([x, y], i) => (i ? ctx.lineTo(x, y) : ctx.moveTo(x, y)));
    ctx.stroke();
    ctx.restore();
  };

  const pictureOf = which => photos[typeof which === 'number' ? ((which % photos.length) + photos.length) % photos.length : photos.findIndex(p => p.name === which)];

  /**
   * One of the user's photos in a box about (x, y). It covers the box, or
   * is shown whole with fit "contain", or fit "whole", which covers too
   * unless that would cut a lot of it: then it is whole over itself, blurred; `zoom` and `panX`, `panY` (-1 to 1)
   * move it inside the box, and `reveal` 0 to 1 wipes it in from a side.
   */
  const hazes = new Map();
  /** A photo out of focus and darker, small: it is only ever a backdrop. */
  const haze = p => {
    if (!hazes.has(p)) {
      const c = sheet(Math.max(8, Math.round(256 * Math.min(1, p.width / p.height))), Math.max(8, Math.round(256 * Math.min(1, p.height / p.width)))), g = c.getContext('2d');
      g.filter = 'blur(9px) brightness(.62)';
      g.drawImage(p.image, -14, -14, c.width + 28, c.height + 28);
      hazes.set(p, c);
    }
    return hazes.get(p);
  };
  const photo = (which, o = {}) => {
    const p = pictureOf(which);
    const { w = W, h = H, fit = 'cover', zoom = 1, panX = 0, panY = 0, radius = 0, reveal = 1, side = 'left', shadow, border, borderWidth = 10 * U } = o;
    if (reveal <= 0) return;
    at({ x: W / 2, y: H / 2, ...o }, () => {
      const box = () => { ctx.beginPath(); ctx.roundRect(-w / 2, -h / 2, w, h, Math.max(0, Math.min(radius, w / 2, h / 2))); };
      const cut = clamp(reveal);
      if (cut < 1) {
        const [x, y, cw, ch] = side === 'right' ? [w / 2 - w * cut, -h / 2, w * cut, h] : side === 'top' ? [-w / 2, -h / 2, w, h * cut]
          : side === 'bottom' ? [-w / 2, h / 2 - h * cut, w, h * cut] : [-w / 2, -h / 2, w * cut, h];
        ctx.beginPath(); ctx.rect(x, y, cw, ch); ctx.clip();
      }
      if (shadow) { ctx.save(); shadowed(shadow); ctx.fillStyle = '#000'; box(); ctx.fill(); ctx.restore(); }
      ctx.save();
      box(); ctx.clip();
      if (p) {
        const across = w / p.width, down = h / p.height;
        const whole = fit === 'whole' && Math.min(across, down) / Math.max(across, down) < 0.62;
        if (whole) {
          const back = haze(p), much = Math.max(w / back.width, h / back.height);
          ctx.drawImage(back, -back.width * much / 2, -back.height * much / 2, back.width * much, back.height * much);
        }
        const size = (fit === 'contain' || whole ? Math.min : Math.max)(across, down) * Math.max(0.01, zoom);
        const pw = p.width * size, ph = p.height * size;
        const roomX = Math.max(0, pw - w) / 2, roomY = Math.max(0, ph - h) / 2;
        ctx.drawImage(p.image, -pw / 2 - clamp(panX, -1, 1) * roomX, -ph / 2 - clamp(panY, -1, 1) * roomY, pw, ph);
      } else {
        ctx.fillStyle = '#444'; ctx.fillRect(-w / 2, -h / 2, w, h);
      }
      ctx.restore();
      if (border) { box(); ctx.strokeStyle = border; ctx.lineWidth = borderWidth; ctx.stroke(); }
    });
  };

  // ── from one photo to the next ──

  /** Where a photo is worked on pixel by pixel: about a megapixel at most. */
  const WS = Math.min(1, Math.sqrt(1.1e6 / (W * H))), MW = Math.max(2, Math.round(W * WS)), MH = Math.max(2, Math.round(H * WS));
  const sheet = (w, h) => { const c = document.createElement('canvas'); c.width = w; c.height = h; return c; };
  const drawn = new Map();
  /** A photo covering the frame, as pixels. */
  const pixelsOf = i => {
    if (drawn.has(i)) return drawn.get(i);
    const p = pictureOf(i), c = sheet(MW, MH), g = c.getContext('2d', { willReadFrequently: true });
    const z = Math.max(MW / p.width, MH / p.height);
    g.imageSmoothingQuality = 'high';
    g.drawImage(p.image, (MW - p.width * z) / 2, (MH - p.height * z) / 2, p.width * z, p.height * z);
    const all = { canvas: c, data: g.getImageData(0, 0, MW, MH).data };
    drawn.set(i, all);
    if (drawn.size > 3) drawn.delete(drawn.keys().next().value);
    return all;
  };
  const blur = (a, w, h, times) => {
    const b = new Float32Array(a.length);
    for (let n = 0; n < times; n++) {
      for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) b[y * w + x] = (a[y * w + Math.max(0, x - 1)] + 2 * a[y * w + x] + a[y * w + Math.min(w - 1, x + 1)]) / 4;
      for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) a[y * w + x] = (b[Math.max(0, y - 1) * w + x] + 2 * b[y * w + x] + b[Math.min(h - 1, y + 1) * w + x]) / 4;
    }
    return a;
  };
  /** The detail of a photo at one size, its light evened out. */
  const grayOf = (i, w, h) => {
    const c = sheet(w, h), g = c.getContext('2d', { willReadFrequently: true });
    g.imageSmoothingQuality = 'high';
    g.drawImage(pixelsOf(i).canvas, 0, 0, w, h);
    const d = g.getImageData(0, 0, w, h).data, a = new Float32Array(w * h);
    for (let n = 0; n < a.length; n++) a[n] = 0.3 * d[4 * n] + 0.59 * d[4 * n + 1] + 0.11 * d[4 * n + 2];
    const low = blur(a.slice(), w, h, Math.max(6, Math.round(w / 4)));
    for (let n = 0; n < a.length; n++) a[n] = a[n] - 0.6 * low[n];
    return blur(a, w, h, 1);
  };
  const sample = (a, w, h, x, y) => {
    x = x < 0 ? 0 : x > w - 1.001 ? w - 1.001 : x; y = y < 0 ? 0 : y > h - 1.001 ? h - 1.001 : y;
    const ix = x | 0, iy = y | 0, fx = x - ix, fy = y - iy, n = iy * w + ix;
    return (a[n] * (1 - fx) + a[n + 1] * fx) * (1 - fy) + (a[n + w] * (1 - fx) + a[n + w + 1] * fx) * fy;
  };
  /** Where each point of one photo went in the other (Horn and Schunck, from coarse to fine). */
  const flowOf = (grays, back) => {
    let u, v, w = 0, h = 0;
    for (const level of grays) {
      const [a, b] = back ? [level.b, level.a] : [level.a, level.b], nw = level.w, nh = level.h;
      const nu = new Float32Array(nw * nh), nv = new Float32Array(nw * nh);
      if (u) for (let y = 0; y < nh; y++) for (let x = 0; x < nw; x++) {
        const sx = (x * (w - 1)) / (nw - 1), sy = (y * (h - 1)) / (nh - 1);
        nu[y * nw + x] = (sample(u, w, h, sx, sy) * nw) / w; nv[y * nw + x] = (sample(v, w, h, sx, sy) * nh) / h;
      }
      u = nu; v = nv; w = nw; h = nh;
      const ix = new Float32Array(w * h), iy = new Float32Array(w * h), it = new Float32Array(w * h);
      for (let warp = 0; warp < 5; warp++) {
        for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
          const n = y * w + x, tx = x + u[n], ty = y + v[n];
          ix[n] = (sample(b, w, h, tx + 1, ty) - sample(b, w, h, tx - 1, ty)) / 2;
          iy[n] = (sample(b, w, h, tx, ty + 1) - sample(b, w, h, tx, ty - 1)) / 2;
          it[n] = sample(b, w, h, tx, ty) - a[n];
        }
        const u0 = u.slice(), v0 = v.slice();
        for (let turn = 0; turn < 36; turn++) {
          // red and black in turn, each from its neighbours as they now are
          for (let odd = 0; odd < 2; odd++) for (let y = 0; y < h; y++) for (let x = (y + odd) & 1; x < w; x += 2) {
            const n = y * w + x, l = x ? n - 1 : n, r = x < w - 1 ? n + 1 : n, t = y ? n - w : n, d = y < h - 1 ? n + w : n;
            const mu = (u[l] + u[r] + u[t] + u[d]) / 4, mv = (v[l] + v[r] + v[t] + v[d]) / 4;
            const e = (it[n] + ix[n] * (mu - u0[n]) + iy[n] * (mv - v0[n])) / (120 + ix[n] * ix[n] + iy[n] * iy[n]);
            u[n] = mu - ix[n] * e; v[n] = mv - iy[n] * e;
          }
        }
      }
    }
    return { u: blur(u, w, h, 2), v: blur(v, w, h, 2), w, h };
  };
  const ways = new Map();
  /** The way from photo i to photo j and back, and how far it is to be trusted. */
  const wayOf = (i, j) => {
    const key = `${i}>${j}`;
    if (ways.has(key)) return ways.get(key);
    const short = Math.min(W, H), grays = [20, 40, 80, 144].map(n => {
      const w = Math.max(8, Math.round((W / short) * n)), h = Math.max(8, Math.round((H / short) * n));
      return { w, h, a: grayOf(i, w, h), b: grayOf(j, w, h) };
    });
    const last = grays[grays.length - 1];
    const trust = (f, a, b) => {
      let before = 1, after = 1, wild = 0;
      for (let y = 0; y < f.h; y++) for (let x = 0; x < f.w; x++) {
        const n = y * f.w + x;
        before += Math.abs(a[n] - b[n]);
        after += Math.abs(a[n] - sample(b, f.w, f.h, x + f.u[n], y + f.v[n]));
        if (Math.hypot(f.u[n], f.v[n]) > 0.3 * Math.min(f.w, f.h)) wild++;
      }
      // photos with nothing in common are dissolved, not pulled about
      return clamp((1 - after / before - 0.12) / 0.2) * (wild > 0.1 * f.u.length ? 0 : 1);
    };
    const go = flowOf(grays, false), back = flowOf(grays, true);
    const sure = Math.min(trust(go, last.a, last.b), trust(back, last.b, last.a));
    const wide = f => {
      const ku = (sure * MW) / f.w, kv = (sure * MH) / f.h, u = new Float32Array(MW * MH), v = new Float32Array(MW * MH);
      for (let y = 0; y < MH; y++) for (let x = 0; x < MW; x++) {
        const sx = (x * (f.w - 1)) / (MW - 1), sy = (y * (f.h - 1)) / (MH - 1), n = y * MW + x;
        u[n] = sample(f.u, f.w, f.h, sx, sy) * ku; v[n] = sample(f.v, f.w, f.h, sx, sy) * kv;
      }
      return { u, v };
    };
    const way = { sure, go: sure ? wide(go) : null, back: sure ? wide(back) : null };
    ways.clear(); // one at a time: they are large, and are gone through in order
    ways.set(key, way);
    return way;
  };
  let mixed = null;
  /**
   * The frame filled by photo i turning into photo j, `p` from 0 to 1: what
   * is in both moves from where it was to where it is, the rest dissolves.
   */
  const morph = (i, j, p, o = {}) => {
    const q = clamp(p);
    if (!photos.length || q <= 0 || q >= 1 || pictureOf(i) === pictureOf(j)) return photo(q >= 1 ? j : i, o);
    const way = wayOf(i, j), m = ease.inOut(q) * 0.5 + q * 0.5;
    if (!way.sure) { photo(i, o); photo(j, { ...o, alpha: (o.alpha ?? 1) * m }); return; }
    if (!mixed) { const c = sheet(MW, MH); mixed = { c, g: c.getContext('2d') }; mixed.out = mixed.g.createImageData(MW, MH); }
    const A = pixelsOf(i).data, B = pixelsOf(j).data, out = mixed.out.data, { go, back } = way;
    const share = Math.round(clamp((m - 0.15) / 0.7) * 256), keep = 256 - share;
    for (let y = 0, n = 0; y < MH; y++) for (let x = 0; x < MW; x++, n++) {
      let ax = x - m * go.u[n], ay = y - m * go.v[n], bx = x - (1 - m) * back.u[n], by = y - (1 - m) * back.v[n];
      ax = ax < 0 ? 0 : ax > MW - 1.01 ? MW - 1.01 : ax; ay = ay < 0 ? 0 : ay > MH - 1.01 ? MH - 1.01 : ay;
      bx = bx < 0 ? 0 : bx > MW - 1.01 ? MW - 1.01 : bx; by = by < 0 ? 0 : by > MH - 1.01 ? MH - 1.01 : by;
      const aX = ax | 0, aY = ay | 0, af = ax - aX, ag = ay - aY, a = (aY * MW + aX) * 4, a2 = a + MW * 4;
      const bX = bx | 0, bY = by | 0, bf = bx - bX, bg = by - bY, b = (bY * MW + bX) * 4, b2 = b + MW * 4;
      for (let c = 0; c < 3; c++) {
        const va = (A[a + c] * (1 - af) + A[a + 4 + c] * af) * (1 - ag) + (A[a2 + c] * (1 - af) + A[a2 + 4 + c] * af) * ag;
        const vb = (B[b + c] * (1 - bf) + B[b + 4 + c] * bf) * (1 - bg) + (B[b2 + c] * (1 - bf) + B[b2 + 4 + c] * bf) * bg;
        out[n * 4 + c] = (va * keep + vb * share) / 256;
      }
      out[n * 4 + 3] = 255;
    }
    mixed.g.putImageData(mixed.out, 0, 0);
    const zoom = Math.max(1, o.zoom ?? 1), pw = W * zoom, ph = H * zoom;
    at({ x: W / 2, y: H / 2, ...o }, () => {
      ctx.imageSmoothingQuality = 'high';
      ctx.drawImage(mixed.c, -pw / 2 - (clamp(o.panX ?? 0, -1, 1) * (pw - W)) / 2, -ph / 2 - (clamp(o.panY ?? 0, -1, 1) * (ph - H)) / 2, pw, ph);
    });
  };

  /** Photos that are the successive moments of one scene, as one shot under one slow camera move. */
  const shots = (t, o = {}) => {
    const { start = 0, end = D, move = 0.9, zoom = [1.02, 1.12] } = o;
    const list = o.photos ?? photos.map((_, i) => i);
    if (!list.length) return;
    const parts = list.map((_, i) => Math.max(0.05, o.share?.[i] ?? (i === list.length - 1 ? 1.5 : 1)));
    const whole = parts.reduce((a, b) => a + b, 0), long = end - start;
    const p = clamp((t - start) / long), cam = { zoom: lerp(zoom[0], zoom[1], p), panX: lerp(0, o.panX ?? 0, p), panY: lerp(0, o.panY ?? 0, p) };
    let cut = start;
    for (let i = 0; i < list.length - 1; i++) {
      const len = (parts[i] / whole) * long;
      cut += len;
      const half = Math.min(move, len, (parts[i + 1] / whole) * long) / 2;
      if (t < cut - half) return photo(list[i], cam);
      if (t < cut + half) return morph(list[i], list[i + 1], (t - cut + half) / (2 * half), cam);
    }
    photo(list[list.length - 1], cam);
  };

  const FONTS = {
    sans: '"Segoe UI", Inter, Roboto, "Helvetica Neue", Arial, "Liberation Sans", sans-serif',
    display: '"Arial Black", "Segoe UI Black", Impact, Roboto, "Liberation Sans", sans-serif',
    serif: 'Georgia, "Times New Roman", "Noto Serif", serif',
    hand: '"Segoe Print", "Comic Sans MS", "Dancing Script", cursive',
    mono: 'Consolas, "Roboto Mono", "Courier New", monospace',
  };

  /**
   * Words about (x, y), broken into lines that fit `maxWidth` and made
   * smaller until no word is wider than it. `reveal` 0 to 1 brings them in
   * by "up", "fade", "scale", "type" or "slide", by letter, word or line.
   */
  const text = (words, o = {}) => {
    const { maxWidth = W * 0.86, weight = 700, font = 'sans', italic = false, color = '#fff', align = 'center', lineHeight = 1.12, letter = 0,
      reveal = 1, by = 'word', how = 'up', stroke, strokeWidth = 8 * U, shadow, box, boxRadius = 18 * U, boxPad = 26 * U, upper = false, angle = 90 } = o;
    let size = o.size ?? 90 * U;
    let said = String(words ?? '');
    if (upper) said = said.toLocaleUpperCase();
    if (!said.trim() || reveal <= 0) return { width: 0, height: 0 };
    ctx.save();
    const set = () => {
      ctx.font = `${italic ? 'italic ' : ''}${weight} ${size}px ${FONTS[font] || `"${font}", ${FONTS.sans}`}`;
      if ('letterSpacing' in ctx) ctx.letterSpacing = `${letter}px`;
    };
    set();
    const widest = Math.max(...said.split(/\s+/).map(w => ctx.measureText(w).width));
    if (widest > maxWidth) { size *= maxWidth / widest; set(); }
    const lines = [];
    for (const part of said.split('\n')) {
      let now = '';
      for (const word of part.split(/\s+/).filter(Boolean)) {
        const next = now ? `${now} ${word}` : word;
        if (now && ctx.measureText(next).width > maxWidth) { lines.push(now); now = word; } else now = next;
      }
      lines.push(now);
    }
    const step = size * lineHeight, tall = step * lines.length;
    const widths = lines.map(l => ctx.measureText(l).width), wide = Math.max(...widths);
    at({ x: W / 2, y: H / 2, ...o }, () => {
      set();
      const left = i => (align === 'left' ? 0 : align === 'right' ? -widths[i] : -widths[i] / 2);
      if (box) {
        const bx = align === 'left' ? 0 : align === 'right' ? -wide : -wide / 2;
        ctx.save();
        ctx.globalAlpha *= clamp(reveal * 3);
        ctx.beginPath();
        ctx.roundRect(bx - boxPad, -tall / 2 - boxPad * 0.6, wide + 2 * boxPad, tall + 1.2 * boxPad, Math.min(boxRadius, tall / 2 + boxPad));
        ctx.fillStyle = gradient(box, angle, bx, -tall / 2, wide, tall);
        ctx.fill();
        ctx.restore();
      }
      const paint = gradient(color, angle, -wide / 2, -tall / 2, wide, tall);
      ctx.textBaseline = 'middle'; ctx.textAlign = 'left'; ctx.lineJoin = 'round';
      const pieces = [];
      lines.forEach((l, i) => {
        const y = -tall / 2 + step * (i + 0.5);
        const parts = by === 'letter' || how === 'type' ? Array.from(l) : by === 'line' ? [l] : l.split(/(?<=\s)/);
        let before = '';
        parts.forEach(s => { pieces.push({ s, x: left(i) + ctx.measureText(before).width, y }); before += s; });
      });
      const spread = pieces.length > 1 ? 0.65 : 0;
      pieces.forEach((c, i) => {
        const wait = (i / Math.max(1, pieces.length - 1)) * spread;
        const p = clamp((clamp(reveal) - wait) / (1 - spread));
        if (p <= 0 || !c.s.trim()) return;
        const e = how === 'scale' ? ease.back(p) : ease.out(p);
        ctx.save();
        if (how !== 'type') ctx.globalAlpha *= clamp(p * 1.6);
        const w = ctx.measureText(c.s.trimEnd()).width;
        const dy = how === 'up' ? (1 - e) * size * 0.7 : 0, dx = how === 'slide' ? (1 - e) * -size * 1.2 : 0;
        ctx.translate(c.x + w / 2 + dx, c.y + dy);
        if (how === 'scale') ctx.scale(Math.max(0.001, e), Math.max(0.001, e));
        shadowed(shadow);
        if (stroke) { ctx.strokeStyle = stroke; ctx.lineWidth = strokeWidth; ctx.strokeText(c.s, -w / 2, 0); ctx.shadowColor = 'transparent'; }
        // the gradient is laid over the whole text, not over each piece
        ctx.fillStyle = Array.isArray(color) ? gradient(color, angle, -wide / 2 - c.x - w / 2, -tall / 2 - c.y, wide, tall) : paint;
        ctx.fillText(c.s, -w / 2, 0);
        ctx.restore();
      });
    });
    ctx.restore();
    return { width: wide, height: tall };
  };

  /** A number counting from one value to another, written with `text`. */
  const count = (t, start, end, from, to, o = {}) =>
    text((o.before || '') + tween(t, start, end, from, to, 'out').toLocaleString(o.locale || 'fr-FR', { minimumFractionDigits: o.decimals || 0, maximumFractionDigits: o.decimals || 0 }) + (o.after || ''), o);

  /** "confetti", "dust", "snow", "sparks", "bubbles" or "rays" from `start`. */
  const particles = (kind, t, { start = 0, count = 60, colors = ['#ffd60a', '#ff375f', '#0a84ff', '#30d158', '#ffffff'], seed = 1, x = W / 2, y = H / 2, alpha = 1, size = 1 } = {}) => {
    const s = t - start;
    if (s < 0) return;
    ctx.save();
    ctx.globalAlpha *= clamp(alpha);
    if (kind === 'rays') {
      ctx.translate(x, y);
      ctx.rotate(s * 0.15);
      for (let i = 0; i < 14; i++) {
        ctx.rotate((2 * Math.PI) / 14);
        ctx.fillStyle = colors[i % colors.length];
        ctx.beginPath(); ctx.moveTo(0, 0); ctx.lineTo(Math.max(W, H) * 1.2, -Math.max(W, H) * 0.12); ctx.lineTo(Math.max(W, H) * 1.2, Math.max(W, H) * 0.12); ctx.fill();
      }
      ctx.restore();
      return;
    }
    const around = (v, n) => ((v % n) + n) % n;
    for (let i = 0; i < Math.min(count, 400); i++) {
      const a = rand(seed + i * 1.37), b = rand(seed + i * 2.71 + 9), c = rand(seed + i * 3.33 + 17), z = rand(seed + i * 5.1 + 31);
      ctx.save();
      ctx.fillStyle = colors[i % colors.length];
      if (kind === 'confetti') {
        const angle = -Math.PI / 2 + (a - 0.5) * 2.6, v = (0.6 + b * 0.9) * H * 0.95;
        const px = x + Math.cos(angle) * v * s * Math.exp(-s * 0.6), py = y + Math.sin(angle) * v * s * Math.exp(-s * 0.9) + 0.32 * H * s * s;
        ctx.translate(px, py); ctx.rotate(s * (4 + c * 8) + a * 6); ctx.scale(1, Math.cos(s * (5 + z * 6)));
        const w = (14 + z * 14) * U * size; ctx.fillRect(-w / 2, -w / 3, w, w * 0.66);
      } else if (kind === 'sparks') {
        const angle = a * 2 * Math.PI, d = (0.1 + b * 0.5) * Math.min(W, H) * ease.out(clamp(s / 0.9)), life = clamp(1 - s / (0.6 + c * 0.6));
        ctx.globalAlpha *= life; ctx.translate(x + Math.cos(angle) * d, y + Math.sin(angle) * d); ctx.rotate(angle);
        ctx.fillRect(0, -2 * U * size, (20 + z * 40) * U * size * life, 4 * U * size);
      } else {
        const r = (kind === 'bubbles' ? 10 + z * 40 : 2 + z * 6) * U * size, speed = (0.02 + b * 0.06) * H;
        const up = kind === 'snow' ? 1 : -1;
        const px = around(a * W + Math.sin(s * (0.4 + c) + i) * 40 * U, W + 2 * r) - r, py = around(c * H + up * speed * s, H + 2 * r) - r;
        ctx.globalAlpha *= kind === 'bubbles' ? 0.16 + z * 0.2 : 0.35 + 0.6 * Math.abs(Math.sin(s * (0.6 + b) + i));
        ctx.beginPath(); ctx.arc(px, py, r, 0, 2 * Math.PI); ctx.fill();
      }
      ctx.restore();
    }
    ctx.restore();
  };

  /** Darkens the edges, or a side of the frame so words over it read. */
  const shade = ({ side = 'edges', alpha = 0.6, color = '0,0,0' } = {}) => {
    ctx.save();
    ctx.globalAlpha *= clamp(alpha);
    let g;
    if (side === 'edges') g = ctx.createRadialGradient(W / 2, H / 2, Math.min(W, H) * 0.35, W / 2, H / 2, Math.hypot(W, H) / 2);
    else g = side === 'top' ? ctx.createLinearGradient(0, H * 0.55, 0, 0) : side === 'left' ? ctx.createLinearGradient(W * 0.6, 0, 0, 0)
      : side === 'right' ? ctx.createLinearGradient(W * 0.4, 0, W, 0) : ctx.createLinearGradient(0, H * 0.45, 0, H);
    g.addColorStop(0, `rgba(${color},0)`); g.addColorStop(1, `rgba(${color},1)`);
    ctx.fillStyle = side === 'all' ? `rgb(${color})` : g;
    ctx.fillRect(0, 0, W, H);
    ctx.restore();
  };

  /** Runs `body(local time, length)` while a scene is on, faded at its ends. */
  const scene = (t, start, end, body, { fadeIn = 0.35, fadeOut = 0.35 } = {}) => {
    const a = during(t, start, end, fadeIn, fadeOut);
    if (a <= 0) return;
    ctx.save();
    ctx.globalAlpha *= a;
    body(t - start, end - start);
    ctx.restore();
  };

  return { W, H, D, U, cx: W / 2, cy: H / 2, photos: photos.map(p => ({ name: p.name, width: p.width, height: p.height })), clamp, lerp, ease, tween, during, rand,
    bg, glow, at, rect, circle, star, line, photo, morph, shots, text, count, particles, shade, scene };
}
