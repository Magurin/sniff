// Generates Sniff brand assets: SVG sources, RGB PNG renders (no alpha), Android adaptive icon XML.
// Run outside the repo so node_modules stay out of git:
//   mkdir brandgen && cd brandgen && npm init -y && npm i @resvg/resvg-js opentype.js @fontsource/inter
//   cp <repo>/docs/brand/generate.mjs . && node generate.mjs <repo>/docs/brand
// Font: Inter (SIL Open Font License), converted to outlines so the SVGs need no font.
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import opentype from 'opentype.js';
import { Resvg } from '@resvg/resvg-js';
import zlib from 'node:zlib';

// Encode RGBA pixels (already composited on an opaque background) as an RGB PNG: no alpha channel.
function rgbPng(rgba, w, h) {
  const raw = Buffer.alloc((w * 3 + 1) * h);
  for (let y = 0; y < h; y++) {
    raw[y * (w * 3 + 1)] = 0;
    for (let x = 0; x < w; x++) {
      const i = (y * w + x) * 4, o = y * (w * 3 + 1) + 1 + x * 3;
      if (rgba[i + 3] !== 255) throw new Error('non-opaque pixel at ' + x + ',' + y);
      raw[o] = rgba[i]; raw[o + 1] = rgba[i + 1]; raw[o + 2] = rgba[i + 2];
    }
  }
  const chunk = (type, data) => {
    const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
    const td = Buffer.concat([Buffer.from(type), data]);
    const crc = Buffer.alloc(4); crc.writeUInt32BE(zlib.crc32(td) >>> 0);
    return Buffer.concat([len, td, crc]);
  };
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 2; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0)),
  ]);
}

const require = createRequire(import.meta.url);
const out = process.argv[2];
if (!out) throw new Error('pass output dir');
fs.mkdirSync(path.join(out, 'android'), { recursive: true });

const fontDir = path.dirname(require.resolve('@fontsource/inter/package.json')) + '/files/';
const loadFont = (w) => {
  const buf = fs.readFileSync(fontDir + `inter-latin-${w}-normal.woff`);
  return opentype.parse(buf.buffer.slice(buf.byteOffset, buf.byteOffset + buf.byteLength));
};
const bold = loadFont(800);
const regular = loadFont(400);
const semibold = loadFont(700);

const C = {
  bg0: '#0B0F14', bg1: '#12222B', accent: '#35E0A1', accentDim: '#1E8F68',
  text: '#E8EEF3', muted: '#93A1B0', danger: '#FF5A5F', caution: '#FFB020',
};

// Text -> path data (outlines, so the SVG needs no font).
// Manual layout (no GSUB shaping; opentype.js chokes on Inter's ccmp lookups).
function layout(font, str, size, letterSpacing = 0) {
  const scale = size / font.unitsPerEm;
  const glyphs = [...str].map((ch) => font.charToGlyph(ch));
  const pos = []; let x = 0;
  glyphs.forEach((g, i) => {
    pos.push(x);
    x += g.advanceWidth * scale + letterSpacing * size;
    if (i < glyphs.length - 1) {
      let k = 0; try { k = font.getKerningValue(g, glyphs[i + 1]); } catch { k = 0; }
      x += k * scale;
    }
  });
  return { glyphs, pos, width: x - letterSpacing * size };
}
function textPath(font, str, x, y, size, opts = {}) {
  const { glyphs, pos } = layout(font, str, size, opts.letterSpacing || 0);
  return glyphs.map((g, i) => g.getPath(x + pos[i], y, size).toPathData(2)).join(' ');
}
function textWidth(font, str, size, ls = 0) { return layout(font, str, size, ls).width; }

// Mark geometry in a 512 box: lens + scent waves + handle.
// Lens center (228,228) r 118; handle to (398,398).
function mark({ ring = C.accent, wave1 = C.accent, wave2 = C.text } = {}) {
  return `
    <circle cx="228" cy="228" r="118" fill="none" stroke="${ring}" stroke-width="36"/>
    <path d="M318 318 L398 398" fill="none" stroke="${ring}" stroke-width="46" stroke-linecap="round"/>
    <path d="M156 192 q18 -18 36 0 t36 0 t36 0 t36 0" fill="none" stroke="${wave2}" stroke-opacity="0.55" stroke-width="16" stroke-linecap="round"/>
    <path d="M156 228 q18 -18 36 0 t36 0 t36 0 t36 0" fill="none" stroke="${wave1}" stroke-width="18" stroke-linecap="round"/>
    <path d="M156 264 q18 -18 36 0 t36 0 t36 0 t36 0" fill="none" stroke="${wave2}" stroke-opacity="0.55" stroke-width="16" stroke-linecap="round"/>`;
}
const bgGradient = (id, x2, y2) => `
    <linearGradient id="${id}" x1="0" y1="0" x2="${x2}" y2="${y2}" gradientUnits="userSpaceOnUse">
      <stop offset="0" stop-color="${C.bg1}"/>
      <stop offset="1" stop-color="${C.bg0}"/>
    </linearGradient>`;

