// Promo : l'annonce qui claque, l'ancien prix barré, le nouveau.
const SOUND = { music: 'upbeat', effects: [{ name: 'impact', at: 0.12 }, { name: 'whoosh', at: 2.5 }, { name: 'riser', at: 4.6 }, { name: 'impact', at: 5.8 }, { name: 'cash', at: 6.1 }, { name: 'pop', at: 7.4 }] };
const HOT = '#e5383b', DARK = '#161a1d', LEMON = '#ffe14d';
function draw(ctx, t, k) {
  const u = k.U, wide = k.W > k.H, has = k.photos.length > 0;
  k.bg([HOT, '#a4161a'], 60);
  k.particles('rays', t, { colors: ['rgba(255,255,255,.07)', 'rgba(255,255,255,0)'] });
  k.scene(t, 0, 2.8, s => {
    const beat = 1 + 0.03 * Math.max(0, Math.sin(s * 12.4));
    k.text('PROMO', { y: k.H * 0.42, size: 300 * u, font: 'display', color: LEMON, scale: k.tween(s, 0, 0.35, 2.4, 1, 'back') * beat, alpha: k.tween(s, 0, 0.15), rotate: -5, shadow: { color: 'rgba(0,0,0,.35)', y: 16 * u } });
    if (DATA.line) k.text(DATA.line, { y: k.H * 0.62, size: 78 * u, box: DARK, reveal: k.tween(s, 0.6, 1.2) });
  }, { fadeIn: 0 });
  k.scene(t, 2.5, 5.9, s => {
    if (has) k.photo(0, { fit: 'whole', y: k.H * 0.4, w: wide ? k.W * 0.5 : k.W * 0.84, h: k.H * 0.52, radius: 40 * u, border: '#fff', zoom: 1.03 + s * 0.04, shadow: true, scale: k.tween(s, 0, 0.6, 0.6, 1, 'back'), rotate: k.tween(s, 0, 0.7, 14, 3) });
    k.text(DATA.name, { y: k.H * (has ? 0.79 : 0.5), size: 120 * u, font: 'display', reveal: k.tween(s, 0.4, 1.1) });
  });
  k.scene(t, 5.6, k.D, s => {
    k.particles('confetti', s, { start: 0.2, y: k.H * 0.55, count: 90 });
    k.circle({ y: k.H * 0.46, r: 430 * u * k.tween(s, 0, 0.5, 0, 1, 'back'), color: LEMON });
    if (DATA.old) {
      const o = k.text(DATA.old, { y: k.H * 0.46 - 190 * u, size: 88 * u, color: DARK, maxWidth: 560 * u, reveal: k.tween(s, 0.2, 0.5) });
      k.line([[k.cx - o.width / 2 - 20 * u, k.H * 0.46 - 172 * u], [k.cx + o.width / 2 + 20 * u, k.H * 0.46 - 208 * u]], { color: HOT, width: 14 * u, progress: k.tween(s, 0.6, 0.9) });
    }
    k.text(DATA.price || DATA.name, { y: k.H * 0.46 + (DATA.old ? 30 * u : 0), size: 190 * u, font: 'display', color: HOT, maxWidth: 740 * u, reveal: k.tween(s, 0.25, 0.7), how: 'scale', by: 'line', scale: 1 + 0.02 * Math.sin(s * 6) });
    if (DATA.contact) k.text(DATA.contact, { y: k.H * 0.83, size: 66 * u, box: DARK, reveal: k.tween(s, 1.6, 2.1) });
  }, { fadeOut: 0 });
}
