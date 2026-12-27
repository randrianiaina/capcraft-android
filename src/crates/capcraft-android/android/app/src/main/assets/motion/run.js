// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 the CapCraft contributors

// Films an animation: every frame drawn in turn and handed to the app,
// which `film` stands for - film.job, film.frame(n, canvas), film.done(),
// film.failed(why), and film.sound(wav) and
// film.voice(json) when the script asks for them. The same on a computer and on a phone.
'use strict';

async function shoot(film) {
  let failed = false;
  const fail = why => { if (!failed) { failed = true; film.failed(String(why).slice(0, 800)); } };
  addEventListener('error', e => fail(`${e.message} (line ${e.lineno})`));
  addEventListener('unhandledrejection', e => fail(e.reason && e.reason.message ? e.reason.message : e.reason));
  try {
    const { width, height, fps, seconds, clear, pictures } = film.job;
    if (typeof draw !== 'function') throw new Error('the script defines no function draw(ctx, t, k)');
    const photos = [];
    for (const p of pictures) {
      const image = new Image();
      // Its load and not decode(), which a page that is not on a screen may never end.
      const opens = await new Promise(said => {
        image.onload = () => said(true);
        image.onerror = () => said(false);
        image.src = p.src;
      });
      if (!opens) throw new Error(`PHOTO ${p.name}`);
      photos.push({ name: p.name, image, width: image.naturalWidth, height: image.naturalHeight });
    }
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d', { alpha: true, willReadFrequently: true });
    const k = makeKit(ctx, width, height, seconds, photos);
    const frame = t => {
      ctx.reset ? ctx.reset() : (canvas.width = width);
      if (!clear) { ctx.fillStyle = '#000'; ctx.fillRect(0, 0, width, height); }
      // Whatever a script leaves saved is dropped by the next frame's reset.
      draw(ctx, t, k);
    };
    // A look before filming: a frame of one colour all along is a script
    // that ran and drew nothing.
    const small = document.createElement('canvas');
    small.width = small.height = 24;
    const look = small.getContext('2d', { willReadFrequently: true });
    let seen = false;
    for (const share of [0.15, 0.4, 0.6, 0.85]) {
      frame(seconds * share);
      look.clearRect(0, 0, 24, 24);
      look.drawImage(canvas, 0, 0, 24, 24);
      const d = look.getImageData(0, 0, 24, 24).data;
      for (let i = 4; i < d.length && !seen; i += 4) {
        if (Math.abs(d[i] - d[0]) + Math.abs(d[i + 1] - d[1]) + Math.abs(d[i + 2] - d[2]) + Math.abs(d[i + 3] - d[3]) > 24) seen = true;
      }
    }
    if (!seen) throw new Error('nothing is drawn: every frame is one flat colour');
    const frames = Math.max(1, Math.round(seconds * fps));
    for (let n = 0; n < frames && !failed; n++) {
      frame(n / fps);
      await film.frame(n, canvas);
    }
    // The sound last: the pictures say whether the script runs at all, and
    // one whose sound does not is worth showing silent.
    if (!failed && !clear && film.sound && typeof SOUND === 'object' && SOUND) {
      let wav = null;
      try { wav = makeSound(seconds, SOUND); } catch { wav = null; }
      if (wav) await film.sound(wav);
      const voice = (Array.isArray(SOUND.voice) ? SOUND.voice : [])
        .filter(v => v && typeof v.text === 'string' && v.text.trim() && Number.isFinite(v.at) && v.at >= 0 && v.at < seconds)
        .slice(0, 12).map(v => ({ at: v.at, text: v.text.trim().slice(0, 400) }));
      if (voice.length) await film.voice(JSON.stringify(voice));
    }
    if (!failed) film.done();
  } catch (e) {
    fail(e && e.stack ? `${e.message} ${(String(e.stack).match(/scene\.js[^)\s]*/) || [''])[0]}` : e);
  }
}