// ---------- Icon 512 ----------
const iconSvg = `<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512">
  <title>Sniff</title>
  <defs>${bgGradient('bg', 512, 512)}
  </defs>
  <rect width="512" height="512" fill="url(#bg)"/>
  <g transform="translate(256 256) scale(0.86) translate(-255 -255)">${mark()}
  </g>
</svg>
`;

// ---------- Banner 1200x600 ----------
const W = 1200, H = 600;
const wordSize = 156;
const wordX = 520, wordY = 300;
const word = textPath(bold, 'Sniff', wordX, wordY, wordSize, { letterSpacing: -0.02 });
const tag1 = 'Check any Solana token address';
const tag2 = 'the moment it hits your phone.';
const tagSize = 38;
const tagA = textPath(regular, tag1, wordX + 6, 372, tagSize);
const tagB = textPath(regular, tag2, wordX + 6, 420, tagSize);

const chips = [
  { label: 'DANGER', color: C.danger },
  { label: 'CAUTION', color: C.caution },
  { label: 'NO RED FLAGS', color: C.accent },
];
let cx = wordX + 6;
const chipY = 470, chipH = 44, chipSize = 18, chipPad = 20;
let chipSvg = '';
for (const c of chips) {
  const w = textWidth(semibold, c.label, chipSize, 0.04) + chipPad * 2 + 18;
  chipSvg += `
  <rect x="${cx}" y="${chipY}" width="${w.toFixed(1)}" height="${chipH}" rx="22" fill="${c.color}" fill-opacity="0.16"/>
  <circle cx="${cx + chipPad + 4}" cy="${chipY + chipH / 2}" r="5" fill="${c.color}"/>
  <path d="${textPath(semibold, c.label, cx + chipPad + 18, chipY + chipH / 2 + chipSize * 0.36, chipSize, { letterSpacing: 0.04 })}" fill="${c.color}"/>`;
  cx += w + 12;
}

const bannerSvg = `<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">
  <title>Sniff</title>
  <defs>${bgGradient('bg', W, H)}
    <radialGradient id="glow" cx="270" cy="300" r="300" gradientUnits="userSpaceOnUse">
      <stop offset="0" stop-color="${C.accent}" stop-opacity="0.14"/>
      <stop offset="1" stop-color="${C.accent}" stop-opacity="0"/>
    </radialGradient>
  </defs>
  <rect width="${W}" height="${H}" fill="url(#bg)"/>
  <rect width="${W}" height="${H}" fill="url(#glow)"/>
  <g transform="translate(270 300) scale(0.9) translate(-255 -255)">${mark()}
  </g>
  <path d="${word}" fill="${C.text}"/>
  <path d="${tagA}" fill="${C.muted}"/>
  <path d="${tagB}" fill="${C.muted}"/>${chipSvg}
</svg>
`;

// ---------- Android adaptive icon (VectorDrawable, 108dp) ----------
// Safe zone is the central 66dp circle. Map the 512 mark into ~56dp centered.
const s = 32.5 / 235; // farthest point (handle tip incl. round cap) is ~235 units from center; keep it inside the 66dp safe circle
const tx = 54 - 255 * s, ty = 54 - 255 * s;
const vdPath = (d, color, width, alpha = 1) =>
  `        <path\n            android:pathData="${d}"\n            android:strokeColor="${color}"\n            android:strokeAlpha="${alpha}"\n            android:strokeWidth="${width}"\n            android:strokeLineCap="round"\n            android:fillColor="#00000000" />`;
