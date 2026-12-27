// Ouverture : le rideau s'ouvre sur le lieu, le nom, où et quand.
const SOUND = { music: 'elegant', effects: [{ name: 'riser', at: 0.3 }, { name: 'whoosh', at: 1.6 }, { name: 'sparkle', at: 2.3 }, { name: 'applause', at: 6.7, long: 2.4, volume: 0.6 }, { name: 'ding', at: 6.5 }] };
const WINE = '#7b1e3a', GOLD = ['#f9e7a1', '#d4a017'], NIGHT = '#120a12';
function draw(ctx, t, k) {
  const u = k.U, n = Math.max(1, k.photos.length), open = k.tween(t, 1.5, 2.9, 0, 1, 'inOut');
  k.bg([NIGHT, '#2b1526'], 80);
  k.scene(t, 1.2, 6.6, s => {
    if (k.photos.length) { k.photo(0, { fit: 'whole', zoom: 1.02 + s * 0.03 }); k.shade({ side: 'bottom', alpha: 0.9 }); k.shade({ alpha: 0.4 }); }
    k.text(DATA.name, { y: k.H * 0.7, size: 150 * u, font: 'serif', color: GOLD, reveal: k.tween(s, 1.1, 2.1), shadow: true });
    if (DATA.line) k.text(DATA.line, { y: k.H * 0.83, size: 62 * u, reveal: k.tween(s, 1.9, 2.8) });
  }, { fadeIn: 0 });
  k.scene(t, 6.3, k.D, s => {
    if (k.photos.length > 1) { k.photo(1 % n, { fit: 'whole', zoom: 1.05 + s * 0.02, blur: 14 * u, scale: 1.05 }); k.shade({ side: 'all', alpha: 0.6 }); }
    k.glow(s, ['#d4a017', WINE], { alpha: 0.3 });
    k.particles('confetti', s, { start: 0.15, colors: ['#f9e7a1', '#d4a017', '#ffffff', WINE], y: k.H * 0.6 });
    k.text(DATA.name, { y: k.H * 0.36, size: 110 * u, font: 'serif', color: GOLD, reveal: k.tween(s, 0.2, 0.9) });
    k.rect({ y: k.H * 0.46, w: k.tween(s, 0.5, 1.1, 0, 420 * u), h: 5 * u, color: GOLD[1] });
    if (DATA.price) k.text(DATA.price, { y: k.H * 0.56, size: 96 * u, weight: 800, reveal: k.tween(s, 0.7, 1.3) });
    if (DATA.contact) k.text(DATA.contact, { y: k.H * 0.72, size: 60 * u, color: '#f3e9dc', reveal: k.tween(s, 1.2, 1.8) });
  }, { fadeOut: 0 });
  // le rideau
  if (open < 1) for (const side of [-1, 1]) {
    ctx.save();
    ctx.translate(side * open * k.W * 0.62, 0);
    const w = k.W / 2, x = side < 0 ? 0 : w, folds = 7;
    for (let i = 0; i < folds; i++) {
      const g = ctx.createLinearGradient(x + (i * w) / folds, 0, x + ((i + 1) * w) / folds, 0);
      g.addColorStop(0, '#4d0f22'); g.addColorStop(0.45, '#b3294f'); g.addColorStop(1, '#5c1229');
      ctx.fillStyle = g; ctx.fillRect(x + (i * w) / folds - 1, 0, w / folds + 2, k.H);
    }
    ctx.restore();
  }
  k.scene(t, 0.15, 1.9, s => k.text(DATA.words.opening, { y: k.H * 0.45, size: 130 * u, font: 'serif', color: GOLD, reveal: k.tween(s, 0, 0.7), shadow: true }), { fadeOut: 0.3 });
}
