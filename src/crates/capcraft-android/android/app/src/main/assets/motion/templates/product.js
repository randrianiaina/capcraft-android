// Produit : la photo en grand, ce qu'il a de bien, son prix.
const SOUND = { music: 'fresh', effects: [{ name: 'whoosh', at: 0.15 }, { name: 'whoosh', at: 3.2, volume: 0.7 }, { name: 'pop', at: 3.9 }, ...(DATA.price ? [{ name: 'cash', at: 6.75 }] : [{ name: 'sparkle', at: 6.6 }])] };
const INK = '#0d1321', ICE = '#e8f1f2', SUN = '#ffb703';
function draw(ctx, t, k) {
  const u = k.U, wide = k.W > k.H, n = Math.max(1, k.photos.length);
  k.bg([INK, '#1d2d50'], 70);
  k.glow(t, ['#219ebc', SUN], { alpha: 0.28 });
  k.scene(t, 0, 3.5, s => {
    k.photo(0, { fit: 'whole', zoom: 1.02 + s * 0.05, scale: k.tween(s, 0, 0.9, 1.15, 1) });
    k.shade({ side: 'bottom', alpha: 0.85 });
    k.text(DATA.name, { y: k.H * 0.74, size: 150 * u, font: 'display', reveal: k.tween(s, 0.3, 1.2) });
    k.rect({ y: k.H * 0.835, w: k.tween(s, 0.8, 1.5, 0, 220 * u), h: 10 * u, radius: 5 * u, color: SUN });
  }, { fadeIn: 0 });
  k.scene(t, 3.2, 6.7, s => {
    const card = { x: wide ? k.W * 0.3 : k.cx, y: wide ? k.cy : k.H * 0.38, w: wide ? k.W * 0.44 : k.W * 0.8, h: wide ? k.H * 0.74 : k.H * 0.5 };
    k.photo(1 % n, { fit: 'whole', ...card, radius: 44 * u, shadow: true, zoom: 1.05 + s * 0.05, panX: 0.2, scale: k.tween(s, 0, 0.7, 0.8, 1, 'back'), rotate: k.tween(s, 0, 0.8, -9, -2) });
    k.text(DATA.line || DATA.name, { x: wide ? k.W * 0.73 : k.cx, y: wide ? k.cy : k.H * 0.77, maxWidth: wide ? k.W * 0.42 : k.W * 0.84, size: 92 * u, color: ICE, reveal: k.tween(s, 0.5, 1.6) });
  });
  k.scene(t, 6.4, k.D, s => {
    k.particles('rays', s, { colors: ['rgba(255,183,3,.10)', 'rgba(255,255,255,0)'], y: k.H * 0.36 });
    k.photo((n - 1) % n, { fit: 'whole', y: k.H * 0.34, w: Math.min(k.W, k.H) * 0.62, h: Math.min(k.W, k.H) * (wide ? 0.5 : 0.62), radius: 60 * u, shadow: true, zoom: 1.04 + s * 0.02, scale: k.tween(s, 0, 0.7, 0.7, 1, 'back') });
    k.text(DATA.price || DATA.name, { y: k.H * 0.68, size: 160 * u, font: 'display', color: INK, box: SUN, boxRadius: 40 * u, reveal: k.tween(s, 0.3, 0.8), how: 'scale', by: 'line', rotate: -2, scale: 1 + 0.015 * Math.sin(s * 5) });
    if (DATA.contact) k.text(DATA.contact, { y: k.H * 0.86, size: 58 * u, color: ICE, reveal: k.tween(s, 0.9, 1.6) });
  }, { fadeOut: 0 });
}