const ringD = 'M228,110 A118,118 0 1,1 227.99,110 Z';
const waves = (y) => `M156,${y} q18,-18 36,0 t36,0 t36,0 t36,0`;
const fgParts = (ring, w1, w2, a2) => [
  vdPath(ringD, ring, 36),
  vdPath('M318,318 L398,398', ring, 46),
  vdPath(waves(192), w2, 16, a2),
  vdPath(waves(228), w1, 18),
  vdPath(waves(264), w2, 16, a2),
].join('\n');
const vd = (body) => `<?xml version="1.0" encoding="utf-8"?>
<!-- Sniff launcher icon layer. Generated from docs/brand/icon.svg geometry. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
${body}
</vector>
`;
const fgXml = vd(`    <group
        android:translateX="${tx.toFixed(3)}"
        android:translateY="${ty.toFixed(3)}"
        android:scaleX="${s.toFixed(5)}"
        android:scaleY="${s.toFixed(5)}">
${fgParts(C.accent, C.accent, C.text, 0.55)}
    </group>`);
const monoXml = vd(`    <group
        android:translateX="${tx.toFixed(3)}"
        android:translateY="${ty.toFixed(3)}"
        android:scaleX="${s.toFixed(5)}"
        android:scaleY="${s.toFixed(5)}">
${fgParts('#FFFFFFFF', '#FFFFFFFF', '#FFFFFFFF', 0.6)}
    </group>`);
const bgXml = `<?xml version="1.0" encoding="utf-8"?>
<!-- Sniff launcher icon background. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:type="linear"
                android:startX="0"
                android:startY="0"
                android:endX="108"
                android:endY="108">
                <item android:offset="0" android:color="${C.bg1}" />
                <item android:offset="1" android:color="${C.bg0}" />
            </gradient>
        </aapt:attr>
    </path>
</vector>
`;
const adaptiveXml = `<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
`;
// SVG previews of the adaptive layers (same geometry) for review.
const fgSvg = `<svg xmlns="http://www.w3.org/2000/svg" width="432" height="432" viewBox="0 0 108 108">
  <title>Sniff adaptive icon foreground (108dp, safe zone 66dp)</title>
  <g transform="translate(${tx.toFixed(3)} ${ty.toFixed(3)}) scale(${s.toFixed(5)})">${mark()}
  </g>
</svg>
`;
const bgSvg = `<svg xmlns="http://www.w3.org/2000/svg" width="432" height="432" viewBox="0 0 108 108">
  <title>Sniff adaptive icon background</title>
  <defs>${bgGradient('bg', 108, 108)}
  </defs>
  <rect width="108" height="108" fill="url(#bg)"/>
</svg>
`;

const write = (rel, data) => fs.writeFileSync(path.join(out, rel), data);
write('icon.svg', iconSvg);
write('banner.svg', bannerSvg);
write('android/ic_launcher_foreground.xml', fgXml);
write('android/ic_launcher_background.xml', bgXml);
write('android/ic_launcher_monochrome.xml', monoXml);
write('android/ic_launcher.xml', adaptiveXml);
write('android/ic_launcher_foreground.svg', fgSvg);
write('android/ic_launcher_background.svg', bgSvg);

const render = (svg, w, file) => {
  const img = new Resvg(svg, { fitTo: { mode: 'width', value: w }, background: C.bg0 }).render();
  const png = rgbPng(img.pixels, img.width, img.height);
  write(file, png);
};
render(iconSvg, 512, 'icon-512.png');
render(bannerSvg, 1200, 'banner-1200x600.png');

// Preview of the adaptive icon as a launcher would mask it (circle), for review only.
const preview = `<svg xmlns="http://www.w3.org/2000/svg" width="432" height="432" viewBox="0 0 108 108">
  <defs>${bgGradient('bg', 108, 108)}<clipPath id="c"><circle cx="54" cy="54" r="54"/></clipPath></defs>
  <rect width="108" height="108" fill="#ffffff"/>
  <g clip-path="url(#c)"><rect width="108" height="108" fill="url(#bg)"/>
  <g transform="translate(${tx.toFixed(3)} ${ty.toFixed(3)}) scale(${s.toFixed(5)})">${mark()}</g></g>
  <circle cx="54" cy="54" r="33" fill="none" stroke="#ff00ff" stroke-width="0.4" stroke-dasharray="1 1"/>
</svg>`;
fs.writeFileSync(path.join(process.cwd(), 'adaptive-preview.png'),
  new Resvg(preview, { fitTo: { mode: 'width', value: 432 } }).render().asPng());
console.log('ok');
