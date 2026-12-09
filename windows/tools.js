'use strict';
/* 瞬流Pro 工具栏：Ztools 25 个工具的桌面版（原生 JS + Canvas；二维码解码用 jsqr，GBK 系字符集用 iconv-lite）。
 * 结构：① 纯逻辑（和安卓端 logic/ 同算法，Node 下可测）② 网络（Node https 直连，绕过 CORS）
 * ③ 浏览器 UI（#tools 页面）。加载顺序：qr.js → renderer.js → tools.js（用 renderer.js 的 toast / LS / $）。
 * 视频无损仅安卓端有：要 Android MediaExtractor/MediaMuxer，Electron 里没有对应能力、也没有 ffmpeg，
 * 已从工具栏彻底删掉，不留占位。
 */
(function (root) {
  const T = {};
  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
  const trunc = Math.trunc;
  const hex2 = n => clamp(n | 0, 0, 255).toString(16).padStart(2, '0').toUpperCase();
  const rgbHex = (r, g, b) => '#' + hex2(r) + hex2(g) + hex2(b);
  const lum01 = (r, g, b) => (0.299 * r + 0.587 * g + 0.114 * b) / 255;

  /* ── 隐藏图制作（幻影坦克）：逐行对齐 MirageTank.blend ──
   * gray=(int)(0.299R+0.587G+0.114B) 截断；iRed=(int)(gray表*f)；iRed2=gray里/2（整数除法）；
   * alpha=clamp(255-(iRed/2+128)+iRed2)；grayOut=alpha>0?(iRed2*255)/alpha:0。 */
  const MirageTank = {
    grayTrunc(argb) {
      const r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
      return clamp(trunc(0.299 * r + 0.587 * g + 0.114 * b), 0, 255);
    },
    blend(surface, hidden, factor = 1.0) {
      if (surface.length !== hidden.length) throw new Error('两张图尺寸必须一致');
      const out = new Int32Array(surface.length);
      for (let i = 0; i < surface.length; i++) {
        const g1 = MirageTank.grayTrunc(surface[i]), g2 = MirageTank.grayTrunc(hidden[i]);
        const iRed = clamp(trunc(g1 * factor), 0, 255);
        const iRed2 = trunc(g2 / 2);
        const alpha = clamp(255 - (trunc(iRed / 2) + 128) + iRed2, 0, 255);
        const grayOut = alpha === 0 ? 0 : clamp(trunc(iRed2 * 255 / alpha), 0, 255);
        out[i] = (alpha << 24) | (grayOut << 16) | (grayOut << 8) | grayOut;
      }
      return out;
    },
  };
  T.MirageTank = MirageTank;

  /* ── 高斯模糊：三遍盒式模糊近似高斯（ImageBlur），边缘 clamp，alpha 原样保留 ── */
  const ImageBlur = {
    blur(pixels, width, height, radius) {
      if (pixels.length !== width * height) throw new Error('像素数组大小与宽高不符');
      const r = Math.max(0, radius | 0);
      if (r === 0) return Int32Array.from(pixels);
      let src = Int32Array.from(pixels), dst = new Int32Array(pixels.length);
      for (let p = 0; p < 3; p++) {
        ImageBlur._h(src, dst, width, height, r);
        ImageBlur._v(dst, src, width, height, r);
      }
      return src;
    },
    _h(src, dst, width, height, radius) {
      const d = radius * 2 + 1;
      for (let y = 0; y < height; y++) {
        const row = y * width;
        let sR = 0, sG = 0, sB = 0;
        for (let i = -radius; i <= radius; i++) {
          const px = src[row + clamp(i, 0, width - 1)];
          sR += (px >> 16) & 0xFF; sG += (px >> 8) & 0xFF; sB += px & 0xFF;
        }
        for (let x = 0; x < width; x++) {
          const a = src[row + x] >>> 24;
          dst[row + x] = (a << 24) | ((trunc(sR / d) << 16) | (trunc(sG / d) << 8) | trunc(sB / d));
          const outX = clamp(x - radius, 0, width - 1), inX = clamp(x + radius + 1, 0, width - 1);
          const o = src[row + outX], n = src[row + inX];
          sR += ((n >> 16) & 0xFF) - ((o >> 16) & 0xFF);
          sG += ((n >> 8) & 0xFF) - ((o >> 8) & 0xFF);
          sB += (n & 0xFF) - (o & 0xFF);
        }
      }
    },
    _v(src, dst, width, height, radius) {
      const d = radius * 2 + 1;
      for (let x = 0; x < width; x++) {
        let sR = 0, sG = 0, sB = 0;
        for (let i = -radius; i <= radius; i++) {
          const px = src[clamp(i, 0, height - 1) * width + x];
          sR += (px >> 16) & 0xFF; sG += (px >> 8) & 0xFF; sB += px & 0xFF;
        }
        for (let y = 0; y < height; y++) {
          const a = src[y * width + x] >>> 24;
          dst[y * width + x] = (a << 24) | ((trunc(sR / d) << 16) | (trunc(sG / d) << 8) | trunc(sB / d));
          const outY = clamp(y - radius, 0, height - 1), inY = clamp(y + radius + 1, 0, height - 1);
          const o = src[outY * width + x], n = src[inY * width + x];
          sR += ((n >> 16) & 0xFF) - ((o >> 16) & 0xFF);
          sG += ((n >> 8) & 0xFF) - ((o >> 8) & 0xFF);
          sB += (n & 0xFF) - (o & 0xFF);
        }
      }
    },
  };
  T.ImageBlur = ImageBlur;

  /* ── 图片转素描：灰度 → 反色 → 高斯模糊 → 颜色减淡（ImageSketch） ── */
  const ImageSketch = {
    sketch(pixels, width, height, blurRadius = 3) {
      if (pixels.length !== width * height) throw new Error('像素数组大小与宽高不符');
      const gray = new Int32Array(pixels.length);
      for (let i = 0; i < pixels.length; i++) {
        const px = pixels[i];
        gray[i] = trunc(0.299 * ((px >> 16) & 0xFF) + 0.587 * ((px >> 8) & 0xFF) + 0.114 * (px & 0xFF));
      }
      const inv = new Int32Array(pixels.length);
      for (let i = 0; i < pixels.length; i++) {
        const v = 255 - gray[i];
        inv[i] = (0xFF << 24) | (v << 16) | (v << 8) | v;
      }
      const blurred = ImageBlur.blur(inv, width, height, blurRadius);
      const out = new Int32Array(pixels.length);
      for (let i = 0; i < pixels.length; i++) {
        const a = pixels[i] >>> 24;
        const bInv = (blurred[i] >> 16) & 0xFF;
        const denom = 255 - bInv;
        const v = denom <= 0 ? 255 : Math.min(255, trunc(gray[i] * 255 / denom));
        out[i] = (a << 24) | (v << 16) | (v << 8) | v;
      }
      return out;
    },
  };
  T.ImageSketch = ImageSketch;

  /* ── 圆角图片：角外 alpha 置 0（RoundedCorner） ── */
  const RoundedCorner = {
    isInside(x, y, width, height, radius) {
      const r = clamp(radius, 0, Math.floor(Math.min(width, height) / 2));
      if (r === 0) return true;
      const cx = x + 0.5, cy = y + 0.5;
      if (cx >= r && cx <= width - r) return true;
      if (cy >= r && cy <= height - r) return true;
      const cornerX = cx < r ? r : width - r, cornerY = cy < r ? r : height - r;
      const dx = cx - cornerX, dy = cy - cornerY;
      return Math.sqrt(dx * dx + dy * dy) <= r;
    },
    apply(pixels, width, height, radius) {
      if (pixels.length !== width * height) throw new Error('像素数组大小与宽高不符');
      const out = Int32Array.from(pixels);
      for (let y = 0; y < height; y++) for (let x = 0; x < width; x++)
        if (!RoundedCorner.isInside(x, y, width, height, radius)) out[y * width + x] &= 0x00FFFFFF;
      return out;
    },
  };
  T.RoundedCorner = RoundedCorner;

  /* ── 纯色图（SolidColor） ── */
  const SolidColor = {
    MAX_SIDE: 2048,
    parseHex(input) {
      const hex = String(input).trim().replace(/^#/, '');
      try {
        if (hex.length === 3) {
          const r = parseInt(hex[0] + hex[0], 16), g = parseInt(hex[1] + hex[1], 16), b = parseInt(hex[2] + hex[2], 16);
          if (Number.isNaN(r + g + b)) return null;
          return (0xFF << 24) | (r << 16) | (g << 8) | b;
        }
        if (hex.length === 6) { const v = parseInt(hex, 16); return Number.isNaN(v) ? null : (0xFF << 24) | v; }
        if (hex.length === 8) { const v = parseInt(hex, 16); return Number.isNaN(v) ? null : v | 0; }
      } catch { return null; }
      return null;
    },
    toHex(color) {
      const a = color >>> 24;
      return a === 0xFF ? '#' + ('000000' + (color & 0xFFFFFF).toString(16)).slice(-6).toUpperCase()
        : '#' + ('00000000' + (color >>> 0).toString(16)).slice(-8).toUpperCase();
    },
    clampSide(v) { return clamp(v | 0, 1, SolidColor.MAX_SIDE); },
  };
  T.SolidColor = SolidColor;

  /* ── 图片水印：平铺（Watermark），REFERENCE_WIDTH=1080 ── */
  const Watermark = {
    REFERENCE_WIDTH: 1080,
    textSizePx(size, imageWidth) { if (imageWidth <= 0) throw new Error('图宽必须大于 0'); return size * imageWidth / Watermark.REFERENCE_WIDTH; },
    stepX(textWidth, textSize, spacingX) { return textWidth + textSize * spacingX; },
    stepY(textHeight, textSize, spacingY) { return textHeight + textSize * spacingY; },
    tileGrid(width, height, stepX, stepY) {
      if (width <= 0 || height <= 0) throw new Error('宽高必须大于 0');
      if (stepX <= 0 || stepY <= 0) throw new Error('步长必须大于 0');
      const cx = width / 2, cy = height / 2;
      const halfDiag = Math.hypot(width, height) / 2;
      const out = [];
      let row = 0;
      for (let y = cy - halfDiag - stepY; y <= cy + halfDiag + stepY; y += stepY, row++) {
        const off = row % 2 === 0 ? 0 : stepX / 2;
        for (let x = cx - halfDiag - stepX + off; x <= cx + halfDiag + stepX; x += stepX) out.push({ x, y });
      }
      return out;
    },
  };
  T.Watermark = Watermark;

  /* ── 图片拼接（ImageStitch） ── */
  const ImageStitch = {
    layout(sizes, direction, gap = 0) {
      if (sizes.length < 2) return null;
      const g = Math.max(0, gap | 0);
      if (direction === 'H') {
        const width = sizes.reduce((a, s) => a + s.width, 0) + g * (sizes.length - 1);
        const height = Math.max(...sizes.map(s => s.height));
        let x = 0;
        const placements = sizes.map(s => { const p = { x, y: Math.floor((height - s.height) / 2), width: s.width, height: s.height }; x += s.width + g; return p; });
        return { output: { width, height }, placements };
      }
      const width = Math.max(...sizes.map(s => s.width));
      const height = sizes.reduce((a, s) => a + s.height, 0) + g * (sizes.length - 1);
      let y = 0;
      const placements = sizes.map(s => { const p = { x: Math.floor((width - s.width) / 2), y, width: s.width, height: s.height }; y += s.height + g; return p; });
      return { output: { width, height }, placements };
    },
  };
  T.ImageStitch = ImageStitch;

  /* ── 数字上下标（ScriptConverter） ── */
  const ScriptConverter = {
    SUPER: { '0': '⁰', '1': '¹', '2': '²', '3': '³', '4': '⁴', '5': '⁵', '6': '⁶', '7': '⁷', '8': '⁸', '9': '⁹', '+': '⁺', '-': '⁻', '(': '⁽', ')': '⁾' },
    SUB: { '0': '₀', '1': '₁', '2': '₂', '3': '₃', '4': '₄', '5': '₅', '6': '₆', '7': '₇', '8': '₈', '9': '₉', '+': '₊', '-': '₋', '(': '₍', ')': '₎' },
    convert(input, type) {
      const map = type === 'SUB' ? ScriptConverter.SUB : ScriptConverter.SUPER;
      let out = '';
      for (const ch of String(input)) out += map[ch] || ch;
      return out;
    },
  };
  T.ScriptConverter = ScriptConverter;

  /* ── Base64（Base64Codec）：标准 Base64，编码每 76 字符换行，解码忽略空白、严格校验 ── */
  const _B64A = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  function b64encodeBytes(bytes) {
    let out = '';
    for (let i = 0; i < bytes.length; i += 3) {
      const b0 = bytes[i], b1 = i + 1 < bytes.length ? bytes[i + 1] : 0, b2 = i + 2 < bytes.length ? bytes[i + 2] : 0;
      out += _B64A[b0 >> 2] + _B64A[((b0 & 3) << 4) | (b1 >> 4)] + (i + 1 < bytes.length ? _B64A[((b1 & 15) << 2) | (b2 >> 6)] : '=') + (i + 2 < bytes.length ? _B64A[b2 & 63] : '=');
    }
    return out;
  }
  function b64decodeStrict(text) {
    const clean = String(text).replace(/\s/g, '');
    if (!/^[A-Za-z0-9+/]*={0,2}$/.test(clean) || clean.length % 4 !== 0) throw new Error('解密失败：不是有效的 Base64');
    const bytes = [];
    for (let i = 0; i < clean.length; i += 4) {
      const v = c => c === '=' ? 0 : _B64A.indexOf(c);
      const n = (v(clean[i]) << 18) | (v(clean[i + 1]) << 12) | (v(clean[i + 2]) << 6) | v(clean[i + 3]);
      bytes.push((n >> 16) & 0xFF);
      if (clean[i + 2] !== '=') bytes.push((n >> 8) & 0xFF);
      if (clean[i + 3] !== '=') bytes.push(n & 0xFF);
    }
    return new Uint8Array(bytes);
  }
  const _te = typeof TextEncoder !== 'undefined' ? new TextEncoder() : null;
  const _td = typeof TextDecoder !== 'undefined' ? new TextDecoder('utf-8') : null;
  const utf8Bytes = s => _te ? _te.encode(s) : Uint8Array.from(Buffer.from(s, 'utf8'));
  const bytesUtf8 = b => _td ? _td.decode(b) : Buffer.from(b).toString('utf8');
  const Base64Codec = {
    wrap76(s) {
      if (s.length <= 76) return s;
      const parts = [];
      for (let i = 0; i < s.length; i += 76) parts.push(s.slice(i, i + 76));
      return parts.join('\n');
    },
    encode(input) {
      if (String(input).trim() === '') return { ok: false, empty: true };
      return { ok: true, text: Base64Codec.wrap76(b64encodeBytes(utf8Bytes(input))) };
    },
    decode(input) {
      if (String(input).trim() === '') return { ok: false, empty: true };
      try { return { ok: true, text: bytesUtf8(b64decodeStrict(input)) }; }
      catch (e) { return { ok: false, error: '解密失败：不是有效的 Base64' }; }
    },
  };
  T.Base64Codec = Base64Codec;

  /* ── RC4（Rc4Cipher）：标准 KSA + PRGA。桌面端字符集只提供 UTF-8 / UTF-16 / US-ASCII，
   * GBK 系在 JS 里只能解码不能编码（没有编码表），故不提供。UTF-16 编解码带 BOM，和安卓端一致。 ── */
  const Rc4Cipher = {
    // 和安卓端 Rc4Cipher.kt 的 7 档字符集一致：US-ASCII、UTF-8、UTF-16、UTF-32、GBK、GB2312、GB18030。
    // JVM 的 UTF-16 是大端 + FE FF BOM、UTF-32 是大端 + 00 00 FE FF BOM；往返按 BOM 判断端序。
    CHARSETS: ['US-ASCII', 'UTF-8', 'UTF-16', 'UTF-32', 'GBK', 'GB2312', 'GB18030'],
    _iconv: undefined,
    _loadIconv() {
      if (Rc4Cipher._iconv !== undefined) return Rc4Cipher._iconv;
      let m = null;
      try { if (typeof require === 'function') m = require('iconv-lite'); } catch { /* 无 Node / 未安装 */ }
      Rc4Cipher._iconv = m;
      return m;
    },
    _utf32Encode(text) { // 大端 + 00 00 FE FF BOM
      const out = [0x00, 0x00, 0xFE, 0xFF];
      for (const ch of text) {
        const cp = ch.codePointAt(0);
        out.push((cp >>> 24) & 0xFF, (cp >>> 16) & 0xFF, (cp >>> 8) & 0xFF, cp & 0xFF);
      }
      return new Uint8Array(out);
    },
    _utf32Decode(bytes) { // 按 BOM 判端序（FF FE 00 00 → 小端，00 00 FE FF → 大端），无 BOM 按大端
      let b = bytes, le = false;
      if (b.length >= 4 && b[0] === 0xFF && b[1] === 0xFE && b[2] === 0x00 && b[3] === 0x00) { b = b.slice(4); le = true; }
      else if (b.length >= 4 && b[0] === 0x00 && b[1] === 0x00 && b[2] === 0xFE && b[3] === 0xFF) b = b.slice(4);
      const cps = [];
      for (let i = 0; i + 3 < b.length; i += 4) {
        cps.push(le
          ? (b[i] | (b[i + 1] << 8) | (b[i + 2] << 16) | (b[i + 3] << 24)) >>> 0
          : ((b[i] << 24) | (b[i + 1] << 16) | (b[i + 2] << 8) | b[i + 3]) >>> 0);
      }
      return String.fromCodePoint(...cps);
    },
    crypt(key, data) {
      if (!key.length) throw new Error('密钥不能为空');
      const s = new Uint8Array(256);
      for (let i = 0; i < 256; i++) s[i] = i;
      let j = 0;
      for (let i = 0; i < 256; i++) { j = (j + s[i] + key[i % key.length]) & 0xFF; const t = s[i]; s[i] = s[j]; s[j] = t; }
      const out = new Uint8Array(data.length);
      let a = 0, b = 0;
      for (let n = 0; n < data.length; n++) {
        a = (a + 1) & 0xFF; b = (b + s[a]) & 0xFF;
        const t = s[a]; s[a] = s[b]; s[b] = t;
        out[n] = data[n] ^ s[(s[a] + s[b]) & 0xFF];
      }
      return out;
    },
    encodeText(text, charset) {
      if (charset === 'UTF-16') { // JVM：大端 + FE FF BOM
        const units = [0xFE, 0xFF];
        for (let i = 0; i < text.length; i++) { const c = text.charCodeAt(i); units.push((c >> 8) & 0xFF, c & 0xFF); }
        return new Uint8Array(units);
      }
      if (charset === 'UTF-32') return Rc4Cipher._utf32Encode(text);
      if (charset === 'GBK' || charset === 'GB2312' || charset === 'GB18030') {
        const iconv = Rc4Cipher._loadIconv();
        if (!iconv) throw new Error('缺少 iconv-lite，' + charset + ' 字符集不可用');
        return Uint8Array.from(iconv.encode(text, charset.toLowerCase()));
      }
      if (charset === 'US-ASCII') return Uint8Array.from(text, c => c.charCodeAt(0) & 0x7F);
      return utf8Bytes(text);
    },
    decodeText(bytes, charset) {
      if (charset === 'UTF-16') { // 按 BOM 判端序，无 BOM 按大端（JVM 惯例）
        let b = bytes, le = false;
        if (b.length >= 2 && b[0] === 0xFF && b[1] === 0xFE) { b = b.slice(2); le = true; }
        else if (b.length >= 2 && b[0] === 0xFE && b[1] === 0xFF) b = b.slice(2);
        if (typeof TextDecoder !== 'undefined') return new TextDecoder(le ? 'utf-16le' : 'utf-16be').decode(b);
        return Buffer.from(b).toString(le ? 'utf16le' : 'utf16be');
      }
      if (charset === 'UTF-32') return Rc4Cipher._utf32Decode(bytes);
      if (charset === 'GBK' || charset === 'GB2312' || charset === 'GB18030') {
        const iconv = Rc4Cipher._loadIconv();
        if (!iconv) throw new Error('缺少 iconv-lite，' + charset + ' 字符集不可用');
        return iconv.decode(Buffer.from(bytes), charset.toLowerCase());
      }
      if (charset === 'US-ASCII') return String.fromCharCode(...bytes.map(x => x & 0x7F));
      return bytesUtf8(bytes);
    },
    bytesToHex(bytes) { return Array.from(bytes, b => b.toString(16).padStart(2, '0')).join(''); },
    hexToBytes(text) {
      const clean = String(text).replace(/\s/g, '');
      if (clean.length % 2 !== 0) throw new Error('解密失败：十六进制长度应为偶数');
      if (!/^[0-9a-fA-F]*$/.test(clean)) throw new Error('解密失败：十六进制里有非法字符');
      const out = new Uint8Array(clean.length / 2);
      for (let i = 0; i < out.length; i++) out[i] = parseInt(clean.slice(i * 2, i * 2 + 2), 16);
      return out;
    },
    encrypt(plainText, keyText, charset = 'UTF-8', format = 'HEX') {
      if (!String(plainText).trim() || !keyText) return { ok: false, empty: true };
      try {
        const cipher = Rc4Cipher.crypt(Rc4Cipher.encodeText(keyText, charset), Rc4Cipher.encodeText(plainText, charset));
        return { ok: true, text: format === 'HEX' ? Rc4Cipher.bytesToHex(cipher) : format === 'BASE64' ? b64encodeBytes(cipher) : Rc4Cipher.decodeText(cipher, charset) };
      } catch (e) { return { ok: false, error: e.message || '加密失败' }; }
    },
    decrypt(cipherText, keyText, charset = 'UTF-8', format = 'HEX') {
      if (!String(cipherText).trim() || !keyText) return { ok: false, empty: true };
      try {
        const bytes = format === 'HEX' ? Rc4Cipher.hexToBytes(cipherText) : format === 'BASE64' ? b64decodeStrict(cipherText) : Rc4Cipher.encodeText(cipherText, charset);
        return { ok: true, text: Rc4Cipher.decodeText(Rc4Cipher.crypt(Rc4Cipher.encodeText(keyText, charset), bytes), charset) };
      } catch (e) { return { ok: false, error: e.message || '解密失败' }; }
    },
  };
  T.Rc4Cipher = Rc4Cipher;

  /* ── 摩斯电码（MorseCode）：标准 ITU 表。编码字母间一空格、单词间 " / "；解码按同样规则拆 ── */
  const MorseCode = {
    MAP: { A: '.-', B: '-...', C: '-.-.', D: '-..', E: '.', F: '..-.', G: '--.', H: '....', I: '..', J: '.---', K: '-.-', L: '.-..', M: '--', N: '-.', O: '---', P: '.--.', Q: '--.-', R: '.-.', S: '...', T: '-', U: '..-', V: '...-', W: '.--', X: '-..-', Y: '-.--', Z: '--..', '0': '-----', '1': '.----', '2': '..---', '3': '...--', '4': '....-', '5': '.....', '6': '-....', '7': '--...', '8': '---..', '9': '----.', '.': '.-.-.-', ',': '--..--', '?': '..--..', "'": '.----.', '!': '-.-.--', '/': '-..-.', '(': '-.--.', ')': '-.--.-', '&': '.-...', ':': '---...', ';': '-.-.-.', '=': '-...-', '+': '.-.-.', '-': '-....-', '_': '..--.-', '"': '.-..-.', '$': '...-..-', '@': '.--.-.' },
    encode(input) {
      if (String(input).trim() === '') return { ok: false, empty: true };
      const words = String(input).trim().toUpperCase().split(/\s+/).map(w =>
        Array.from(w).map(ch => MorseCode.MAP[ch]).filter(Boolean).join(' ')).filter(Boolean);
      if (!words.length) return { ok: false, empty: true };
      return { ok: true, text: words.join(' / ') };
    },
    decode(input) {
      if (String(input).trim() === '') return { ok: false, empty: true };
      const rev = {};
      for (const k in MorseCode.MAP) rev[MorseCode.MAP[k]] = k;
      const words = String(input).trim().split(/\s*\/\s*/).map(w =>
        w.trim().split(/\s+/).filter(Boolean).map(code => rev[code] || '?').join('')).filter(Boolean);
      if (!words.length) return { ok: false, empty: true };
      return { ok: true, text: words.join(' ') };
    },
  };
  T.MorseCode = MorseCode;

  /* ── 特殊文本：普通文本 5 种数学花体（SpecialText）+ 只音 11 种符号花样（FancyText） ── */
  const SpecialText = {
    // 每种风格 A、a、0 的起始码位（没有对应字符时为 null）
    BASES: {
      BOLD: [0x1D400, 0x1D41A, 0x1D7CE], ITALIC: [0x1D434, 0x1D44E, null],
      BOLD_ITALIC: [0x1D468, 0x1D482, null], DOUBLE_STRUCK: [0x1D538, 0x1D552, 0x1D7D8],
      SCRIPT: [0x1D49C, 0x1D4B6, null],
    },
    SCRIPT_CAP_EX: { B: 0x212C, E: 0x2130, F: 0x2131, H: 0x210B, I: 0x2110, L: 0x2112, M: 0x2133, R: 0x211B },
    SCRIPT_SMALL_EX: { e: 0x212F, g: 0x210A, o: 0x2134 },
    convert(input, style) {
      const b = SpecialText.BASES[style];
      if (!b) return String(input);
      let out = '';
      for (const ch of String(input)) {
        let cp = null;
        if (ch >= 'A' && ch <= 'Z') cp = style === 'SCRIPT' ? (SpecialText.SCRIPT_CAP_EX[ch] ?? (b[0] + ch.charCodeAt(0) - 65)) : (b[0] == null ? null : b[0] + ch.charCodeAt(0) - 65);
        else if (ch >= 'a' && ch <= 'z') cp = style === 'SCRIPT' ? (SpecialText.SCRIPT_SMALL_EX[ch] ?? (b[1] + ch.charCodeAt(0) - 97)) : (b[1] == null ? null : b[1] + ch.charCodeAt(0) - 97);
        else if (ch >= '0' && ch <= '9') cp = b[2] == null ? null : b[2] + ch.charCodeAt(0) - 48;
        out += cp == null ? ch : String.fromCodePoint(cp);
      }
      return out;
    },
  };
  T.SpecialText = SpecialText;

  const FancyText = {
    STYLES: [
      { id: 'FORBIDDEN', label: '禁止符：测⃠试' }, { id: 'BOXED', label: '方框符：⃢测⃢试' },
      { id: 'PREFIX', label: "前缀花样：a'ゞ测试" }, { id: 'CIRCLED', label: '圆圈符：⃘⃘测⃘⃘试⃘⃘' },
      { id: 'DIAMOND', label: '菱形符：⃟测⃟试⃟' }, { id: 'UNDERLINE', label: '下划线：꯭测꯭试꯭' },
      { id: 'STRIKETHROUGH', label: '删除线：̶̶̶̶测̶̶̶̶试̶̶̶̶' }, { id: 'GRASS', label: '草体花纹：ۣۖิ测ۣۖิ试ۣۖิ' },
      { id: 'CHRYSANTHEMUM', label: '菊花文：҉҉҉҉测҉҉҉҉试҉҉҉҉' }, { id: 'VINE', label: '藤蔓云朵：ζั͡ ั͡测 ั͡试 ั͡✾' },
      { id: 'ANCIENT', label: '古风翅膀：꧁༺测试༻꧂' },
    ],
    // 和 Java str.replace("", X) 完全一样：每个字符前后都插一个（按 UTF-16 码元遍历，和安卓端一致）
    insertBetween(input, insert) {
      if (!input) return input;
      let sb = insert;
      for (let i = 0; i < input.length; i++) sb += input[i] + insert;
      return sb;
    },
    format(input, style) {
      if (!input) return '';
      switch (style) {
        case 'FORBIDDEN': return FancyText.insertBetween(input, '⃠');
        case 'BOXED': return FancyText.insertBetween(input, '⃢');
        case 'PREFIX': return "a'ゞ" + input;
        case 'CIRCLED': return FancyText.insertBetween(input, '⃘⃘');
        case 'DIAMOND': return FancyText.insertBetween(input, '⃟');
        case 'UNDERLINE': return FancyText.insertBetween(input, '꯭');
        case 'STRIKETHROUGH': return FancyText.insertBetween(input, '̶̶̶̶̶̶̶̶');
        case 'GRASS': return FancyText.insertBetween(input, 'ۣۖิ').split(' ').join('');
        case 'CHRYSANTHEMUM': return FancyText.insertBetween(input, '҉҉҉҉');
        case 'VINE': return FancyText.insertBetween(input, ' \u0E31\u0361\u03B6\u0E31\u0361').split(' ').join('') + '✾';
        case 'ANCIENT': return '꧁༺' + input + '༻꧂';
        default: return input;
      }
    },
  };
  T.FancyText = FancyText;

  /* ── Argb 配色（ArgbColor）：#AARRGGBB 大写 ── */
  const ArgbColor = {
    parseHex(hex) {
      const clean = String(hex).trim().replace(/^#/, '');
      if (clean.length !== 6 && clean.length !== 8) return null;
      if (!/^[0-9a-fA-F]+$/.test(clean)) return null;
      const v = parseInt(clean, 16);
      if (clean.length === 6) return { a: 255, r: (v >> 16) & 0xFF, g: (v >> 8) & 0xFF, b: v & 0xFF };
      return { a: (v >> 24) & 0xFF, r: (v >> 16) & 0xFF, g: (v >> 8) & 0xFF, b: v & 0xFF };
    },
    toHex(c) { return '#' + hex2(c.a) + hex2(c.r) + hex2(c.g) + hex2(c.b); },
    toCssRgba(c) { return `rgba(${c.r}, ${c.g}, ${c.b}, ${(c.a / 255).toFixed(2)})`; },
    luminance(c) { return lum01(c.r, c.g, c.b); },
    isLight(c) { return ArgbColor.luminance(c) > 0.6; },
  };
  T.ArgbColor = ArgbColor;

  /* ── 渐变色调色（Gradient）：RGB 线性插值 ── */
  const Gradient = {
    parseRgb(hex) {
      const clean = String(hex).trim().replace(/^#/, '');
      if (clean.length !== 6 || !/^[0-9a-fA-F]{6}$/.test(clean)) return null;
      const v = parseInt(clean, 16);
      return [(v >> 16) & 0xFF, (v >> 8) & 0xFF, v & 0xFF];
    },
    toHex(r, g, b) { return rgbHex(r, g, b); },
    interpolate(stops, t) {
      if (stops.length < 2) throw new Error('渐变至少需要 2 个色点');
      const s = [...stops].sort((a, b) => a.position - b.position);
      if (t <= s[0].position) return s[0].hex.toUpperCase();
      if (t >= s[s.length - 1].position) return s[s.length - 1].hex.toUpperCase();
      for (let i = 0; i < s.length - 1; i++) {
        const from = s[i], to = s[i + 1];
        if (t >= from.position && t <= to.position) {
          const span = to.position - from.position, f = span === 0 ? 0 : (t - from.position) / span;
          const c1 = Gradient.parseRgb(from.hex), c2 = Gradient.parseRgb(to.hex);
          if (!c1) return from.hex.toUpperCase();
          if (!c2) return to.hex.toUpperCase();
          return rgbHex(trunc(c1[0] + (c2[0] - c1[0]) * f), trunc(c1[1] + (c2[1] - c1[1]) * f), trunc(c1[2] + (c2[2] - c1[2]) * f));
        }
      }
      return s[s.length - 1].hex.toUpperCase();
    },
    toCss(stops, angleDeg) {
      const s = [...stops].sort((a, b) => a.position - b.position);
      return `linear-gradient(${angleDeg}deg, ${s.map(st => `${st.hex.toUpperCase()} ${Math.round(st.position * 100)}%`).join(', ')})`;
    },
  };
  T.Gradient = Gradient;

  /* ── 图片主题色（ThemeColor）：Android Palette 库同算法 ──
   * ① 缩到 112×112 面积 ② 5bit 直方图，过滤白/黑/近红 I 线 ③ 中位切分到 16 色（人口中位数切分）
   * ④ 按人口×饱和度×明度打分，依次取 活力色/浅活力色/深活力色/柔和色/浅柔和色/深柔和色 + 主色 ── */
  const ThemeColor = {
    formatHex(argb) { return rgbHex((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF); },
    isLight(hex) {
      const clean = String(hex).trim().replace(/^#/, '');
      if (clean.length !== 6) return true;
      const v = parseInt(clean, 16);
      if (Number.isNaN(v)) return true;
      return lum01((v >> 16) & 0xFF, (v >> 8) & 0xFF, v & 0xFF) > 0.6;
    },
    rankSwatches(swatches) {
      return [...swatches].sort((a, b) => b.population - a.population || (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));
    },
    _hsl(r, g, b) { // 和 Android ColorUtils.RGBToHSL 一致：色相 0–360，饱和度/明度 0–1
      const mx = Math.max(r, g, b) / 255, mn = Math.min(r, g, b) / 255;
      const l = (mx + mn) / 2;
      if (mx === mn) return [0, 0, l];
      const d = mx - mn;
      const s = l > 0.5 ? d / (2 - mx - mn) : d / (mx + mn);
      let h;
      if (mx === r / 255) h = ((g - b) / 255) / d + (g < b ? 6 : 0);
      else if (mx === g / 255) h = ((b - r) / 255) / d + 2;
      else h = ((r - g) / 255) / d + 4;
      return [h * 60, s, l];
    },
    _shouldIgnore(r, g, b) { // Palette 默认过滤：白（明度≥0.95）、黑（明度≤0.05）、近红 I 线（色相 10–37 且饱和度≤0.82）
      const [h, s, l] = ThemeColor._hsl(r, g, b);
      return l >= 0.95 || l <= 0.05 || (h >= 10 && h <= 37 && s <= 0.82);
    },
    _expand5(v) { return (v << 3) & 0xFF; }, // 5bit → 8bit：左移 3 位（和 Palette 的 modifyWordWidth 一致）
    _quantize(pixels, width, height) { // 返回 [{rgb: 0xRRGGBB, population}]，rgb 是 8bit 近似色
      let src = pixels, w = width, h = height;
      if (width * height > 12544) { // ① 缩到 112×112 面积（最近邻采样）
        const ratio = Math.sqrt(12544 / (width * height));
        w = Math.max(1, Math.round(width * ratio)); h = Math.max(1, Math.round(height * ratio));
        src = new Int32Array(w * h);
        for (let y = 0; y < h; y++) for (let x = 0; x < w; x++)
          src[y * w + x] = pixels[Math.min(height - 1, Math.floor(y / ratio)) * width + Math.min(width - 1, Math.floor(x / ratio))];
      }
      const hist = new Int32Array(1 << 15); // ② 5bit 直方图
      for (let i = 0; i < src.length; i++) {
        const px = src[i];
        if ((px >>> 24) < 128) continue; // 跳过透明像素
        hist[((((px >> 16) & 0xFF) >> 3) << 10) | ((((px >> 8) & 0xFF) >> 3) << 5) | ((px & 0xFF) >> 3)]++;
      }
      const keys = [];
      for (let k = 0; k < hist.length; k++) {
        if (hist[k] <= 0) continue;
        const r = ThemeColor._expand5((k >> 10) & 31), g = ThemeColor._expand5((k >> 5) & 31), b = ThemeColor._expand5(k & 31);
        if (ThemeColor._shouldIgnore(r, g, b)) hist[k] = 0; else keys.push(k);
      }
      if (!keys.length) return [];
      const toRgb = k => (ThemeColor._expand5((k >> 10) & 31) << 16) | (ThemeColor._expand5((k >> 5) & 31) << 8) | ThemeColor._expand5(k & 31);
      if (keys.length <= 16) return keys.map(k => ({ rgb: toRgb(k), population: hist[k] }));
      // ③ 中位切分：优先队列按体积降序，沿最长维度在人口中位数处切
      const qR = k => (k >> 10) & 31, qG = k => (k >> 5) & 31, qB = k => k & 31;
      const colors = keys; // 已按 key 升序；切分时就地排序（和 Java 的 mColors 一样）
      const box = (lo, hi) => {
        let mnR = 31, mxR = 0, mnG = 31, mxG = 0, mnB = 31, mxB = 0, pop = 0;
        for (let i = lo; i <= hi; i++) {
          const k = colors[i];
          pop += hist[k];
          mnR = Math.min(mnR, qR(k)); mxR = Math.max(mxR, qR(k));
          mnG = Math.min(mnG, qG(k)); mxG = Math.max(mxG, qG(k));
          mnB = Math.min(mnB, qB(k)); mxB = Math.max(mxB, qB(k));
        }
        return { lo, hi, pop, mnR, mxR, mnG, mxG, mnB, mxB, volume: (mxR - mnR + 1) * (mxG - mnG + 1) * (mxB - mnB + 1) };
      };
      const split = b => {
        const rL = b.mxR - b.mnR, gL = b.mxG - b.mnG, bL = b.mxB - b.mnB;
        const dim = rL >= gL && rL >= bL ? 'r' : gL >= rL && gL >= bL ? 'g' : 'b';
        const keyOf = k => dim === 'r' ? k : dim === 'g' ? (qG(k) << 10) | (qR(k) << 5) | qB(k) : (qB(k) << 10) | (qG(k) << 5) | qR(k);
        const sub = colors.slice(b.lo, b.hi + 1).sort((x, y) => keyOf(x) - keyOf(y));
        for (let i = 0; i < sub.length; i++) colors[b.lo + i] = sub[i];
        const mid = Math.floor(b.pop / 2);
        let count = 0, sp = b.lo;
        for (let i = b.lo; i <= b.hi; i++) { count += hist[colors[i]]; if (count >= mid) { sp = Math.min(b.hi - 1, i); break; } }
        return [box(b.lo, sp), box(sp + 1, b.hi)];
      };
      let boxes = [box(0, colors.length - 1)];
      while (boxes.length < 16) {
        let bi = 0;
        for (let i = 1; i < boxes.length; i++) if (boxes[i].volume > boxes[bi].volume) bi = i;
        const b = boxes[bi];
        if (b.hi - b.lo < 1) break; // 盒里只剩 1 个颜色，切不动了
        const [a, c] = split(b);
        boxes.splice(bi, 1, a, c);
      }
      const out = [];
      for (const b of boxes) {
        let rS = 0, gS = 0, bS = 0, pop = 0;
        for (let i = b.lo; i <= b.hi; i++) { const k = colors[i], p = hist[k]; pop += p; rS += p * qR(k); gS += p * qG(k); bS += p * qB(k); }
        const rgb = (ThemeColor._expand5(Math.round(rS / pop)) << 16) | (ThemeColor._expand5(Math.round(gS / pop)) << 8) | ThemeColor._expand5(Math.round(bS / pop));
        if (ThemeColor._shouldIgnore((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF)) continue; // 均值色也可能被过滤
        out.push({ rgb, population: pop });
      }
      return out;
    },
    extract(pixels, width, height) { // 返回按人口排好的 [{name, hex, population}]，名字和安卓端一致
      const sw = ThemeColor._quantize(pixels, width, height);
      if (!sw.length) return [];
      const list = sw.map(s => ({ rgb: s.rgb, population: s.population, hsl: ThemeColor._hsl((s.rgb >> 16) & 0xFF, (s.rgb >> 8) & 0xFF, s.rgb & 0xFF) }));
      const maxPop = Math.max(...list.map(s => s.population));
      const TARGETS = [
        { name: '活力色', minS: 0.35, maxS: 1, tS: 1, minL: 0.3, maxL: 0.7, tL: 0.5 },
        { name: '浅活力色', minS: 0.35, maxS: 1, tS: 1, minL: 0.55, maxL: 1, tL: 0.74 },
        { name: '深活力色', minS: 0.35, maxS: 1, tS: 1, minL: 0, maxL: 0.45, tL: 0.26 },
        { name: '柔和色', minS: 0, maxS: 0.4, tS: 0.3, minL: 0.3, maxL: 0.7, tL: 0.5 },
        { name: '浅柔和色', minS: 0, maxS: 0.4, tS: 0.3, minL: 0.55, maxL: 1, tL: 0.74 },
        { name: '深柔和色', minS: 0, maxS: 0.4, tS: 0.3, minL: 0, maxL: 0.45, tL: 0.26 },
      ];
      const used = new Set();
      const pick = t => {
        let best = null, bestScore = 0;
        for (const s of list) {
          if (used.has(s.rgb)) continue;
          const [, ss, ll] = s.hsl;
          if (ss < t.minS || ss > t.maxS || ll < t.minL || ll > t.maxL) continue;
          const score = 0.24 * (1 - Math.abs(ss - t.tS)) + 0.52 * (1 - Math.abs(ll - t.tL)) + 0.24 * (s.population / maxPop);
          if (!best || score > bestScore) { best = s; bestScore = score; }
        }
        if (best) used.add(best.rgb);
        return best;
      };
      const vibrant = pick(TARGETS[0]), lightVibrant = pick(TARGETS[1]), darkVibrant = pick(TARGETS[2]);
      const muted = pick(TARGETS[3]), lightMuted = pick(TARGETS[4]), darkMuted = pick(TARGETS[5]);
      const dominant = list.reduce((a, b) => b.population > a.population ? b : a, list[0]);
      // 顺序和安卓端 ViewModel 一致：活力、深活力、浅活力、柔和、深柔和、浅柔和、主色；同色去重（留第一个）
      const picked = [
        vibrant && { name: '活力色', ...vibrant },
        darkVibrant && { name: '深活力色', ...darkVibrant },
        lightVibrant && { name: '浅活力色', ...lightVibrant },
        muted && { name: '柔和色', ...muted },
        darkMuted && { name: '深柔和色', ...darkMuted },
        lightMuted && { name: '浅柔和色', ...lightMuted },
        dominant && { name: '主色', ...dominant },
      ].filter(Boolean);
      const seen = new Set();
      const uniq = picked.filter(s => {
        const hex = ThemeColor.formatHex((0xFF << 24) | s.rgb);
        if (seen.has(hex)) return false;
        seen.add(hex);
        return true;
      });
      return ThemeColor.rankSwatches(uniq.map(s => ({ name: s.name, hex: ThemeColor.formatHex((0xFF << 24) | s.rgb), population: s.population })));
    },
  };
  T.ThemeColor = ThemeColor;

  /* ── 网页源码获取（WebCode）：网址规整 + <title> 提取 ── */
  const WebCode = {
    normalizeUrl(input) {
      const trimmed = String(input).trim();
      if (!trimmed) return { ok: false, error: '请先输入网址' };
      const withScheme = trimmed.includes('://') ? trimmed : 'https://' + trimmed;
      const lower = withScheme.toLowerCase();
      if (!lower.startsWith('http://') && !lower.startsWith('https://')) return { ok: false, error: '只支持 http:// 或 https:// 开头的网址' };
      const host = withScheme.split('://')[1].split('/')[0].split('?')[0].split('#')[0];
      if (!host || !host.includes('.')) return { ok: false, error: '网址不对：缺域名，如 example.com' };
      return { ok: true, url: withScheme };
    },
    extractTitle(html) {
      const m = /<title[^>]*>([\s\S]*?)<\/title>/i.exec(html);
      if (!m) return null;
      const title = m[1].replace(/<[^>]+>/g, '').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&nbsp;/g, ' ').trim();
      return title || null;
    },
  };
  T.WebCode = WebCode;

  /* ── 二维码内容安全判定（LinkSafety）：只有完整 http/https 链接才可打开 ── */
  const LinkSafety = {
    classify(raw) {
      const text = String(raw).trim();
      if (!text) return { kind: 'text' };
      const colon = text.indexOf(':');
      if (colon < 2 || colon > 32 || colon + 1 >= text.length || /\s/.test(text[colon + 1]) || !/^[A-Za-z]/.test(text)) return { kind: 'text' };
      const scheme = text.slice(0, colon);
      if (!/^[A-Za-z][A-Za-z0-9+.-]*$/.test(scheme)) return { kind: 'text' };
      const lower = scheme.toLowerCase();
      if (lower !== 'http' && lower !== 'https') return { kind: 'scheme', scheme: lower };
      if (/[\s\u0000-\u001F\u007F]/.test(text)) return { kind: 'text' };
      const after = text.slice(colon + 1);
      if (!after.startsWith('//')) return { kind: 'text' };
      const rest = after.slice(2);
      let end = rest.length;
      for (let i = 0; i < rest.length; i++) { if (rest[i] === '/' || rest[i] === '?' || rest[i] === '#') { end = i; break; } }
      const authority = rest.slice(0, end);
      if (!authority) return { kind: 'text' };
      const at = authority.lastIndexOf('@');
      const hostPort = at >= 0 ? authority.slice(at + 1) : authority;
      let host, portPart;
      if (hostPort.startsWith('[')) {
        const close = hostPort.indexOf(']');
        if (close < 0) return { kind: 'text' };
        host = hostPort.slice(0, close + 1); portPart = hostPort.slice(close + 1);
        if (!/^\[[0-9a-fA-F:.]+\]$/.test(host) || !host.includes(':')) return { kind: 'text' };
      } else {
        const c = hostPort.indexOf(':');
        host = c >= 0 ? hostPort.slice(0, c) : hostPort;
        portPart = c >= 0 ? hostPort.slice(c) : '';
        if (!host || host.length > 253 || host.startsWith('.') || host.includes('..') || !/^[\p{L}\p{N}._-]+$/u.test(host)) return { kind: 'text' };
      }
      if (portPart) {
        if (!portPart.startsWith(':')) return { kind: 'text' };
        const digits = portPart.slice(1);
        if (digits && (!/^\d+$/.test(digits) || digits.length > 5 || +digits > 65535)) return { kind: 'text' };
      }
      return { kind: 'link', url: lower + text.slice(colon), host: host.toLowerCase(), hasUserInfo: at >= 0 };
    },
    isOpenableWebLink(raw) { return LinkSafety.classify(raw).kind === 'link'; },
  };
  T.LinkSafety = LinkSafety;

  /* ── MD 配色参考：Material Design 公开色表（19 色系；Brown/Grey/Blue Grey 无强调档） ── */
  const MD_FAMILIES = [
    ['红色', 'Red', ['#FFEBEE', '#FFCDD2', '#EF9A9A', '#E57373', '#EF5350', '#F44336', '#E53935', '#D32F2F', '#C62828', '#B71C1C', '#FF8A80', '#FF5252', '#FF1744', '#D50000']],
    ['粉色', 'Pink', ['#FCE4EC', '#F8BBD0', '#F48FB1', '#F06292', '#EC407A', '#E91E63', '#D81B60', '#C2185B', '#AD1457', '#880E4F', '#FF80AB', '#FF4081', '#F50057', '#C51162']],
    ['紫色', 'Purple', ['#F3E5F5', '#E1BEE7', '#CE93D8', '#BA68C8', '#AB47BC', '#9C27B0', '#8E24AA', '#7B1FA2', '#6A1B9A', '#4A148C', '#EA80FC', '#E040FB', '#D500F9', '#AA00FF']],
    ['深紫色', 'Deep Purple', ['#EDE7F6', '#D1C4E9', '#B39DDB', '#9575CD', '#7E57C2', '#673AB7', '#5E35B1', '#512DA8', '#4527A0', '#311B92', '#B388FF', '#7C4DFF', '#651FFF', '#6200EA']],
    ['靛蓝色', 'Indigo', ['#E8EAF6', '#C5CAE9', '#9FA8DA', '#7986CB', '#5C6BC0', '#3F51B5', '#3949AB', '#303F9F', '#283593', '#1A237E', '#8C9EFF', '#536DFE', '#3D5AFE', '#304FFE']],
    ['蓝色', 'Blue', ['#E3F2FD', '#BBDEFB', '#90CAF9', '#64B5F6', '#42A5F5', '#2196F3', '#1E88E5', '#1976D2', '#1565C0', '#0D47A1', '#82B1FF', '#448AFF', '#2979FF', '#2962FF']],
    ['浅蓝色', 'Light Blue', ['#E1F5FE', '#B3E5FC', '#81D4FA', '#4FC3F7', '#29B6F6', '#03A9F4', '#039BE5', '#0288D1', '#0277BD', '#01579B', '#80D8FF', '#40C4FF', '#00B0FF', '#0091EA']],
    ['青色', 'Cyan', ['#E0F7FA', '#B2EBF2', '#80DEEA', '#4DD0E1', '#26C6DA', '#00BCD4', '#00ACC1', '#0097A7', '#00838F', '#006064', '#84FFFF', '#18FFFF', '#00E5FF', '#00B8D4']],
    ['蓝绿色', 'Teal', ['#E0F2F1', '#B2DFDB', '#80CBC4', '#4DB6AC', '#26A69A', '#009688', '#00897B', '#00796B', '#00695C', '#004D40', '#A7FFEB', '#64FFDA', '#1DE9B6', '#00BFA5']],
    ['绿色', 'Green', ['#E8F5E9', '#C8E6C9', '#A5D6A7', '#81C784', '#66BB6A', '#4CAF50', '#43A047', '#388E3C', '#2E7D32', '#1B5E20', '#B9F6CA', '#69F0AE', '#00E676', '#00C853']],
    ['浅绿色', 'Light Green', ['#F1F8E9', '#DCEDC8', '#C5E1A5', '#AED581', '#9CCC65', '#8BC34A', '#7CB342', '#689F38', '#558B2F', '#33691E', '#CCFF90', '#B2FF59', '#76FF03', '#64DD17']],
    ['石灰色', 'Lime', ['#F9FBE7', '#F0F4C3', '#E6EE9C', '#DCE775', '#D4E157', '#CDDC39', '#C0CA33', '#AFB42B', '#9E9D24', '#827717', '#F4FF81', '#EEFF41', '#C6FF00', '#AEEA00']],
    ['黄色', 'Yellow', ['#FFFDE7', '#FFF9C4', '#FFF59D', '#FFF176', '#FFEE58', '#FFEB3B', '#FDD835', '#FBC02D', '#F9A825', '#F57F17', '#FFFF8D', '#FFFF00', '#FFEA00', '#FFD600']],
    ['琥珀色', 'Amber', ['#FFF8E1', '#FFECB3', '#FFE082', '#FFD54F', '#FFCA28', '#FFC107', '#FFB300', '#FFA000', '#FF8F00', '#FF6F00', '#FFE57D', '#FFD740', '#FFC400', '#FFAB00']],
    ['橙色', 'Orange', ['#FFF3E0', '#FFE0B2', '#FFCC80', '#FFB74D', '#FFA726', '#FF9800', '#FB8C00', '#F57C00', '#EF6C00', '#E65100', '#FFD180', '#FFA040', '#FF9100', '#FF6D00']],
    ['深橙色', 'Deep Orange', ['#FBE9E7', '#FFCCBC', '#FFAB91', '#FF8A65', '#FF7043', '#FF5722', '#F4511E', '#E64A19', '#D84315', '#BF360C', '#FF9E80', '#FF6E40', '#FF3D00', '#DD2C00']],
    ['棕色', 'Brown', ['#EFEBE9', '#D7CCC8', '#BCAAA4', '#A1887F', '#8D6E63', '#795548', '#6D4C41', '#5D4037', '#4E342E', '#3E2723']],
    ['灰色', 'Grey', ['#FAFAFA', '#F5F5F5', '#EEEEEE', '#E0E0E0', '#BDBDBD', '#9E9E9E', '#757575', '#616161', '#424242', '#212121']],
    ['蓝灰色', 'Blue Grey', ['#ECEFF1', '#CFD8DC', '#B0BEC5', '#90A4AE', '#78909C', '#607D8B', '#546E7A', '#455A64', '#37474F', '#263238']],
  ].map(([name, en, hexes]) => ({
    name, english: en,
    shades: hexes.map((hex, i) => ({ name: ['50', '100', '200', '300', '400', '500', '600', '700', '800', '900', 'A100', 'A200', 'A400', 'A700'][i], hex })),
    mainHex: hexes[5],
  }));
  T.MD_FAMILIES = MD_FAMILIES;

  /* ── 二维码颜色预设（QrColors）：20 高饱和 + 4 浅蓝 ── */
  const QrColors = {
    VIVID: ['#F44336', '#E91E63', '#FF238E', '#9C27B0', '#673AB7', '#3F51B5', '#2196F3', '#03A9F4', '#00BCD4', '#009688', '#4CAF50', '#8BC34A', '#CDDC39', '#FFEB3B', '#FFC107', '#FF9800', '#795548', '#607D8B', '#9E9E9E', '#000000'],
    LIGHT: ['#E8F5FE', '#BBDEFB', '#90CAF9', '#64B5F6'],
  };
  T.QrColors = QrColors;

  /* ── 二维码解码（jsqr）：图片/相机帧 → 文本；解不出返回 null ── */
  let _jsqr = undefined;
  function loadJsqr() {
    if (_jsqr !== undefined) return _jsqr;
    let m = null;
    try { if (typeof require === 'function') m = require('jsqr'); } catch { /* 无 Node / 未安装 */ }
    _jsqr = m;
    return m;
  }
  const QrDecode = {
    decodeImageData(data, width, height) {
      const jsQR = loadJsqr();
      if (!jsQR) throw new Error('缺少 jsqr，二维码解码不可用');
      const r = jsQR(data, width, height);
      return r ? r.data : null;
    },
  };
  T.QrDecode = QrDecode;

  /* ── 简易画板（DrawBoard）：7 种笔、撤销/重做、马赛克 8×8 色块 ── */
  const DrawBoard = {
    MIN_WIDTH: 1, MAX_WIDTH: 80, DEFAULT_WIDTH: 6, MOSAIC_TILE_SIZE: 8,
    clampWidth(w) { return clamp(w, DrawBoard.MIN_WIDTH, DrawBoard.MAX_WIDTH); },
    addStroke(h, s) { return { done: [...h.done, s], undone: [] }; },
    undo(h) { return h.done.length ? { done: h.done.slice(0, -1), undone: [h.done[h.done.length - 1], ...h.undone] } : h; },
    redo(h) { return h.undone.length ? { done: [...h.done, h.undone[0]], undone: h.undone.slice(1) } : h; },
    clear() { return { done: [], undone: [] }; },
    shapeRect(a, b) { return { left: Math.min(a.x, b.x), top: Math.min(a.y, b.y), width: Math.abs(b.x - a.x), height: Math.abs(b.y - a.y) }; },
    circleRadius(c, p) { return Math.hypot(p.x - c.x, p.y - c.y); },
    mosaicPixel(x, y) { return ((Math.floor(x / 4) % 2) === (Math.floor(y / 4) % 2)) ? 0xE6FFFFFF : 0xE6EEEEEE; },
    isEmpty(strokes) { return strokes.every(s => !s.points.length); },
    eraserComposite() { return 'destination-out'; }, // 橡皮是真擦除（和安卓端 DST_OUT 一致），不是白色覆盖
  };
  T.DrawBoard = DrawBoard;

  /* ── 写字板（GridPaint + Brush）：米字格 8 条线；毛笔 w=base·exp(ln3.4·(-(0.6d+0.4prevD)))，d=0.008·距离 ── */
  const GridPaint = {
    GRID_COLOR: '#C4C4C4',
    gridLines() {
      return [
        { x1: 0, y1: 0, x2: 1, y2: 0, kind: 'BORDER' }, { x1: 1, y1: 0, x2: 1, y2: 1, kind: 'BORDER' },
        { x1: 1, y1: 1, x2: 0, y2: 1, kind: 'BORDER' }, { x1: 0, y1: 1, x2: 0, y2: 0, kind: 'BORDER' },
        { x1: 0, y1: 0, x2: 1, y2: 1, kind: 'DIAGONAL' }, { x1: 1, y1: 0, x2: 0, y2: 1, kind: 'DIAGONAL' },
        { x1: 0.5, y1: 0, x2: 0.5, y2: 1, kind: 'CROSS' }, { x1: 0, y1: 0.5, x2: 1, y2: 0.5, kind: 'CROSS' },
      ];
    },
    isEmpty(strokes) { return strokes.every(s => !s.length); },
  };
  const Brush = {
    FIRST_WIDTH_FACTOR: 0.7, BASE_WIDTH_DP: 15,
    distFactor(dist) { return 0.008 * dist; },
    velocityWidth(baseWidth, dist, prevD) {
      const d = Brush.distFactor(dist);
      return baseWidth * Math.exp(Math.log(3.4) * (-(0.6 * d + 0.4 * prevD)));
    },
    dabs(from, to, baseWidth) {
      const dist = Math.hypot(to.x - from.x, to.y - from.y);
      const divisor = baseWidth < 6 ? 2 : baseWidth > 60 ? 4 : 3;
      const steps = Math.floor(dist / divisor) + 1;
      const out = [];
      for (let k = 0; k <= steps; k++) {
        const t = k / steps, w = from.width + (to.width - from.width) * t;
        out.push({ x: from.x + (to.x - from.x) * t, y: from.y + (to.y - from.y) * t, rx: w / 4, ry: w / 2 });
      }
      return out;
    },
    strokeDabs(points, baseWidth) {
      if (!points.length) return [];
      if (points.length === 1) { const p = points[0]; return [{ x: p.x, y: p.y, rx: p.width / 4, ry: p.width / 2 }]; }
      const out = [];
      for (let i = 1; i < points.length; i++) out.push(...Brush.dabs(points[i - 1], points[i], baseWidth));
      return out;
    },
  };
  T.GridPaint = GridPaint; T.Brush = Brush;
  function layoutStrip(kinds, charPx, spacePx, maxWidthPx) {
    const placements = [];
    let x = 0, y = 0;
    const newRow = () => { x = 0; y += charPx; };
    kinds.forEach((kind, index) => {
      if (kind === 'NEWLINE') newRow();
      else if (kind === 'SPACE') { if (x > 0 && x + spacePx > maxWidthPx) newRow(); x += spacePx; }
      else { if (x > 0 && x + charPx > maxWidthPx) newRow(); placements.push({ index, x, y, size: charPx }); x += charPx; }
    });
    return { placements, width: maxWidthPx, height: kinds.length ? y + charPx : 0 };
  }
  T.layoutStrip = layoutStrip;
  function trimBounds(pixels, width, height, bg, padding) {
    let minX = width, minY = height, maxX = -1, maxY = -1;
    for (let row = 0; row < height; row++) for (let col = 0; col < width; col++) {
      if (pixels[row * width + col] !== bg) {
        if (col < minX) minX = col; if (col > maxX) maxX = col;
        if (row < minY) minY = row; if (row > maxY) maxY = row;
      }
    }
    if (maxX < 0) return null;
    return {
      left: clamp(minX - padding, 0, width), top: clamp(minY - padding, 0, height),
      right: clamp(maxX + 1 + padding, 0, width), bottom: clamp(maxY + 1 + padding, 0, height),
    };
  }
  T.trimBounds = trimBounds;

  /* ── 图片文字化（TextImage）：原图尺寸处理；行高=descent-ascent；字宽=首字宽；
   * 每格取中心点像素色，超界取边上最后一个像素；文字循环铺 ── */
  const TextImage = {
    cells(width, height, rowHeight, charWidth, textLength) {
      if (width <= 0 || height <= 0) throw new Error('宽高必须大于 0');
      if (rowHeight <= 0 || charWidth <= 0) throw new Error('行高和字宽必须大于 0');
      if (textLength <= 0) throw new Error('文字不能为空');
      const out = [];
      let index = 0;
      for (let y = 0; y < height; y += rowHeight) {
        for (let x = 0; x < width; x += charWidth) {
          let sx = Math.trunc(x + charWidth / 2), sy = Math.trunc(rowHeight / 2 + y);
          if (sx >= width) sx = width - 1;
          if (sy >= height) sy = height - 1;
          out.push({ x, y, sampleX: sx, sampleY: sy, charIndex: index % textLength });
          index++;
        }
      }
      return out;
    },
  };
  T.TextImage = TextImage;

  /* ── 网络：优先用 Node https/http 直连（渲染进程有 nodeIntegration，不受 CORS 限制，
   * 和安卓端 OkHttp 一个效果）；没有 Node 时退回 window.fetch ── */
  const UA_IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1';
  let _nodeHttp = null, _nodeHttps = null;
  try {
    if (typeof require === 'function') { _nodeHttp = require('http'); _nodeHttps = require('https'); }
  } catch { /* 非 Node 环境 */ }
  // 返回 {status, url, text, buf(Buffer/Uint8Array)}；跟随重定向最多 5 次
  function nodeFetch(url, opts = {}) {
    const headers = opts.headers || {}, timeoutMs = opts.timeoutMs || 15000;
    if (_nodeHttps) {
      return new Promise((resolve, reject) => {
        const doGet = (u, left) => {
          let parsed;
          try { parsed = new URL(u); } catch (e) { reject(new Error('网址格式不对')); return; }
          const lib = parsed.protocol === 'https:' ? _nodeHttps : _nodeHttp;
          const req = lib.request(parsed, { method: 'GET', headers, timeout: timeoutMs }, res => {
            const loc = res.headers.location;
            if (res.statusCode >= 300 && res.statusCode < 400 && loc && left > 0) {
              res.resume();
              doGet(new URL(loc, u).toString(), left - 1);
              return;
            }
            const chunks = [];
            res.on('data', c => chunks.push(c));
            res.on('end', () => {
              const buf = Buffer.concat(chunks);
              resolve({ status: res.statusCode, url: u, buf, text: buf.toString('utf8') });
            });
          });
          req.on('timeout', () => req.destroy(new Error('请求超时')));
          req.on('error', reject);
          req.end();
        };
        doGet(url, 5);
      });
    }
    return fetch(url, { headers, signal: AbortSignal.timeout(timeoutMs) }).then(async r => {
      const buf = new Uint8Array(await r.arrayBuffer());
      return { status: r.status, url: r.url, buf, text: new TextDecoder('utf-8').decode(buf) };
    });
  }
  T.nodeFetch = nodeFetch;
  const randHex = n => { let s = ''; const c = '0123456789abcdef'; for (let i = 0; i < n; i++) s += c[Math.floor(Math.random() * 16)]; return s; };

  /* ── 短网址（ShortenerEngine）：v.gd 官方 JSON 接口 + 自定义模板 ── */
  const Shortener = {
    SHORT_KEYS: ['shorturl', 'short_url', 'shortUrl', 'short', 'tiny_url', 'tinyurl', 'link', 'result', 'url'],
    async shorten(longUrl, alias, service, customTemplate) {
      if (service === 'VGD') {
        let u = 'https://v.gd/create.php?format=json&url=' + encodeURIComponent(longUrl);
        if (alias) u += '&shorturl=' + encodeURIComponent(alias);
        const r = await nodeFetch(u, { headers: { 'User-Agent': 'LANCast/1.0 (Windows; URL shortener)', Accept: 'application/json, text/plain, */*' } });
        return Shortener._parseVGd(r.status, r.text);
      }
      const tpl = String(customTemplate || '').trim();
      if (!tpl.includes('{url}')) throw new Error('自定义接口地址需要包含 {url} 占位符');
      if (!/^https:\/\//i.test(tpl)) throw new Error('自定义接口地址必须以 https:// 开头');
      const full = tpl.split('{url}').join(encodeURIComponent(longUrl)).split('{alias}').join(encodeURIComponent(alias || ''));
      const r = await nodeFetch(full, { headers: { 'User-Agent': 'LANCast/1.0 (Windows; URL shortener)', Accept: 'application/json, text/plain, */*' } });
      const found = Shortener._extractShort(r.text.trim(), longUrl);
      if (found) return found;
      if (r.status === 429) throw new Error('请求过于频繁，请稍后再试');
      throw new Error('无法从返回内容中识别出短链接（HTTP ' + r.status + '）');
    },
    _parseVGd(code, body) {
      let json = null;
      try { json = JSON.parse(body.trim()); } catch { /* 不是 JSON */ }
      if (json && typeof json === 'object') {
        const s = String(json.shorturl || '').trim();
        if (/^https?:\/\//.test(s)) return s;
        if (json.errorcode != null) {
          const msg = String(json.errormessage || '未知错误');
          if (+json.errorcode === 1) throw new Error('链接被服务拒绝：' + msg);
          if (+json.errorcode === 2) throw new Error('自定义后缀不可用（可能已被占用）：' + msg);
          if (+json.errorcode === 3) throw new Error('请求过于频繁，请等约 1 分钟再试');
          throw new Error(msg);
        }
      }
      throw new Error('服务返回异常（HTTP ' + code + '）');
    },
    _extractShort(text, longUrl) {
      if (!text) return null;
      if (/^https?:\/\//.test(text) && text !== longUrl) return text;
      let root = null;
      try { root = JSON.parse(text); } catch { return null; }
      return Shortener._findShort(root, longUrl, 0);
    },
    _findShort(node, longUrl, depth) {
      if (depth > 3 || !node || typeof node !== 'object') return null;
      if (Array.isArray(node)) {
        for (const child of node) { const r = Shortener._findShort(child, longUrl, depth + 1); if (r) return r; }
        return null;
      }
      for (const key of Shortener.SHORT_KEYS) {
        const v = node[key];
        if (typeof v === 'string') { const s = v.trim(); if (/^https?:\/\//.test(s) && s !== longUrl) return s; }
      }
      for (const key in node) {
        const child = node[key];
        if (child && typeof child === 'object') { const r = Shortener._findShort(child, longUrl, depth + 1); if (r) return r; }
      }
      return null;
    },
  };
  T.Shortener = Shortener;

  const MORI_MOBILE_UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 16_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.5 Mobile/15E148 Safari/604.1';
  const MORI_DESKTOP_UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36';

  /* ── 视图解析（VideoResolver）：和安卓端 video/Resolver.kt + MoriDouyinParser.kt + KuaishouParser.kt 同流程 ──
   * 抖音：短链解析 → 作品 id 提取 → 公开 iteminfo 接口 → 移动端页面 SSR 回退 → 桌面端回退；无签名逻辑。
   * 快手：落地页 window.INIT_STATE 解析（带 did/didv Cookie + 宽松 JSON），失败时在 HTML 里抠字段。
   * Txt.extractUrl/jsonLoose/jsonUnescape/unescapeUrl、Json.kt 的 jget/jstr/jlong 也按安卓端原文移植。 ── */
  const VideoResolver = {
    // ── Txt.kt ──
    extractUrl(text) {
      const m = /https?:\/\/[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+/.exec(String(text || ''));
      if (!m) return null;
      let u = m[0];
      while (u.length && ".,;:!?)]}'\"".includes(u[u.length - 1])) u = u.slice(0, -1);
      return u.length > 8 ? u : null;
    },
    jsonLoose(s) { return String(s).replace(/\bundefined\b/g, 'null'); },
    jsonUnescape(s) {
      try { return JSON.parse('{"v":"' + s + '"}').v; } catch { return VideoResolver.unescapeUrl(s); }
    },
    unescapeUrl(s) { return String(s).split('\\u002F').join('/').split('\\u0026').join('&').split('\\/').join('/'); },
    // ── Json.kt：按 "a.b.0.c" 路径取值；缺失或为 JSON null 时返回 null ──
    jget(root, path) {
      let cur = root;
      for (const part of String(path).split('.')) {
        if (cur === null || typeof cur !== 'object') return null;
        if (Array.isArray(cur)) {
          const i = /^-?\d+$/.test(part) ? parseInt(part, 10) : NaN;
          if (Number.isNaN(i) || i < 0 || i >= cur.length) return null;
          cur = cur[i];
        } else {
          if (!Object.prototype.hasOwnProperty.call(cur, part)) return null;
          cur = cur[part];
        }
        if (cur === null) return null;
      }
      return cur;
    },
    jstr(root, path) {
      const v = VideoResolver.jget(root, path);
      if (v === null || v === undefined) return '';
      return typeof v === 'string' ? v : String(v);
    },
    jlong(root, path, def = 0) {
      const v = VideoResolver.jget(root, path);
      if (typeof v === 'number') return Math.trunc(v);
      if (typeof v === 'string') { const n = parseInt(v, 10); return Number.isNaN(n) ? def : n; }
      return def;
    },
    // ── SiteParser.kt ──
    hostOf(url) {
      try { return new URL(url).hostname.toLowerCase(); } catch { return ''; }
    },
    hostIs(url, ...domains) {
      const h = VideoResolver.hostOf(url);
      return domains.some(d => h === d || h.endsWith('.' + d));
    },
    looksLikeVideoLink(input) {
      const url = VideoResolver.extractUrl(input);
      if (!url) return false;
      return VideoResolver.hostIs(url, 'douyin.com', 'iesdouyin.com', 'amemv.com') ||
        VideoResolver.hostIs(url, 'kuaishou.com', 'chenzhongtech.com', 'gifshow.com');
    },
    // ── MoriDouyinParser ──
    MOBILE_HEADERS: {
      'User-Agent': MORI_MOBILE_UA,
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8',
      'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8',
    },
    API_HEADERS: { 'User-Agent': MORI_MOBILE_UA, Accept: 'application/json' },
    DESKTOP_HEADERS: {
      'User-Agent': MORI_DESKTOP_UA,
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8',
    },
    DOWNLOAD_HEADERS: { 'User-Agent': MORI_MOBILE_UA, Referer: 'https://www.douyin.com/' },
    cleanUrl(input) {
      const extracted = VideoResolver.extractUrl(input) || String(input || '').trim();
      try {
        const u = new URL(extracted);
        const parts = u.search ? u.search.slice(1).split('&') : [];
        const trackers = new Set(['igsh', 'utm_source', 'utm_medium', 'utm_campaign', 'utm_term', 'utm_content', 's', 't', 'si', 'feature']);
        const hasRetained = parts.some(p => { const k = p.split('=')[0].toLowerCase(); return k === 'id' || k === 'story_fbid'; });
        const retained = hasRetained ? parts.filter(p => !trackers.has(p.split('=')[0].toLowerCase())) : [];
        const query = retained.length ? '?' + retained.join('&') : '';
        const port = u.port ? ':' + u.port : '';
        let path = u.pathname;
        if (!query && path.endsWith('/')) path = path.slice(0, -1);
        return u.protocol.toLowerCase() + '//' + u.hostname.toLowerCase() + port + path + query;
      } catch {
        return extracted.split('?')[0].replace(/\/+$/, '');
      }
    },
    workId(value) {
      if (value == null || String(value).trim() === '') return null;
      const s = String(value);
      const pats = [
        /(?:video|note|share\/(?:video|slides))\b[\/?](\d{15,22})/i,
        /(?:modal_id|group_id|aweme_id)=(\d{15,22})/i,
        /\/(\d{18,20})\b/,
      ];
      for (const p of pats) { const m = p.exec(s); if (m) return m[1]; }
      return null;
    },
    isSlides(url) { return String(url || '').toLowerCase().includes('/share/slides/'); },
    shareVideoUrl(id) { return 'https://www.iesdouyin.com/share/video/' + id + '/'; },
    trustedFinalUrl(url) {
      let host = '';
      try { host = new URL(url).hostname.toLowerCase(); } catch { return null; }
      return (host === 'douyin.com' || host.endsWith('.douyin.com') ||
        host === 'iesdouyin.com' || host.endsWith('.iesdouyin.com') || host.endsWith('.amemv.com')) ? url : null;
    },
    resolvedTargetUrl(currentUrl, responseUrl) {
      return VideoResolver.trustedFinalUrl(responseUrl) || currentUrl;
    },
    moriHeaders(url, headers = {}) {
      const defaults = {};
      try { const u = new URL(url); defaults.Referer = u.protocol + '//' + u.hostname + '/'; } catch { /* 无 Referer */ }
      defaults['Accept-Language'] = 'en-US,en;q=0.9,id;q=0.8';
      defaults['Sec-Fetch-Dest'] = 'empty';
      defaults['Sec-Fetch-Mode'] = 'cors';
      for (const k of Object.keys(defaults)) if (k in headers) delete defaults[k];
      return { ...defaults, ...headers };
    },
    async requestPage(url, headers) {
      try {
        const r = await nodeFetch(url, { headers: VideoResolver.moriHeaders(url, headers) });
        if (!VideoResolver.trustedFinalUrl(r.url)) return null;
        return { url: r.url, body: r.text };
      } catch { return null; }
    },
    async fetchItemInfo(id) {
      try {
        const r = await nodeFetch('https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/?item_ids=' + id, {
          headers: VideoResolver.moriHeaders('https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/', VideoResolver.API_HEADERS),
        });
        if (r.status < 200 || r.status > 299 || !r.text.trim()) return null;
        return VideoResolver.findItem(JSON.parse(r.text));
      } catch { return null; }
    },
    extractItem(html) {
      const markers = ['window._ROUTER_DATA =', 'window._SSR_DATA =', 'window._RENDER_DATA =', 'window.__INIT_PROPS__ =', 'window.SSR_HYDRATED_DATA ='];
      for (const marker of markers) {
        const at = html.indexOf(marker);
        if (at < 0) continue;
        let raw = html.slice(at + marker.length).trimStart();
        if (raw.startsWith('"')) {
          const end = VideoResolver.quotedEnd(raw);
          if (end > 1) {
            const quoted = raw.slice(0, end);
            try { raw = JSON.parse('{"v":' + quoted + '}').v; } catch { /* 保持原样 */ }
          }
        }
        if (/^%7B/i.test(raw)) {
          try { raw = decodeURIComponent(raw.replace(/\+/g, ' ')); } catch { /* 保持原样 */ }
        }
        const json = VideoResolver.balancedObject(raw);
        if (!json) continue;
        let root = null;
        try { root = JSON.parse(VideoResolver.jsonLoose(json)); } catch { continue; }
        const item = VideoResolver.findItem(root);
        if (item) return item;
      }
      return null;
    },
    quotedEnd(text) {
      let escaped = false;
      for (let i = 1; i < text.length; i++) {
        const c = text[i];
        if (escaped) escaped = false;
        else if (c === '\\') escaped = true;
        else if (c === '"') return i + 1;
      }
      return -1;
    },
    balancedObject(text) {
      const start = text.indexOf('{');
      if (start < 0) return null;
      let depth = 0, inString = false, quote = '', escaped = false;
      for (let i = start; i < text.length; i++) {
        const c = text[i];
        if (inString) {
          if (escaped) escaped = false;
          else if (c === '\\') escaped = true;
          else if (c === quote) inString = false;
        } else if (c === '"' || c === "'") { inString = true; quote = c; }
        else if (c === '{') depth++;
        else if (c === '}') { depth--; if (depth === 0) return text.slice(start, i + 1); }
      }
      return null;
    },
    findItem(root) { // Mori 选作品：loaderData.videoInfoRes、aweme.detail、item_list、aweme_detail
      if (!root || typeof root !== 'object') return null;
      const loader = root.loaderData;
      if (loader && typeof loader === 'object') {
        for (const k of Object.keys(loader)) {
          const page = loader[k];
          if (!page || typeof page !== 'object') continue;
          const info = page.videoInfoRes;
          if (!info || typeof info !== 'object') continue;
          const item = VideoResolver.firstItem(info.item_list);
          if (item) return item;
        }
      }
      const detail = root.aweme && root.aweme.detail;
      if (detail && typeof detail === 'object' && Object.keys(detail).length) return detail;
      const item = VideoResolver.firstItem(root.item_list);
      if (item) return item;
      const ad = root.aweme_detail;
      if (ad && typeof ad === 'object' && Object.keys(ad).length) return ad;
      return null;
    },
    firstItem(items) {
      if (!Array.isArray(items) || !items.length) return null;
      const it = items[0];
      return it && typeof it === 'object' && Object.keys(it).length ? it : null;
    },
    buildResult(item, id, sourceUrl) {
      const video = item.video && typeof item.video === 'object' ? item.video : null;
      const images = Array.isArray(item.images) ? item.images : null;
      const imageUrls = [];
      if (images) {
        for (const im of images) {
          if (!im || typeof im !== 'object') continue;
          const url = VideoResolver.firstUrl(im.url_list) || VideoResolver.firstUrl(im.download_url_list);
          if (!url) continue;
          const n = VideoResolver.normalizeUrl(url);
          if (n) imageUrls.push(n);
        }
      }
      const options = [];
      if (imageUrls.length) {
        imageUrls.forEach((url, i) => options.push({ label: '图片 ' + (i + 1), kind: 'image', url, ext: VideoResolver.imageExtension(url), headers: VideoResolver.DOWNLOAD_HEADERS, index: i + 1 }));
      } else {
        const rawPlay = VideoResolver.firstUrl(video && video.play_addr && video.play_addr.url_list) ||
          VideoResolver.firstUrl(video && video.download_addr && video.download_addr.url_list);
        if (!rawPlay) throw new Error('Mori 返回的抖音作品没有视频地址');
        const play = VideoResolver.normalizeUrl(rawPlay);
        if (!play) throw new Error('抖音视频地址格式无效');
        const playNoWm = play.split('playwm').join('play');
        const videoId = VideoResolver.queryValue(playNoWm, 'video_id');
        const clean = videoId ? 'https://aweme.snssdk.com/aweme/v1/play/?video_id=' + videoId : playNoWm;
        options.push({ label: '无水印 MP4', kind: 'video', url: clean, ext: 'mp4', headers: VideoResolver.DOWNLOAD_HEADERS });
        const music = item.music && item.music.play_url;
        const musicUrl = VideoResolver.firstUrl(music && music.url_list) ||
          (music && typeof music.uri === 'string' && music.uri.startsWith('http') ? music.uri : null);
        const nm = VideoResolver.normalizeUrl(musicUrl);
        if (nm) options.push({ label: '背景音乐 MP3', kind: 'audio', url: nm, ext: 'mp3', headers: VideoResolver.DOWNLOAD_HEADERS });
      }
      if (!options.length) throw new Error('Mori 没有找到可下载的抖音媒体');
      const title = (item.desc && String(item.desc).trim()) ||
        (item.share_info && item.share_info.share_desc && String(item.share_info.share_desc).trim()) ||
        ('抖音作品' + String(id).slice(-6));
      const author = (item.author && item.author.nickname && String(item.author.nickname).trim()) || '抖音作者';
      const cover = VideoResolver.normalizeUrl(VideoResolver.firstUrl(video && video.cover && video.cover.url_list) || imageUrls[0] || null);
      const dur = VideoResolver.jlong(video, 'duration');
      return {
        site: '抖音', title, author, cover: cover || null,
        durationSec: dur > 1000 ? Math.floor(dur / 1000) : dur,
        sourceUrl, options, workId: id,
      };
    },
    firstUrl(array) {
      if (!Array.isArray(array)) return null;
      for (const u of array) if (typeof u === 'string' && u.trim() && u !== 'null') return u;
      return null;
    },
    normalizeUrl(url) {
      if (url == null) return null;
      let s = String(url).trim();
      if (!s) return null;
      if (s.startsWith('//')) s = 'https:' + s;
      else if (s.startsWith('http://')) s = 'https://' + s.slice(7);
      return s.startsWith('https://') ? s : null;
    },
    imageExtension(url) {
      const m = /\.(jpg|jpeg|png|webp|gif)(?:$|\?)/i.exec(String(url || ''));
      if (!m) return 'jpg';
      const ext = m[1].toLowerCase();
      return ext === 'jpeg' ? 'jpg' : ext;
    },
    queryValue(url, name) {
      try {
        const q = new URL(url).search;
        if (!q) return null;
        for (const part of q.slice(1).split('&')) {
          const eq = part.indexOf('=');
          const key = eq < 0 ? part : part.slice(0, eq);
          if (key === name) return eq < 0 ? '' : part.slice(eq + 1);
        }
        return null;
      } catch { return null; }
    },
    async parse(url) {
      const sourceUrl = VideoResolver.extractUrl(url) || String(url).trim();
      let lastError = null;
      for (let attempt = 0; attempt < 2; attempt++) {
        try { return await VideoResolver.parseOnce(sourceUrl); }
        catch (e) { lastError = e; if (attempt === 0) await new Promise(r => setTimeout(r, 400)); }
      }
      throw new Error(lastError && lastError.message ? lastError.message : 'Mori 抖音解析失败');
    },
    async parseOnce(sourceUrl) {
      let targetUrl = VideoResolver.cleanUrl(sourceUrl);
      if (/v\.douyin\.com/i.test(targetUrl)) {
        const redirectPage = await VideoResolver.requestPage(targetUrl, VideoResolver.MOBILE_HEADERS);
        if (redirectPage) targetUrl = VideoResolver.cleanUrl(VideoResolver.resolvedTargetUrl(targetUrl, redirectPage.url));
      }
      let id = VideoResolver.workId(targetUrl) || VideoResolver.workId(sourceUrl);
      if (id && VideoResolver.isSlides(targetUrl)) targetUrl = VideoResolver.shareVideoUrl(id);
      let sawEmptyApi = false;
      if (id) {
        const item = await VideoResolver.fetchItemInfo(id);
        if (item) return VideoResolver.buildResult(item, id, sourceUrl);
        sawEmptyApi = true;
      }
      const mobilePage = await VideoResolver.requestPage(targetUrl, VideoResolver.MOBILE_HEADERS);
      if (mobilePage) {
        const finalUrl = VideoResolver.cleanUrl(VideoResolver.trustedFinalUrl(mobilePage.url) || targetUrl);
        if (!id) id = VideoResolver.workId(finalUrl);
        if (id) {
          if (VideoResolver.isSlides(targetUrl) || VideoResolver.isSlides(finalUrl)) {
            targetUrl = VideoResolver.shareVideoUrl(id);
            const slidesVideo = await VideoResolver.requestPage(targetUrl, VideoResolver.MOBILE_HEADERS);
            if (slidesVideo) {
              const item = VideoResolver.extractItem(slidesVideo.body);
              if (item) return VideoResolver.buildResult(item, id, sourceUrl);
            }
          }
          const item = await VideoResolver.fetchItemInfo(id);
          if (item) return VideoResolver.buildResult(item, id, sourceUrl);
          sawEmptyApi = true;
        }
        const item = VideoResolver.extractItem(mobilePage.body);
        if (item) return VideoResolver.buildResult(item, id || VideoResolver.workId(finalUrl) || '', sourceUrl);
      }
      const fallbackPage = await VideoResolver.requestPage(targetUrl, VideoResolver.DESKTOP_HEADERS);
      if (fallbackPage) {
        const finalUrl = VideoResolver.trustedFinalUrl(fallbackPage.url) || targetUrl;
        if (!id) id = VideoResolver.workId(finalUrl);
        const fromPage = VideoResolver.extractItem(fallbackPage.body);
        if (fromPage) return VideoResolver.buildResult(fromPage, id || VideoResolver.workId(finalUrl) || '', sourceUrl);
        if (id) {
          if (VideoResolver.isSlides(targetUrl) || VideoResolver.isSlides(finalUrl)) {
            const slidesVideo = await VideoResolver.requestPage(VideoResolver.shareVideoUrl(id), VideoResolver.DESKTOP_HEADERS);
            if (slidesVideo) {
              const item = VideoResolver.extractItem(slidesVideo.body);
              if (item) return VideoResolver.buildResult(item, id, sourceUrl);
            }
          }
          const item = await VideoResolver.fetchItemInfo(id);
          if (item) return VideoResolver.buildResult(item, id, sourceUrl);
          sawEmptyApi = true;
        }
      }
      const detail = !id ? '无法从抖音链接或页面识别作品 ID'
        : sawEmptyApi ? '抖音 iteminfo 接口未返回作品数据，页面 SSR 中也没有可用作品'
        : 'Mori 未能从抖音页面找到作品数据';
      throw new Error(detail + '。作品可能已删除/私密，或抖音风控/接口结构已变化。');
    },
    // ── KuaishouParser ──
    async _kuaishou(url) {
      const hdr = {
        'User-Agent': UA_IPHONE,
        Cookie: 'did=web_' + randHex(32) + '; didv=' + Date.now(),
        Referer: 'https://www.kuaishou.com/',
      };
      const html = (await nodeFetch(url, { headers: hdr })).text;
      let title = '', author = '', cover = null, video = null, dur = 0;
      const images = [];
      const m = /window\.INIT_STATE\s*=\s*(\{[\s\S]*?\})\s*<\/script>/.exec(html);
      if (m) {
        let root = null;
        try { root = JSON.parse(VideoResolver.jsonLoose(m[1])); } catch { /* 走兜底 */ }
        if (root) {
          for (const k of Object.keys(root)) {
            const v = root[k];
            if (!v || typeof v !== 'object') continue;
            const photo = v.photo;
            if (!photo || typeof photo !== 'object') continue;
            title = VideoResolver.jstr(photo, 'caption');
            author = VideoResolver.jstr(photo, 'userName');
            const cv = VideoResolver.jstr(photo, 'coverUrls.0.url');
            cover = cv ? cv : null;
            const mv = VideoResolver.jstr(photo, 'mainMvUrls.0.url');
            video = mv ? mv : null;
            dur = Math.trunc(VideoResolver.jlong(photo, 'duration') / 1000);
            const atlas = (v.atlas && typeof v.atlas === 'object') ? v.atlas
              : VideoResolver.jget(photo, 'atlas') || VideoResolver.jget(photo, 'ext_params.atlas');
            if (atlas && typeof atlas === 'object') {
              const list = Array.isArray(atlas.list) ? atlas.list.filter(x => typeof x === 'string') : [];
              let cdn = VideoResolver.jstr(atlas, 'cdn.0');
              if (!cdn) cdn = VideoResolver.jstr(atlas, 'cdnList.0.cdn');
              if (cdn) for (const p of list) images.push('https://' + cdn + p);
            }
            break;
          }
        }
      }
      if (!video && !images.length) { // 兜底：直接在 HTML 里抠字段
        const pu = /"(?:photoUrl|srcNoMark|mp4Url)"\s*:\s*"(.*?)"/.exec(html);
        if (pu) video = VideoResolver.unescapeUrl(pu[1]);
        if (!title) {
          const cap = /"caption"\s*:\s*"(.*?)"/.exec(html);
          if (cap) title = VideoResolver.jsonUnescape(cap[1]);
        }
      }
      if (!video && !images.length) throw new Error('快手页面没有返回视频数据（可能触发了风控验证，换个网络或稍后再试）');
      const dl = { 'User-Agent': UA_IPHONE, Referer: 'https://www.kuaishou.com/' };
      const opts = [];
      if (video) opts.push({ label: '无水印原画', kind: 'video', url: video, ext: 'mp4', headers: dl });
      images.forEach((u, i) => opts.push({ label: '图片 ' + (i + 1), kind: 'image', url: u, ext: 'jpg', headers: dl, index: i + 1 }));
      return { site: '快手', title: title || '快手作品', author, cover, durationSec: dur, sourceUrl: url, options: opts };
    },
    // ── Resolver.kt ──
    async resolve(input) {
      const url = VideoResolver.extractUrl(input);
      if (!url) throw new Error('没有找到链接：请粘贴抖音或快手分享文案/视频链接');
      let parser = null;
      if (VideoResolver.hostIs(url, 'douyin.com', 'iesdouyin.com', 'amemv.com')) parser = 'douyin';
      else if (VideoResolver.hostIs(url, 'kuaishou.com', 'chenzhongtech.com', 'gifshow.com')) parser = 'kuaishou';
      if (!parser) throw new Error('目前仅支持抖音和快手链接');
      try {
        return parser === 'douyin' ? await VideoResolver.parse(url) : await VideoResolver._kuaishou(url);
      } catch (e) {
        throw new Error((parser === 'douyin' ? '抖音' : '快手') + '：' + (e.message || e));
      }
    },
    // 带请求头下载一个直链，返回 Blob（走 Node 直连，不受 CORS 限制）
    async download(option) {
      const r = await nodeFetch(option.url, { headers: option.headers || { 'User-Agent': UA_IPHONE }, timeoutMs: 60000 });
      if (r.status < 200 || r.status >= 300) throw new Error('下载失败（HTTP ' + r.status + '）');
      const buf = Buffer.isBuffer(r.buf) ? r.buf : Buffer.from(r.buf);
      return new Blob([buf], { type: option.kind === 'video' ? 'video/mp4' : option.kind === 'audio' ? 'audio/mpeg' : 'image/jpeg' });
    },
  };
  T.VideoResolver = VideoResolver;

  /* ── 图片处理尺寸守卫（fitSize）：纯函数，供三件套和测试用 ──
   * 严格无损：永远返回原尺寸，不再降采样（maxSide 参数保留兼容，不再生效）。 */
  const fitSize = (w, h, maxSide = 2048) => {
    return { w, h, downsampled: false };
  };
  T.fitSize = fitSize;

  /* ── 工具注册表（分类顺序 = 安卓端 ZTool 列表的五类；放纯逻辑区，Node 测试也能读到） ── */
  const CATS = ['图片处理', '设计配色', '文本处理', '休闲娱乐', '常用工具'];
  const TOOLS = [
    { id: 'image-stitch', cat: '图片处理', emoji: '🧩', title: '图片拼接' },
    { id: 'watermark', cat: '图片处理', emoji: '💧', title: '图片水印' },
    { id: 'mirage', cat: '图片处理', emoji: '👻', title: '隐藏图制作' },
    { id: 'blur', cat: '图片处理', emoji: '🌫️', title: '高斯模糊' },
    { id: 'round-pic', cat: '图片处理', emoji: '▢', title: '圆角图片制作' },
    { id: 'sketch', cat: '图片处理', emoji: '✏️', title: '图片转素描' },
    { id: 'solid-color', cat: '图片处理', emoji: '🎨', title: '纯色图制作' },
    { id: 'text-image', cat: '图片处理', emoji: '🔤', title: '图片文字化' },
    { id: 'argb', cat: '设计配色', emoji: '🎛️', title: 'Argb配色' },
    { id: 'gradient', cat: '设计配色', emoji: '🌈', title: '渐变色调色' },
    { id: 'image-color', cat: '设计配色', emoji: '🖼️', title: '图片主题色' },
    { id: 'md-color', cat: '设计配色', emoji: '🎨', title: 'MD配色参考' },
    { id: 'web-code', cat: '设计配色', emoji: '🌐', title: '网页源码获取' },
    { id: 'number-script', cat: '文本处理', emoji: '¹²³', title: '数字上下标' },
    { id: 'morse', cat: '文本处理', emoji: '📻', title: '摩斯电码' },
    { id: 'rc4', cat: '文本处理', emoji: '🔐', title: 'Rc4加解密' },
    { id: 'base64', cat: '文本处理', emoji: '🔤', title: 'Base64加解密' },
    { id: 'special-text', cat: '文本处理', emoji: '✨', title: '特殊文本生成' },
    { id: 'grid-paint', cat: '休闲娱乐', emoji: '🖌️', title: '写字板' },
    { id: 'draw-board', cat: '休闲娱乐', emoji: '🖍️', title: '简易画板' },
    { id: 'qrcode', cat: '常用工具', emoji: '🔲', title: '链接二维码互转' },
    { id: 'medialink', cat: '常用工具', emoji: '🖼️', title: '图片转链接' },
    { id: 'shorturl', cat: '常用工具', emoji: '🔗', title: '短网址' },
    { id: 'video', cat: '常用工具', emoji: '▶️', title: '视图解析' },
  ];
  T.TOOLS = TOOLS;

  /* ══════════ 浏览器 UI（只有 document 时执行） ══════════ */
  if (typeof document !== 'undefined') {
    const $ = s => document.querySelector(s);
    const showToast = msg => { try { if (typeof toast === 'function') toast(msg); } catch { /* 无 toast 时静默 */ } };
    const esc = s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
    let _electron = null;
    try { if (typeof require === 'function') _electron = require('electron'); } catch { /* 无 Electron */ }
    async function copyText(t) {
      try { await navigator.clipboard.writeText(t); showToast('已复制'); return; } catch { /* 继续走兜底 */ }
      try {
        if (_electron && _electron.clipboard) { _electron.clipboard.writeText(t); showToast('已复制'); return; }
      } catch { /* 继续 */ }
      const ta = document.createElement('textarea');
      ta.value = t; document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); showToast('已复制'); } catch { showToast('复制失败，请手动选择复制'); }
      ta.remove();
    }
    function openExternal(url) {
      try {
        if (_electron && _electron.shell) { _electron.shell.openExternal(url); return; }
      } catch { /* 兜底 */ }
      window.open(url, '_blank');
    }
    function saveBlob(blob, name) {
      const a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = name;
      document.body.appendChild(a); a.click();
      setTimeout(() => { URL.revokeObjectURL(a.href); a.remove(); }, 500);
    }
    function saveCanvas(canvas, name) {
      canvas.toBlob(b => { if (b) { saveBlob(b, name); showToast('已保存'); } else showToast('保存失败'); }, 'image/png');
    }
    function showErr(area, msg) { // 结果区行内报错：干净的红边提示，不弹 toast
      area.innerHTML = `<div class="tpErr">${esc(msg)}</div>`;
    }
    async function withBusy(btn, busyText, fn) { // 耗时操作：禁用按钮 +“处理中…”+ 让出事件循环后再算重活
      const old = btn.textContent;
      btn.disabled = true; btn.textContent = busyText;
      try { await new Promise(r => setTimeout(r, 30)); return await fn(); }
      finally { btn.disabled = false; btn.textContent = old; }
    }
    function loadImgFile(file) {
      return new Promise((resolve, reject) => {
        const url = URL.createObjectURL(file);
        const img = new Image();
        img.onload = () => { URL.revokeObjectURL(url); resolve(img); };
        img.onerror = () => { URL.revokeObjectURL(url); reject(new Error('这张图片读不出来')); };
        img.src = url;
      });
    }
    function fitImgToCanvas(img) { // 严格无损：原尺寸画到画布上，不再降采样
      const c = document.createElement('canvas');
      c.width = Math.max(1, img.naturalWidth); c.height = Math.max(1, img.naturalHeight);
      c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
      return c;
    }
    function imgToCanvas(img, maxSide) { // 严格无损：缩放恒为 1，原尺寸处理（maxSide 参数保留兼容，不再生效）
      const w = Math.max(1, img.naturalWidth), h = Math.max(1, img.naturalHeight);
      const c = document.createElement('canvas');
      c.width = w; c.height = h;
      c.getContext('2d').drawImage(img, 0, 0, w, h);
      return c;
    }
    function canvasToArgb(canvas) {
      const ctx = canvas.getContext('2d');
      const d = ctx.getImageData(0, 0, canvas.width, canvas.height).data;
      const out = new Int32Array(canvas.width * canvas.height);
      for (let i = 0; i < out.length; i++) {
        const a = d[i * 4 + 3], r = d[i * 4], g = d[i * 4 + 1], b = d[i * 4 + 2];
        out[i] = (a << 24) | (r << 16) | (g << 8) | b;
      }
      return out;
    }
    function argbToCanvas(argb, w, h) {
      const c = document.createElement('canvas');
      c.width = w; c.height = h;
      const ctx = c.getContext('2d');
      const img = ctx.createImageData(w, h);
      for (let i = 0; i < argb.length; i++) {
        const px = argb[i];
        img.data[i * 4] = (px >> 16) & 0xFF; img.data[i * 4 + 1] = (px >> 8) & 0xFF;
        img.data[i * 4 + 2] = px & 0xFF; img.data[i * 4 + 3] = px >>> 24;
      }
      ctx.putImageData(img, 0, 0);
      return c;
    }
    const stamp = () => { const d = new Date(); return String(d.getFullYear()).slice(2) + String(d.getMonth() + 1).padStart(2, '0') + String(d.getDate()).padStart(2, '0') + '_' + String(d.getHours()).padStart(2, '0') + String(d.getMinutes()).padStart(2, '0'); };
    // 小部件：输出框 + 复制按钮
    const outBox = (id, text) => `<div class="tpRow"><div class="tpOut" id="${id}" style="flex:1">${esc(text)}</div><button data-copy="${id}">复制</button></div>`;
    function bindCopy(scope) {
      scope.querySelectorAll('[data-copy]').forEach(b => {
        b.onclick = () => { const el = scope.querySelector('#' + b.getAttribute('data-copy')); if (el) copyText(el.textContent); };
      });
    }
    const fileRow = (id, label, multiple) => `<div class="tpRow"><label>${label}</label><input id="${id}" type="file" accept="image/*"${multiple ? ' multiple' : ''}></div>`;
    const sliderRow = (id, label, min, max, step, val, unit) =>
      `<div class="tpRow"><label>${label}</label><input id="${id}" type="range" min="${min}" max="${max}" step="${step}" value="${val}" style="flex:1"><span id="${id}V" style="width:64px;text-align:right">${val}${unit || ''}</span></div>`;
    function bindSlider(scope, id, fmt) {
      const s = scope.querySelector('#' + id), v = scope.querySelector('#' + id + 'V');
      if (!s) return;
      s.oninput = () => { if (v) v.textContent = fmt ? fmt(+s.value) : s.value; };
    }

    /* ── 页面切换（和聊天页一个做法：hidden 切换） ── */
    function cleanupToolPanel() { // 面板切走时收尾（比如关掉扫码摄像头）
      if (typeof T._toolCleanup === 'function') { try { T._toolCleanup(); } catch { /* 忽略 */ } T._toolCleanup = null; }
    }
    function showToolList() {
      cleanupToolPanel();
      $('#toolPanel').hidden = true;
      $('#toolCats').hidden = false;
    }
    function openTools() {
      $('#home').hidden = true;
      const chat = $('#chat'); if (chat) chat.hidden = true;
      const viewer = $('#viewer'); if (viewer) viewer.hidden = true;
      $('#tools').hidden = false;
      showToolList();
    }
    function closeTools() {
      cleanupToolPanel();
      $('#tools').hidden = true;
      $('#home').hidden = false;
    }
    function openTool(id) {
      const tool = TOOLS.find(t => t.id === id);
      if (!tool) return;
      cleanupToolPanel();
      $('#toolCats').hidden = true;
      const panel = $('#toolPanel');
      panel.hidden = false;
      panel.innerHTML = `<div class="tpHead"><button id="tpBack">← 返回工具栏</button><b>${tool.emoji} ${tool.title}</b></div><div class="tpBody"></div>`;
      panel.querySelector('#tpBack').onclick = showToolList;
      const body = panel.querySelector('.tpBody');
      try { RENDER[id](body); } catch (e) { body.innerHTML = `<div class="warnNote">这个工具打不开：${esc(e.message || e)}</div>`; }
      panel.scrollIntoView();
    }
    function buildToolCats() {
      const wrap = $('#toolCats');
      if (!wrap) return;
      wrap.innerHTML = CATS.map(cat => {
        const list = TOOLS.filter(t => t.cat === cat);
        return `<div class="toolCat"><h3>${cat}</h3><div class="toolGrid">${list.map(t =>
          `<button class="toolBtn" data-tool="${t.id}"><span class="ic">${t.emoji}</span><span>${t.title}</span></button>`).join('')}</div></div>`;
      }).join('');
      wrap.querySelectorAll('[data-tool]').forEach(b => { b.onclick = () => openTool(b.getAttribute('data-tool')); });
    }
    // 首页 h1 的按钮 + 工具页返回键（页面加载后绑定）
    function initToolsPage() {
      const openBtn = $('#openTools');
      if (openBtn) openBtn.onclick = openTools;
      const backBtn = $('#toolsBack');
      if (backBtn) backBtn.onclick = closeTools;
      buildToolCats();
    }
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', initToolsPage);
    else initToolsPage();
    T.openTools = openTools; T.closeTools = closeTools; T.openTool = openTool;

    /* ── 各工具面板 ── */
    const RENDER = {};
    function resultArea(body, id) {
      const d = document.createElement('div');
      d.id = id;
      d.className = 'tpResult';
      body.appendChild(d);
      return d;
    }
    function showCanvasResult(area, canvas, name) {
      area.innerHTML = '';
      const prev = canvas.cloneNode(false);
      prev.width = canvas.width; prev.height = canvas.height;
      prev.getContext('2d').drawImage(canvas, 0, 0);
      prev.className = 'tpPrev';
      prev.style.maxHeight = '420px';
      prev.style.width = 'auto';
      area.appendChild(prev);
      const row = document.createElement('div');
      row.className = 'tpRow';
      const b = document.createElement('button');
      b.className = 'primary'; b.textContent = '下载 PNG';
      b.onclick = () => saveCanvas(canvas, name);
      row.appendChild(b);
      const info = document.createElement('span');
      info.className = 'muted';
      info.textContent = canvas.width + '×' + canvas.height;
      row.appendChild(info);
      area.appendChild(row);
      return prev;
    }
    async function readFiles(input) {
      const files = [...(input.files || [])];
      const imgs = [];
      for (const f of files) imgs.push(await loadImgFile(f));
      return imgs;
    }

    /* 图片处理 */
    RENDER['image-stitch'] = body => {
      body.innerHTML = fileRow('stFiles', '选择图片（至少 2 张）', true) +
        `<div class="tpRow"><label>方向</label><select id="stDir"><option value="H">横向</option><option value="V">竖向</option></select>
        <label>间距 px</label><input id="stGap" type="number" min="0" max="200" value="0" style="width:80px"></div>
        <div class="tpRow"><button id="stGo" class="primary">生成拼接图</button><span id="stCnt" class="muted"></span></div>`;
      const area = resultArea(body, 'stOut');
      let imgs = [];
      body.querySelector('#stFiles').onchange = async e => {
        try { imgs = await readFiles(e.target); body.querySelector('#stCnt').textContent = '已选 ' + imgs.length + ' 张'; }
        catch (err) { showToast(err.message); }
      };
      body.querySelector('#stGo').onclick = () => {
        if (imgs.length < 2) { showToast('至少选择 2 张图片'); return; }
        const canvases = imgs.map(im => imgToCanvas(im));
        const sizes = canvases.map(c => ({ width: c.width, height: c.height }));
        const gap = Math.max(0, +body.querySelector('#stGap').value || 0);
        const dir = body.querySelector('#stDir').value;
        const lay = ImageStitch.layout(sizes, dir, gap);
        const out = document.createElement('canvas');
        out.width = lay.output.width; out.height = lay.output.height;
        const ctx = out.getContext('2d');
        ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, out.width, out.height);
        lay.placements.forEach((p, i) => ctx.drawImage(canvases[i], p.x, p.y, p.width, p.height));
        showCanvasResult(area, out, 'stitch_' + stamp() + '.png');
      };
    };

    RENDER['watermark'] = body => {
      body.innerHTML = fileRow('wmFile', '选择图片') +
        `<div class="tpRow"><label>水印文字</label><input id="wmText" type="text" value="Ztools" style="flex:1"></div>
        <div class="tpRow"><label>颜色</label><input id="wmColor" type="color" value="#ffffff"><label>透明度</label><input id="wmAlpha" type="range" min="0" max="255" value="125" style="flex:1"><span id="wmAlphaV" style="width:40px;text-align:right">125</span></div>` +
        sliderRow('wmAngle', '角度°', 0, 360, 10, 30, '°') +
        sliderRow('wmSize', '大小', 5, 50, 5, 20, '') +
        sliderRow('wmGap', '间距', 0, 10, 1, 4, '') +
        `<div class="tpRow"><button id="wmGo" class="primary">生成水印图</button><button id="wmClear" class="tpSec">清除</button></div>`;
      const area = resultArea(body, 'wmOut');
      ['wmAlpha', 'wmAngle', 'wmSize', 'wmGap'].forEach(id => bindSlider(body, id));
      let img = null;
      body.querySelector('#wmFile').onchange = async e => { try { img = await loadImgFile(e.target.files[0]); } catch (err) { showToast(err.message); } };
      body.querySelector('#wmGo').onclick = () => {
        if (!img) { showToast('请先选择图片'); return; }
        const text = body.querySelector('#wmText').value;
        if (!text) { showToast('请先输入水印文字'); return; }
        const canvas = imgToCanvas(img);
        const ctx = canvas.getContext('2d');
        const angle = +body.querySelector('#wmAngle').value;
        const size = +body.querySelector('#wmSize').value;
        const spacing = +body.querySelector('#wmGap').value;
        const textSize = Watermark.textSizePx(size, canvas.width);
        ctx.font = textSize + 'px sans-serif';
        const m = ctx.measureText(text);
        const textW = m.width;
        const textH = (m.actualBoundingBoxAscent != null) ? (m.actualBoundingBoxAscent + m.actualBoundingBoxDescent) : textSize;
        const stepX = Watermark.stepX(textW, textSize, spacing);
        const stepY = Watermark.stepY(textH, textSize, spacing);
        const tiles = Watermark.tileGrid(canvas.width, canvas.height, stepX, stepY);
        ctx.save();
        ctx.translate(canvas.width / 2, canvas.height / 2);
        ctx.rotate(-angle * Math.PI / 180);
        ctx.translate(-canvas.width / 2, -canvas.height / 2);
        ctx.fillStyle = body.querySelector('#wmColor').value;
        ctx.globalAlpha = (+body.querySelector('#wmAlpha').value) / 255;
        ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
        for (const t of tiles) ctx.fillText(text, t.x, t.y);
        ctx.restore();
        showCanvasResult(area, canvas, 'watermark_' + stamp() + '.png');
      };
      body.querySelector('#wmClear').onclick = () => { body.querySelector('#wmText').value = ''; area.innerHTML = ''; };
    };

    RENDER['mirage'] = body => {
      body.innerHTML = fileRow('mgS', '表图（白底下看到的）') + fileRow('mgH', '里图（黑底下看到的）') +
        sliderRow('mgF', '强度', 0, 1, 0.05, 1, '') +
        `<div class="tpRow"><button id="mgGo" class="primary">生成隐藏图</button></div>
        <div class="tpRow"><label><input id="mgBg" type="checkbox"> 黑底预览</label></div>`;
      const area = resultArea(body, 'mgOut');
      bindSlider(body, 'mgF');
      let surface = null, hidden = null;
      body.querySelector('#mgS').onchange = async e => { try { surface = await loadImgFile(e.target.files[0]); } catch (err) { showToast(err.message); } };
      body.querySelector('#mgH').onchange = async e => { try { hidden = await loadImgFile(e.target.files[0]); } catch (err) { showToast(err.message); } };
      body.querySelector('#mgGo').onclick = () => withBusy(body.querySelector('#mgGo'), '生成中…', () => {
        if (!surface || !hidden) { showToast('表图和里图都要选'); return; }
        const base = fitImgToCanvas(surface);
        const hid = document.createElement('canvas');
        hid.width = base.width; hid.height = base.height;
        hid.getContext('2d').drawImage(hidden, 0, 0, base.width, base.height);
        const out = argbToCanvas(MirageTank.blend(canvasToArgb(base), canvasToArgb(hid), +body.querySelector('#mgF').value), base.width, base.height);
        area.innerHTML = '';
        const wrap = document.createElement('div');
        wrap.style.background = body.querySelector('#mgBg').checked ? '#000' : '#fff';
        wrap.style.display = 'inline-block';
        wrap.style.padding = '8px';
        wrap.style.border = '1px solid var(--line)';
        wrap.style.borderRadius = '8px';
        const prev = out.cloneNode(false);
        prev.width = out.width; prev.height = out.height;
        prev.getContext('2d').drawImage(out, 0, 0);
        prev.style.maxWidth = '100%'; prev.style.maxHeight = '420px'; prev.style.width = 'auto';
        wrap.appendChild(prev);
        area.appendChild(wrap);
        const row = document.createElement('div');
        row.className = 'tpRow';
        const b = document.createElement('button');
        b.className = 'primary'; b.textContent = '下载 PNG';
        b.onclick = () => saveCanvas(out, 'mirage_' + stamp() + '.png');
        row.appendChild(b);
        row.appendChild(Object.assign(document.createElement('span'), { className: 'muted', textContent: '白底看表图，黑底看里图' }));
        area.appendChild(row);
      });
    };

    RENDER['blur'] = body => {
      body.innerHTML = fileRow('blFile', '选择图片') + sliderRow('blR', '模糊半径', 0, 50, 1, 10, '') +
        `<div class="tpRow"><button id="blGo" class="primary">生成模糊图</button></div>`;
      const area = resultArea(body, 'blOut');
      bindSlider(body, 'blR');
      let img = null;
      body.querySelector('#blFile').onchange = async e => { try { img = await loadImgFile(e.target.files[0]); } catch (err) { showToast(err.message); } };
      body.querySelector('#blGo').onclick = () => withBusy(body.querySelector('#blGo'), '生成中…', () => {
        if (!img) { showToast('请先选择图片'); return; }
        const base = fitImgToCanvas(img);
        const out = argbToCanvas(ImageBlur.blur(canvasToArgb(base), base.width, base.height, +body.querySelector('#blR').value), base.width, base.height);
        showCanvasResult(area, out, 'blur_' + stamp() + '.png');
      });
    };

    RENDER['round-pic'] = body => {
      body.innerHTML = fileRow('rpFile', '选择图片') + sliderRow('rpR', '圆角半径 px', 0, 200, 1, 40, '') +
        `<div class="tpRow"><button id="rpGo" class="primary">生成圆角图</button><span class="muted">角外透明，保存为 PNG</span></div>`;
      const area = resultArea(body, 'rpOut');
      bindSlider(body, 'rpR');
      let img = null;
      body.querySelector('#rpFile').onchange = async e => { try { img = await loadImgFile(e.target.files[0]); } catch (err) { showToast(err.message); } };
      body.querySelector('#rpGo').onclick = () => {
        if (!img) { showToast('请先选择图片'); return; }
        const base = imgToCanvas(img);
        const out = argbToCanvas(RoundedCorner.apply(canvasToArgb(base), base.width, base.height, +body.querySelector('#rpR').value), base.width, base.height);
        showCanvasResult(area, out, 'roundpic_' + stamp() + '.png');
      };
    };

    RENDER['sketch'] = body => {
      body.innerHTML = fileRow('skFile', '选择图片') + sliderRow('skR', '模糊半径', 1, 10, 1, 3, '') +
        `<div class="tpRow"><button id="skGo" class="primary">生成素描图</button></div>`;
      const area = resultArea(body, 'skOut');
      bindSlider(body, 'skR');
      let img = null;
      body.querySelector('#skFile').onchange = async e => { try { img = await loadImgFile(e.target.files[0]); } catch (err) { showToast(err.message); } };
      body.querySelector('#skGo').onclick = () => withBusy(body.querySelector('#skGo'), '生成中…', () => {
        if (!img) { showToast('请先选择图片'); return; }
        const base = fitImgToCanvas(img);
        const out = argbToCanvas(ImageSketch.sketch(canvasToArgb(base), base.width, base.height, +body.querySelector('#skR').value), base.width, base.height);
        showCanvasResult(area, out, 'sketch_' + stamp() + '.png');
      });
    };

    RENDER['solid-color'] = body => {
      body.innerHTML = `<div class="tpRow"><label>颜色</label><input id="scColor" type="color" value="#C96442"><input id="scHex" type="text" value="#C96442" style="width:110px">
        <label>宽</label><input id="scW" type="number" min="1" max="2048" value="1080" style="width:80px">
        <label>高</label><input id="scH" type="number" min="1" max="2048" value="1080" style="width:80px"></div>
        <div class="tpRow"><button id="scGo" class="primary">生成纯色图</button></div>`;
      const area = resultArea(body, 'scOut');
      const colorEl = body.querySelector('#scColor'), hexEl = body.querySelector('#scHex');
      colorEl.oninput = () => { hexEl.value = colorEl.value.toUpperCase(); };
      hexEl.onchange = () => { const c = SolidColor.parseHex(hexEl.value); if (c != null) colorEl.value = SolidColor.toHex(c).slice(0, 7); };
      body.querySelector('#scGo').onclick = () => {
        const c = SolidColor.parseHex(hexEl.value);
        if (c == null) { showToast('颜色格式不对，如 #C96442'); return; }
        const w = SolidColor.clampSide(+body.querySelector('#scW').value || 1080);
        const h = SolidColor.clampSide(+body.querySelector('#scH').value || 1080);
        const canvas = document.createElement('canvas');
        canvas.width = w; canvas.height = h;
        const ctx = canvas.getContext('2d');
        ctx.fillStyle = SolidColor.toHex(c).slice(0, 7);
        ctx.globalAlpha = (c >>> 24) / 255;
        ctx.fillRect(0, 0, w, h);
        showCanvasResult(area, canvas, 'solid_' + stamp() + '.png');
      };
    };

    RENDER['text-image'] = body => {
      body.innerHTML = fileRow('tiFile', '选择图片') +
        `<div class="tpRow"><label>文字</label><input id="tiText" type="text" value="666" style="flex:1"></div>
        <div class="tpRow"><label>背景</label><input id="tiBg" type="color" value="#ffffff"></div>` +
        sliderRow('tiSize', '字号', 4, 40, 1, 16, '') +
        `<div class="tpRow"><button id="tiGo" class="primary">生成文字图</button><button id="tiClear" class="tpSec">清除</button><span class="muted">字号越小越精细；原图尺寸处理</span></div>`;
      const area = resultArea(body, 'tiOut');
      bindSlider(body, 'tiSize');
      let img = null;
      body.querySelector('#tiFile').onchange = async e => { try { img = await loadImgFile(e.target.files[0]); } catch (err) { showToast(err.message); } };
      body.querySelector('#tiGo').onclick = () => {
        if (!img) { showToast('请先选择图片'); return; }
        const text = body.querySelector('#tiText').value;
        if (!text) { showToast('请先输入文字'); return; }
        const fontSize = +body.querySelector('#tiSize').value;
        const base = imgToCanvas(img);
        const src = base.getContext('2d').getImageData(0, 0, base.width, base.height).data;
        const out = document.createElement('canvas');
        out.width = base.width; out.height = base.height;
        const ctx = out.getContext('2d');
        ctx.fillStyle = body.querySelector('#tiBg').value;
        ctx.fillRect(0, 0, out.width, out.height);
        ctx.font = fontSize + 'px sans-serif';
        ctx.textBaseline = 'top';
        const m0 = ctx.measureText(text[0]);
        const charW = m0.width || fontSize * 0.6;
        const mM = ctx.measureText('M');
        const rowH = (mM.actualBoundingBoxAscent != null) ? (mM.actualBoundingBoxAscent + mM.actualBoundingBoxDescent) : fontSize * 1.2;
        const cells = TextImage.cells(out.width, out.height, rowH, charW, text.length);
        for (const cell of cells) {
          const i = (cell.sampleY * out.width + cell.sampleX) * 4;
          ctx.fillStyle = `rgb(${src[i]},${src[i + 1]},${src[i + 2]})`;
          ctx.fillText(text[cell.charIndex], cell.x, cell.y);
        }
        showCanvasResult(area, out, 'textimage_' + stamp() + '.png');
      };
      body.querySelector('#tiClear').onclick = () => { body.querySelector('#tiText').value = ''; area.innerHTML = ''; };
    };

    /* 设计配色 */
    RENDER['argb'] = body => {
      body.innerHTML = ['A', 'R', 'G', 'B'].map(ch =>
        sliderRow('ab' + ch, ch, 0, 255, 1, ch === 'A' ? 255 : ch === 'R' ? 201 : ch === 'G' ? 100 : 66, '')).join('') +
        `<div class="tpRow"><label>十六进制</label><input id="abHex" type="text" value="#FFC96442" style="flex:1"></div>
        <div class="tpRow"><div id="abPrev" style="width:64px;height:64px;border-radius:8px;border:1px solid var(--line)"></div>
        <div style="flex:1"><div id="abHexOut" class="tpOut">#FFC96442</div><div id="abRgbaOut" class="tpOut" style="margin-top:6px"></div>
        <div id="abLum" class="muted" style="margin-top:6px"></div></div></div>
        <div class="tpRow"><button id="abCopyHex">复制 #AARRGGBB</button><button id="abCopyRgba">复制 rgba()</button><button id="abClear" class="tpSec">清除</button></div>`;
      const upd = () => {
        const c = {
          a: +body.querySelector('#abA').value, r: +body.querySelector('#abR').value,
          g: +body.querySelector('#abG').value, b: +body.querySelector('#abB').value,
        };
        ['A', 'R', 'G', 'B'].forEach(ch => { const v = body.querySelector('#ab' + ch + 'V'); if (v) v.textContent = c[ch.toLowerCase()]; });
        body.querySelector('#abPrev').style.background = ArgbColor.toCssRgba(c);
        body.querySelector('#abHexOut').textContent = ArgbColor.toHex(c);
        body.querySelector('#abRgbaOut').textContent = ArgbColor.toCssRgba(c);
        body.querySelector('#abLum').textContent = '亮度 ' + ArgbColor.luminance(c).toFixed(2) + '（' + (ArgbColor.isLight(c) ? '浅色，配深字' : '深色，配白字') + '）';
        body.querySelector('#abHex').value = ArgbColor.toHex(c);
      };
      ['A', 'R', 'G', 'B'].forEach(ch => bindSlider(body, 'ab' + ch));
      ['A', 'R', 'G', 'B'].forEach(ch => { body.querySelector('#ab' + ch).oninput = upd; });
      body.querySelector('#abHex').onchange = () => {
        const c = ArgbColor.parseHex(body.querySelector('#abHex').value);
        if (!c) { showToast('颜色格式不对'); return; }
        body.querySelector('#abA').value = c.a; body.querySelector('#abR').value = c.r;
        body.querySelector('#abG').value = c.g; body.querySelector('#abB').value = c.b;
        ['A', 'R', 'G', 'B'].forEach(ch => { const s = body.querySelector('#ab' + ch); s.dispatchEvent(new Event('input')); });
        upd();
      };
      body.querySelector('#abCopyHex').onclick = () => copyText(body.querySelector('#abHexOut').textContent);
      body.querySelector('#abCopyRgba').onclick = () => copyText(body.querySelector('#abRgbaOut').textContent);
      body.querySelector('#abClear').onclick = () => {
        body.querySelector('#abHex').value = '';
        body.querySelector('#abHexOut').textContent = '';
        body.querySelector('#abRgbaOut').textContent = '';
        body.querySelector('#abLum').textContent = '';
        body.querySelector('#abPrev').style.background = '';
      };
      upd();
    };

    RENDER['gradient'] = body => {
      let stops = [{ hex: '#FF0000', position: 0 }, { hex: '#0000FF', position: 1 }];
      let angle = 90;
      body.innerHTML = `<div id="grStops"></div>
        <div class="tpRow"><button id="grAdd">+ 加色点</button>
        <label>角度</label><input id="grAngle" type="range" min="0" max="360" step="1" value="90" style="flex:1"><span id="grAngleV" style="width:48px;text-align:right">90°</span></div>
        <div id="grPrev" style="height:90px;border-radius:10px;border:1px solid var(--line)"></div>
        <div class="tpRow"><div class="tpOut" id="grCss" style="flex:1"></div><button id="grCopy">复制 CSS</button></div>`;
      const renderStops = () => {
        const wrap = body.querySelector('#grStops');
        wrap.innerHTML = stops.map((s, i) =>
          `<div class="tpRow"><label>色点 ${i + 1}</label><input type="color" value="${s.hex}" data-i="${i}" class="grC">
          <input type="range" min="0" max="100" value="${Math.round(s.position * 100)}" data-i="${i}" class="grP" style="flex:1">
          <span style="width:44px;text-align:right">${Math.round(s.position * 100)}%</span>
          <button data-del="${i}" ${stops.length <= 2 ? 'disabled' : ''}>删</button></div>`).join('');
        wrap.querySelectorAll('.grC').forEach(el => { el.oninput = () => { stops[+el.getAttribute('data-i')].hex = el.value.toUpperCase(); upd(); }; });
        wrap.querySelectorAll('.grP').forEach(el => {
          el.oninput = () => { stops[+el.getAttribute('data-i')].position = +el.value / 100; el.nextElementSibling.textContent = el.value + '%'; upd(); };
        });
        wrap.querySelectorAll('[data-del]').forEach(el => { el.onclick = () => { stops.splice(+el.getAttribute('data-del'), 1); renderStops(); upd(); }; });
      };
      const upd = () => {
        const css = Gradient.toCss(stops, angle);
        body.querySelector('#grPrev').style.background = css;
        body.querySelector('#grCss').textContent = css;
      };
      body.querySelector('#grAdd').onclick = () => {
        if (stops.length >= 5) { showToast('最多 5 个色点'); return; }
        stops.push({ hex: '#00FF00', position: 0.5 });
        renderStops(); upd();
      };
      const angleEl = body.querySelector('#grAngle');
      angleEl.oninput = () => { angle = +angleEl.value; body.querySelector('#grAngleV').textContent = angle + '°'; upd(); };
      body.querySelector('#grCopy').onclick = () => copyText(body.querySelector('#grCss').textContent);
      renderStops(); upd();
    };

    RENDER['image-color'] = body => {
      body.innerHTML = fileRow('icFile', '选择图片') +
        `<div class="muted">按安卓 Palette 算法取色：点一行复制色值。</div>`;
      const area = resultArea(body, 'icOut');
      body.querySelector('#icFile').onchange = async e => {
        try {
          const img = await loadImgFile(e.target.files[0]);
          const base = imgToCanvas(img);
          const sw = ThemeColor.extract(canvasToArgb(base), base.width, base.height);
          area.innerHTML = sw.length ? '' : '<div class="muted">这张图取不到颜色（纯白 / 纯黑图会被过滤掉）</div>';
          for (const s of sw) {
            const row = document.createElement('div');
            row.className = 'tpRow';
            row.innerHTML = `<span style="width:36px;height:36px;border-radius:8px;border:1px solid var(--line);background:${s.hex};display:inline-block"></span>
              <b style="width:64px">${s.name}</b><span style="flex:1">${s.hex}</span><span class="muted">${s.population} 像素</span>`;
            row.style.cursor = 'pointer';
            row.title = '点一下复制 ' + s.hex;
            row.onclick = () => copyText(s.hex);
            area.appendChild(row);
          }
        } catch (err) { showErr(area, err.message); }
      };
    };

    RENDER['md-color'] = body => {
      body.innerHTML = `<div class="muted" style="margin-bottom:10px">Material Design 公开色表，点一下色块复制色值。</div>` +
        MD_FAMILIES.map(f => `<div style="margin-bottom:12px"><b>${f.name} <span class="muted">${f.english} · 主色 ${f.mainHex}</span></b>
          <div style="display:flex;flex-wrap:wrap;gap:4px;margin-top:4px">${f.shades.map(s =>
            `<button data-hex="${s.hex}" title="${s.name} ${s.hex}" style="width:44px;height:30px;padding:0;border-radius:6px;background:${s.hex};border:1px solid var(--line);color:${ThemeColor.isLight(s.hex) ? '#222' : '#fff'};font-size:11px">${s.name}</button>`).join('')}</div></div>`).join('');
      body.querySelectorAll('[data-hex]').forEach(b => { b.onclick = () => copyText(b.getAttribute('data-hex')); });
    };

    RENDER['web-code'] = body => {
      body.innerHTML = `<div class="tpRow"><input id="wcUrl" type="text" placeholder="输入网址，如 example.com" style="flex:1"><button id="wcGo" class="primary">获取源码</button><button id="wcClear" class="tpSec">清除</button></div>
        <div id="wcTitle" class="muted"></div>
        <textarea id="wcOut" readonly rows="18" style="width:100%;margin-top:8px;font-family:Consolas,monospace;font-size:12px" placeholder="源码会显示在这里"></textarea>
        <div class="tpRow"><button id="wcCopy">复制源码</button><button id="wcDl">下载 .html</button></div>`;
      body.querySelector('#wcGo').onclick = async () => {
        const r = WebCode.normalizeUrl(body.querySelector('#wcUrl').value);
        if (!r.ok) { showToast(r.error); return; }
        const btn = body.querySelector('#wcGo');
        btn.disabled = true; btn.textContent = '获取中…';
        try {
          const res = await nodeFetch(r.url, { headers: { 'User-Agent': UA_IPHONE }, timeoutMs: 20000 });
          body.querySelector('#wcOut').value = res.text;
          const title = WebCode.extractTitle(res.text);
          body.querySelector('#wcTitle').textContent = 'HTTP ' + res.status + (title ? ' · 标题：' + title : '') + ' · ' + res.text.length + ' 字符';
        } catch (err) { body.querySelector('#wcTitle').textContent = '获取失败：' + (err.message || err); }
        btn.disabled = false; btn.textContent = '获取源码';
      };
      body.querySelector('#wcCopy').onclick = () => copyText(body.querySelector('#wcOut').value);
      body.querySelector('#wcDl').onclick = () => {
        const v = body.querySelector('#wcOut').value;
        if (!v) { showToast('还没有源码'); return; }
        saveBlob(new Blob([v], { type: 'text/html' }), 'page_' + stamp() + '.html');
      };
      body.querySelector('#wcClear').onclick = () => {
        body.querySelector('#wcUrl').value = '';
        body.querySelector('#wcOut').value = '';
        body.querySelector('#wcTitle').textContent = '';
      };
    };

    /* 文本处理 */
    RENDER['number-script'] = body => {
      body.innerHTML = `<textarea id="nsIn" rows="3" style="width:100%" placeholder="输入数字，如 H2O、x2、10(2)"></textarea>
        <div class="tpRow"><button id="nsClear" class="tpSec">清除</button></div>` +
        outBox('nsSuper', '') + outBox('nsSub', '');
      const upd = () => {
        const v = body.querySelector('#nsIn').value;
        body.querySelector('#nsSuper').textContent = ScriptConverter.convert(v, 'SUPER');
        body.querySelector('#nsSub').textContent = ScriptConverter.convert(v, 'SUB');
      };
      body.querySelector('#nsIn').oninput = upd;
      body.querySelector('#nsClear').onclick = () => { body.querySelector('#nsIn').value = ''; upd(); };
      bindCopy(body);
      upd();
    };

    RENDER['morse'] = body => {
      body.innerHTML = `<textarea id="moIn" rows="3" style="width:100%" placeholder="输入文本，如 SOS"></textarea>
        <div class="tpRow"><button id="moEnc" class="primary">编码 → 摩斯</button><button id="moDec" class="tpSec">解码 → 文本</button><button id="moClear" class="tpSec">清除</button></div>
        <div class="muted">编码：字母间一个空格，单词间用 " / "；解码按同样规则拆；码表里没有的字符（如中文）编码时跳过。</div>` +
        outBox('moOut', '');
      bindCopy(body);
      body.querySelector('#moEnc').onclick = () => {
        const r = MorseCode.encode(body.querySelector('#moIn').value);
        body.querySelector('#moOut').textContent = r.ok ? r.text : '没有能编码的内容';
      };
      body.querySelector('#moDec').onclick = () => {
        const r = MorseCode.decode(body.querySelector('#moIn').value);
        body.querySelector('#moOut').textContent = r.ok ? r.text : '没有能解码的内容';
      };
      body.querySelector('#moClear').onclick = () => { body.querySelector('#moIn').value = ''; body.querySelector('#moOut').textContent = ''; };
    };

    RENDER['rc4'] = body => {
      body.innerHTML = `<textarea id="rcIn" rows="3" style="width:100%" placeholder="输入要加密 / 解密的文本"></textarea>
        <div class="tpRow"><label>密钥</label><input id="rcKey" type="text" placeholder="密钥" style="flex:1">
        <label>字符集</label><select id="rcCs">${Rc4Cipher.CHARSETS.map(c => `<option${c === 'UTF-8' ? ' selected' : ''}>${c}</option>`).join('')}</select>
        <label>格式</label><select id="rcFmt"><option value="HEX">十六进制</option><option value="BASE64">Base64</option><option value="PLAIN">原文</option></select></div>
        <div class="tpRow"><button id="rcEnc" class="primary">加密</button><button id="rcDec" class="tpSec">解密</button><button id="rcClear" class="tpSec">清除</button></div>
        <div class="muted">字符集和安卓端一致；UTF-16 / UTF-32 带 BOM。</div>` +
        outBox('rcOut', '');
      bindCopy(body);
      const run = enc => {
        const r = enc
          ? Rc4Cipher.encrypt(body.querySelector('#rcIn').value, body.querySelector('#rcKey').value, body.querySelector('#rcCs').value, body.querySelector('#rcFmt').value)
          : Rc4Cipher.decrypt(body.querySelector('#rcIn').value, body.querySelector('#rcKey').value, body.querySelector('#rcCs').value, body.querySelector('#rcFmt').value);
        body.querySelector('#rcOut').textContent = r.ok ? r.text : (r.empty ? '请先输入文本和密钥' : r.error);
      };
      body.querySelector('#rcEnc').onclick = () => run(true);
      body.querySelector('#rcDec').onclick = () => run(false);
      body.querySelector('#rcClear').onclick = () => { body.querySelector('#rcIn').value = ''; body.querySelector('#rcKey').value = ''; body.querySelector('#rcOut').textContent = ''; };
    };

    RENDER['base64'] = body => {
      body.innerHTML = `<textarea id="b64In" rows="4" style="width:100%" placeholder="输入要编码 / 解码的文本"></textarea>
        <div class="tpRow"><button id="b64Enc" class="primary">编码</button><button id="b64Dec" class="tpSec">解码</button><button id="b64Clear" class="tpSec">清除</button></div>
        <div class="muted">编码和安卓端一致：UTF-8，每 76 字符换一行；解码时忽略空白字符。</div>` +
        outBox('b64Out', '');
      bindCopy(body);
      body.querySelector('#b64Enc').onclick = () => {
        const r = Base64Codec.encode(body.querySelector('#b64In').value);
        body.querySelector('#b64Out').textContent = r.ok ? r.text : '请输入要编码的文本';
      };
      body.querySelector('#b64Dec').onclick = () => {
        const r = Base64Codec.decode(body.querySelector('#b64In').value);
        body.querySelector('#b64Out').textContent = r.ok ? r.text : (r.empty ? '请输入要解码的文本' : r.error);
      };
      body.querySelector('#b64Clear').onclick = () => { body.querySelector('#b64In').value = ''; body.querySelector('#b64Out').textContent = ''; };
    };

    RENDER['special-text'] = body => {
      body.innerHTML = `<textarea id="stIn" rows="2" style="width:100%" placeholder="输入文字，如 666"></textarea>
        <h4 style="margin:12px 0 6px">特殊文本（只音的 11 种符号花样）</h4>
        <div class="tpRow"><select id="stStyle" style="flex:1">${FancyText.STYLES.map(s => `<option value="${s.id}">${esc(s.label)}</option>`).join('')}</select>
        <button id="stGo" class="primary">生成文字</button><button id="stClear" class="tpSec">清除</button></div>` +
        outBox('stFancy', '') +
        `<h4 style="margin:12px 0 6px">普通文本（Unicode 数学花体）</h4><div id="stPlain"></div>`;
      bindCopy(body);
      const updPlain = () => {
        const v = body.querySelector('#stIn').value;
        body.querySelector('#stPlain').innerHTML = ['BOLD', 'ITALIC', 'BOLD_ITALIC', 'DOUBLE_STRUCK', 'SCRIPT'].map(s =>
          `<div class="tpRow"><span style="width:64px">${{ BOLD: '粗体', ITALIC: '斜体', BOLD_ITALIC: '粗斜体', DOUBLE_STRUCK: '双线体', SCRIPT: '花体' }[s]}</span>
          <div class="tpOut" id="stP_${s}" style="flex:1">${esc(SpecialText.convert(v, s))}</div>
          <button data-copy="stP_${s}">复制</button></div>`).join('');
        bindCopy(body.querySelector('#stPlain'));
      };
      body.querySelector('#stIn').oninput = updPlain;
      body.querySelector('#stGo').onclick = () => {
        const v = body.querySelector('#stIn').value;
        if (!v.trim()) { showToast('请先输入文字'); return; }
        body.querySelector('#stFancy').textContent = FancyText.format(v, body.querySelector('#stStyle').value);
      };
      body.querySelector('#stClear').onclick = () => { body.querySelector('#stIn').value = ''; body.querySelector('#stFancy').textContent = ''; updPlain(); };
      updPlain();
    };

    /* 休闲娱乐 */
    RENDER['grid-paint'] = body => {
      body.innerHTML = `<div class="muted" style="margin-bottom:8px">在格子里写一个字，点 ✓ 收到上面，攒成一句话再保存。毛笔：写得越快笔越细。</div>
        <canvas id="gpStrip" style="width:100%;border:1px solid var(--line);border-radius:8px;background:#fff;display:block"></canvas>
        <div class="tpRow"><button id="gpClearAll">🗑 清空字条</button><button id="gpSpace">␣ 空格</button><button id="gpEnter">⏎ 换行</button><button id="gpBack">⌫ 退格</button></div>
        <div style="position:relative;max-width:480px;margin:0 auto">
          <canvas id="gpGrid" width="480" height="480" style="width:100%;display:block;background:#fff;border:1px solid var(--line);border-radius:8px;touch-action:none"></canvas>
          <button id="gpOk" title="写好了，收到上面" style="position:absolute;right:10px;bottom:10px;width:44px;height:44px;border-radius:50%;background:var(--accent);color:#fff;font-size:22px;border:1px solid var(--accent)">✓</button>
        </div>
        <div class="tpRow"><button id="gpSave" class="primary">保存到图片</button></div>`;
      const SIZE = 480, BASE_W = 15;
      const grid = body.querySelector('#gpGrid'), gtx = grid.getContext('2d');
      const stripCv = body.querySelector('#gpStrip'), stx = stripCv.getContext('2d');
      let strokes = []; // 每笔：[{x,y,width}]
      let cur = null, prevD = 0;
      const items = []; // {kind:'CHAR',cv} | {kind:'SPACE'} | {kind:'NEWLINE'}
      function drawGrid() {
        gtx.clearRect(0, 0, SIZE, SIZE);
        gtx.fillStyle = '#fff'; gtx.fillRect(0, 0, SIZE, SIZE);
        for (const l of GridPaint.gridLines()) {
          gtx.strokeStyle = GridPaint.GRID_COLOR;
          gtx.lineWidth = l.kind === 'BORDER' ? SIZE * 0.01 : SIZE * 0.005;
          gtx.setLineDash(l.kind === 'DIAGONAL' ? [SIZE * 0.05, SIZE * 0.04] : []);
          gtx.beginPath();
          gtx.moveTo(l.x1 * SIZE, l.y1 * SIZE); gtx.lineTo(l.x2 * SIZE, l.y2 * SIZE);
          gtx.stroke();
        }
        gtx.setLineDash([]);
        gtx.fillStyle = '#000';
        const drawStroke = pts => {
          for (const d of Brush.strokeDabs(pts, BASE_W)) {
            gtx.beginPath(); gtx.ellipse(d.x, d.y, Math.max(0.5, d.rx), Math.max(0.5, d.ry), 0, 0, Math.PI * 2); gtx.fill();
          }
        };
        for (const s of strokes) drawStroke(s);
        if (cur) drawStroke(cur);
      }
      function drawStrip() {
        const charPx = 50, spacePx = 50;
        const kinds = items.map(it => it.kind);
        const lay = layoutStrip(kinds, charPx, spacePx, stripCv.width);
        stripCv.height = Math.max(60, lay.height || 60);
        stx.fillStyle = '#fff'; stx.fillRect(0, 0, stripCv.width, stripCv.height);
        lay.placements.forEach(p => {
          const it = items[p.index];
          if (it && it.kind === 'CHAR' && it.cv) stx.drawImage(it.cv, p.x, p.y, p.size, p.size);
        });
        if (!items.length) {
          stx.fillStyle = '#5d6b7a'; stx.font = '14px sans-serif'; stx.textAlign = 'center';
          stx.fillText('在格子里写一个字，点 ✓ 收到上面', stripCv.width / 2, 36);
        }
      }
      const pos = e => {
        const r = grid.getBoundingClientRect();
        return { x: (e.clientX - r.left) * SIZE / r.width, y: (e.clientY - r.top) * SIZE / r.height };
      };
      grid.addEventListener('pointerdown', e => {
        e.preventDefault();
        grid.setPointerCapture(e.pointerId);
        const p = pos(e);
        cur = [{ x: p.x, y: p.y, width: BASE_W * Brush.FIRST_WIDTH_FACTOR }];
        prevD = 0;
        drawGrid();
      });
      grid.addEventListener('pointermove', e => {
        if (!cur) return;
        const p = pos(e);
        const last = cur[cur.length - 1];
        const dist = Math.hypot(p.x - last.x, p.y - last.y);
        if (dist < 1) return;
        const w = Brush.velocityWidth(BASE_W, dist, prevD);
        prevD = Brush.distFactor(dist);
        cur.push({ x: p.x, y: p.y, width: w });
        drawGrid();
      });
      const endStroke = () => {
        if (cur && cur.length) strokes.push(cur);
        cur = null;
        drawGrid();
      };
      grid.addEventListener('pointerup', endStroke);
      grid.addEventListener('pointercancel', endStroke);
      body.querySelector('#gpOk').onclick = () => {
        if (!strokes.length || GridPaint.isEmpty(strokes)) { showToast('先在格子里写一个字'); return; }
        const cv = document.createElement('canvas');
        cv.width = 512; cv.height = 512;
        const c = cv.getContext('2d');
        const scale = 512 / SIZE;
        c.fillStyle = '#000';
        for (const s of strokes) {
          for (const d of Brush.strokeDabs(s, BASE_W)) {
            c.beginPath(); c.ellipse(d.x * scale, d.y * scale, Math.max(0.5, d.rx * scale), Math.max(0.5, d.ry * scale), 0, 0, Math.PI * 2); c.fill();
          }
        }
        items.push({ kind: 'CHAR', cv });
        strokes = [];
        drawGrid(); drawStrip();
      };
      body.querySelector('#gpSpace').onclick = () => { items.push({ kind: 'SPACE' }); drawStrip(); };
      body.querySelector('#gpEnter').onclick = () => { items.push({ kind: 'NEWLINE' }); drawStrip(); };
      body.querySelector('#gpBack').onclick = () => { items.pop(); drawStrip(); };
      body.querySelector('#gpClearAll').onclick = () => { items.length = 0; drawStrip(); };
      body.querySelector('#gpSave').onclick = () => {
        if (!items.length) { showToast('先写几个字再保存'); return; }
        const charPx = 50, spacePx = 50, W = stripCv.width;
        const lay = layoutStrip(items.map(it => it.kind), charPx, spacePx, W);
        const tmp = document.createElement('canvas');
        tmp.width = W; tmp.height = Math.max(1, lay.height);
        const t = tmp.getContext('2d');
        t.fillStyle = '#fff'; t.fillRect(0, 0, tmp.width, tmp.height);
        lay.placements.forEach(p => {
          const it = items[p.index];
          if (it && it.kind === 'CHAR' && it.cv) t.drawImage(it.cv, p.x, p.y, p.size, p.size);
        });
        const rect = trimBounds(canvasToArgb(tmp), tmp.width, tmp.height, (0xFF << 24) | 0xFFFFFF, 20);
        if (!rect) { showToast('先写几个字再保存'); return; }
        const out = document.createElement('canvas');
        out.width = rect.right - rect.left; out.height = rect.bottom - rect.top;
        out.getContext('2d').drawImage(tmp, rect.left, rect.top, out.width, out.height, 0, 0, out.width, out.height);
        saveCanvas(out, 'gridpaint_' + stamp() + '.png');
      };
      stripCv.width = 480;
      drawGrid(); drawStrip();
    };

    RENDER['draw-board'] = body => {
      const BRUSHES = [['CURVE', '曲线'], ['LINE', '直线'], ['RECT', '矩形'], ['CIRCLE', '圆形'], ['ELLIPSE', '椭圆形'], ['MOSAIC', '马赛克'], ['ERASER', '橡皮擦']];
      body.innerHTML = `<div class="tpRow"><button id="dbUndo">↩ 撤销</button><button id="dbRedo">↪ 重做</button>
        <label>画笔</label><select id="dbBrush">${BRUSHES.map(([v, l]) => `<option value="${v}">${l}</option>`).join('')}</select>
        <label>颜色</label><input id="dbColor" type="color" value="#000000">
        <label>粗细</label><input id="dbW" type="range" min="1" max="80" value="6" style="width:110px"><span id="dbWV" style="width:28px">6</span>
        <button id="dbClear">🗑 清空</button></div>
        <canvas id="dbCv" width="960" height="480" style="width:100%;display:block;background:#fff;border:1px solid var(--line);border-radius:8px;touch-action:none"></canvas>
        <div class="tpRow"><button id="dbSave" class="primary">保存到图片</button><span class="muted">橡皮擦掉的地方保存后是透明的</span></div>`;
      const cv = body.querySelector('#dbCv'), ctx = cv.getContext('2d');
      const W = 960, H = 480;
      let history = { done: [], undone: [] };
      let cur = null, startPt = null;
      const mosaicPattern = (() => {
        const t = document.createElement('canvas');
        t.width = 8; t.height = 8;
        const tc = t.getContext('2d');
        const img = tc.createImageData(8, 8);
        for (let y = 0; y < 8; y++) for (let x = 0; x < 8; x++) {
          const px = DrawBoard.mosaicPixel(x, y), i = (y * 8 + x) * 4;
          img.data[i] = (px >> 16) & 0xFF; img.data[i + 1] = (px >> 8) & 0xFF; img.data[i + 2] = px & 0xFF; img.data[i + 3] = px >>> 24;
        }
        tc.putImageData(img, 0, 0);
        return ctx.createPattern(t, 'repeat');
      })();
      const argbCss = a => '#' + ('000000' + (a & 0xFFFFFF).toString(16)).slice(-6);
      function drawStrokeOn(c, s) {
        c.save();
        c.lineJoin = 'round'; c.lineCap = 'round';
        if (s.type === 'MOSAIC') { c.strokeStyle = mosaicPattern; c.lineWidth = s.widthPx; }
        else if (s.type === 'ERASER') { c.globalCompositeOperation = DrawBoard.eraserComposite(); c.strokeStyle = '#000'; c.fillStyle = '#000'; c.lineWidth = s.widthPx; }
        else { c.strokeStyle = argbCss(s.colorArgb); c.fillStyle = argbCss(s.colorArgb); c.lineWidth = s.widthPx; }
        const pts = s.points;
        if (s.type === 'CURVE' || s.type === 'MOSAIC' || s.type === 'ERASER') {
          c.beginPath();
          if (pts.length === 1) { c.arc(pts[0].x, pts[0].y, s.widthPx / 2, 0, Math.PI * 2); c.fill(); }
          else { c.moveTo(pts[0].x, pts[0].y); for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x, pts[i].y); c.stroke(); }
        } else if (pts.length >= 2) {
          const a = pts[0], b = pts[1];
          if (s.type === 'LINE') { c.beginPath(); c.moveTo(a.x, a.y); c.lineTo(b.x, b.y); c.stroke(); }
          else if (s.type === 'RECT') { const r = DrawBoard.shapeRect(a, b); c.strokeRect(r.left, r.top, r.width, r.height); }
          else if (s.type === 'CIRCLE') { c.beginPath(); c.arc(a.x, a.y, Math.max(0, DrawBoard.circleRadius(a, b)), 0, Math.PI * 2); c.stroke(); }
          else if (s.type === 'ELLIPSE') { const r = DrawBoard.shapeRect(a, b); c.beginPath(); c.ellipse(r.left + r.width / 2, r.top + r.height / 2, r.width / 2, r.height / 2, 0, 0, Math.PI * 2); c.stroke(); }
        }
        c.restore();
      }
      function redraw() {
        ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, W, H);
        for (const s of history.done) drawStrokeOn(ctx, s);
        if (cur) drawStrokeOn(ctx, cur);
      }
      const pos = e => {
        const r = cv.getBoundingClientRect();
        return { x: (e.clientX - r.left) * W / r.width, y: (e.clientY - r.top) * H / r.height };
      };
      const curColor = () => parseInt(body.querySelector('#dbColor').value.slice(1), 16) | 0xFF000000;
      const curWidth = () => DrawBoard.clampWidth(+body.querySelector('#dbW').value);
      cv.addEventListener('pointerdown', e => {
        e.preventDefault();
        cv.setPointerCapture(e.pointerId);
        const p = pos(e), type = body.querySelector('#dbBrush').value;
        startPt = p;
        cur = { points: [p], colorArgb: curColor(), widthPx: curWidth(), type };
        redraw();
      });
      cv.addEventListener('pointermove', e => {
        if (!cur) return;
        const p = pos(e), type = cur.type;
        if (type === 'CURVE' || type === 'MOSAIC' || type === 'ERASER') cur.points.push(p);
        else cur.points = [startPt, p];
        redraw();
      });
      const endStroke = () => {
        if (!cur) return;
        if (cur.points.length) history = DrawBoard.addStroke(history, cur);
        cur = null; startPt = null;
        redraw();
      };
      cv.addEventListener('pointerup', endStroke);
      cv.addEventListener('pointercancel', endStroke);
      body.querySelector('#dbW').oninput = e => { body.querySelector('#dbWV').textContent = e.target.value; };
      body.querySelector('#dbUndo').onclick = () => { history = DrawBoard.undo(history); redraw(); };
      body.querySelector('#dbRedo').onclick = () => { history = DrawBoard.redo(history); redraw(); };
      body.querySelector('#dbClear').onclick = () => { history = DrawBoard.clear(); redraw(); };
      body.querySelector('#dbSave').onclick = () => {
        if (DrawBoard.isEmpty(history.done)) { showToast('先画点东西再保存'); return; }
        const out = document.createElement('canvas');
        out.width = W; out.height = H;
        const oc = out.getContext('2d'); // 不填白底：擦掉的地方保存后是透明的
        for (const s of history.done) drawStrokeOn(oc, s);
        saveCanvas(out, 'drawboard_' + stamp() + '.png');
      };
      redraw();
    };

    /* 常用工具 */
    RENDER['qrcode'] = body => {
      body.innerHTML = `<div class="tpRow"><input id="qrText" type="text" placeholder="输入文字或链接，如 https://example.com" style="flex:1"></div>
        <div class="tpRow"><label>颜色</label><span id="qrSw"></span><input id="qrColor" type="color" value="#000000" title="自定义颜色"></div>
        <div class="tpRow"><button id="qrGo" class="primary">生成二维码</button><button id="qrClear" class="tpSec">清除</button><span class="muted">纠错等级 M，生成 2048×2048</span></div>
        <div id="qrSafe" class="muted"></div>
        <h4 style="margin:16px 0 6px">扫码 / 解码</h4>
        <div class="tpRow"><label>图片解码</label><input id="qrFile" type="file" accept="image/*"></div>
        <div class="tpRow"><button id="qrCam">打开相机扫码</button><button id="qrStop" class="tpSec" hidden>停止扫码</button></div>
        <video id="qrVideo" style="max-width:100%;border:1px solid var(--line);border-radius:8px;display:none" playsinline></video>
        <div id="qrDecOut" class="muted"></div>`;
      const area = resultArea(body, 'qrOut');
      const decOut = body.querySelector('#qrDecOut');
      const showDecoded = text => {
        const kind = LinkSafety.classify(text);
        let html = '解出内容：<b>' + esc(text) + '</b>';
        if (kind.kind === 'link') html += (kind.hasUserInfo ? '（⚠ 链接里带账号@，域名可能被伪装）' : '') + ` <button id="qrDecOpen">在浏览器打开</button>`;
        else if (kind.kind === 'scheme') html += '（' + esc(kind.scheme) + ': 协议，不提供打开入口）';
        decOut.innerHTML = html;
        const openBtn = decOut.querySelector('#qrDecOpen');
        if (openBtn) openBtn.onclick = () => openExternal(kind.url);
      };
      body.querySelector('#qrFile').onchange = async e => {
        const f = e.target.files[0];
        if (!f) return;
        try {
          const img = await loadImgFile(f);
          // 解码前最多缩到 2048：本工具生成的二维码就是 2048×2048，原尺寸解最准；更大图再缩到 2048
          const scale = Math.min(1, 2048 / Math.max(img.naturalWidth, img.naturalHeight));
          const w = Math.max(1, Math.round(img.naturalWidth * scale)), h = Math.max(1, Math.round(img.naturalHeight * scale));
          const c = document.createElement('canvas');
          c.width = w; c.height = h;
          const ctx = c.getContext('2d');
          ctx.drawImage(img, 0, 0, w, h);
          const text = QrDecode.decodeImageData(ctx.getImageData(0, 0, w, h).data, w, h);
          if (text == null) { decOut.textContent = '这张图里没有找到二维码，换一张清晰点的试试'; return; }
          showDecoded(text);
        } catch (err) { decOut.textContent = '解码失败：' + (err.message || err); }
      };
      let camStream = null, camRaf = 0;
      const stopCam = () => {
        if (camRaf) { cancelAnimationFrame(camRaf); camRaf = 0; }
        if (camStream) { camStream.getTracks().forEach(t => t.stop()); camStream = null; }
        const v = body.querySelector('#qrVideo');
        if (v) { v.srcObject = null; v.style.display = 'none'; }
        const stopBtn = body.querySelector('#qrStop');
        if (stopBtn) stopBtn.hidden = true;
      };
      body.querySelector('#qrCam').onclick = async () => {
        if (camStream) return;
        const btn = body.querySelector('#qrCam');
        btn.disabled = true; btn.textContent = '打开相机中…';
        try {
          const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } });
          camStream = stream;
          const v = body.querySelector('#qrVideo');
          v.srcObject = stream; v.style.display = 'block';
          await v.play();
          body.querySelector('#qrStop').hidden = false;
          decOut.textContent = '把二维码放进画面里';
          const c = document.createElement('canvas');
          const tick = () => {
            if (!camStream) return;
            if (v.videoWidth) {
              c.width = v.videoWidth; c.height = v.videoHeight;
              const ctx = c.getContext('2d');
              ctx.drawImage(v, 0, 0);
              let text = null;
              try { text = QrDecode.decodeImageData(ctx.getImageData(0, 0, c.width, c.height).data, c.width, c.height); } catch { /* 解码器缺失时不报错 */ }
              if (text != null) { stopCam(); showDecoded(text); return; }
            }
            camRaf = requestAnimationFrame(tick);
          };
          tick();
        } catch (err) {
          decOut.textContent = '摄像头打不开：请在系统设置里允许瞬流使用相机，然后重试';
        }
        btn.disabled = false; btn.textContent = '打开相机扫码';
      };
      body.querySelector('#qrStop').onclick = () => { stopCam(); decOut.textContent = ''; };
      T._toolCleanup = stopCam; // 切走面板时关掉摄像头
      const sw = body.querySelector('#qrSw');
      sw.innerHTML = [...QrColors.VIVID, ...QrColors.LIGHT].map(c =>
        `<button data-c="${c}" title="${c}" style="width:26px;height:26px;padding:0;border-radius:6px;background:${c};border:1px solid var(--line);margin-right:4px"></button>`).join('');
      sw.querySelectorAll('[data-c]').forEach(b => { b.onclick = () => { body.querySelector('#qrColor').value = b.getAttribute('data-c'); }; });
      body.querySelector('#qrGo').onclick = () => {
        const text = body.querySelector('#qrText').value.trim();
        if (!text) { showToast('请先输入内容'); return; }
        let q;
        try { q = (typeof QR !== 'undefined' ? QR : root.QR).encode(text); }
        catch (err) { showToast(err.message || '内容太长，装不下'); return; }
        const fg = body.querySelector('#qrColor').value;
        const margin = 4, scale = Math.max(2, Math.floor(2048 / (q.size + margin * 2)));
        const grid = (q.size + margin * 2) * scale; // ≤ 2048，整数倍模块，边缘清晰
        const off = Math.floor((2048 - grid) / 2); // 居中
        const canvas = document.createElement('canvas');
        canvas.width = 2048; canvas.height = 2048;
        const ctx = canvas.getContext('2d');
        ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, 2048, 2048);
        ctx.fillStyle = fg;
        for (let y = 0; y < q.size; y++) for (let x = 0; x < q.size; x++)
          if (q.get(x, y)) ctx.fillRect(off + (x + margin) * scale, off + (y + margin) * scale, scale, scale);
        showCanvasResult(area, canvas, 'qrcode_' + stamp() + '.png');
        const kind = LinkSafety.classify(text);
        const safe = body.querySelector('#qrSafe');
        if (kind.kind === 'link') {
          safe.innerHTML = '链接：' + esc(kind.host) + (kind.hasUserInfo ? '（⚠ 链接里带账号@，域名可能被伪装）' : '') +
            ` <button id="qrOpen">在浏览器打开</button>`;
          safe.querySelector('#qrOpen').onclick = () => openExternal(kind.url);
        } else if (kind.kind === 'scheme') safe.textContent = '内容是 ' + kind.scheme + ': 协议，不提供打开入口。';
        else safe.textContent = '';
      };
      body.querySelector('#qrClear').onclick = () => {
        body.querySelector('#qrText').value = '';
        area.innerHTML = '';
        body.querySelector('#qrSafe').textContent = '';
        decOut.textContent = '';
      };
    };

    RENDER['medialink'] = body => {
      body.innerHTML = `<div class="muted" style="margin-bottom:10px">图片转链接用的是你自己的图床（img.zgnb-xcad.ccwu.cc，单张 25MB）。桌面端直接在系统浏览器里打开图床上传，上传走浏览器自己的网络栈，最稳。</div>
        <div class="tpRow"><button id="mlOpen" class="primary">在浏览器打开图床</button></div>
        <div class="tpRow"><input id="mlUrl" type="text" value="https://img.zgnb-xcad.ccwu.cc/" readonly style="flex:1"><button id="mlCopy">复制地址</button></div>`;
      body.querySelector('#mlOpen').onclick = () => openExternal('https://img.zgnb-xcad.ccwu.cc/');
      body.querySelector('#mlCopy').onclick = () => copyText('https://img.zgnb-xcad.ccwu.cc/');
    };

    RENDER['shorturl'] = body => {
      body.innerHTML = `<div class="tpRow"><input id="suLong" type="text" placeholder="输入要缩短的长链接，如 https://example.com/abc" style="flex:1"></div>
        <div class="tpRow"><label>服务</label><select id="suSvc"><option value="VGD">v.gd（免费）</option><option value="CUSTOM">自定义接口</option></select>
        <label>自定义后缀</label><input id="suAlias" type="text" placeholder="可留空" style="width:140px"></div>
        <div class="tpRow" id="suTplRow" hidden><label>接口地址</label><input id="suTpl" type="text" placeholder="https://example.com/api?url={url}" style="flex:1"></div>
        <div class="tpRow"><button id="suGo" class="primary">生成短链接</button><button id="suClear" class="tpSec">清除</button></div>` +
        outBox('suOut', '');
      bindCopy(body);
      body.querySelector('#suSvc').onchange = e => { body.querySelector('#suTplRow').hidden = e.target.value !== 'CUSTOM'; };
      body.querySelector('#suGo').onclick = async () => {
        const longUrl = body.querySelector('#suLong').value.trim();
        const norm = WebCode.normalizeUrl(longUrl);
        if (!norm.ok) { showToast('请输入有效的网址，例如 https://example.com/abc'); return; }
        const btn = body.querySelector('#suGo');
        btn.disabled = true; btn.textContent = '生成中…';
        try {
          const short = await Shortener.shorten(norm.url, body.querySelector('#suAlias').value.trim(), body.querySelector('#suSvc').value, body.querySelector('#suTpl').value);
          body.querySelector('#suOut').textContent = short;
        } catch (err) { body.querySelector('#suOut').textContent = '失败：' + (err.message || err); }
        btn.disabled = false; btn.textContent = '生成短链接';
      };
      body.querySelector('#suClear').onclick = () => {
        body.querySelector('#suLong').value = '';
        body.querySelector('#suAlias').value = '';
        body.querySelector('#suTpl').value = '';
        body.querySelector('#suOut').textContent = '';
      };
    };

    RENDER['video'] = body => {
      body.innerHTML = `<div class="tpRow"><input id="vdIn" type="text" placeholder="粘贴抖音 / 快手分享文案或链接" style="flex:1"><button id="vdGo" class="primary">解析</button><button id="vdClear" class="tpSec">清除</button></div>
        <div class="muted">只支持抖音和快手。抖音走公开 iteminfo 接口 + 页面 SSR 回退，快手走落地页 INIT_STATE；触发风控验证时会直接报错。</div>
        <div id="vdOut" style="margin-top:10px"></div>`;
      body.querySelector('#vdGo').onclick = async () => {
        const out = body.querySelector('#vdOut');
        const btn = body.querySelector('#vdGo');
        btn.disabled = true; btn.textContent = '解析中…';
        out.innerHTML = '';
        try {
          const r = await VideoResolver.resolve(body.querySelector('#vdIn').value);
          const safeName = s => String(s || 'video').replace(/[\\/:*?"<>|]/g, '_').slice(0, 60);
          let html = `<div class="card"><h2>${esc(r.site)} · ${esc(r.title)}</h2>
            <div class="muted">${esc(r.author || '')}${r.durationSec ? ' · ' + Math.floor(r.durationSec / 60) + ':' + String(r.durationSec % 60).padStart(2, '0') : ''}</div>`;
          if (r.cover) html += `<img src="${esc(r.cover)}" style="max-width:320px;margin-top:8px;border-radius:8px" referrerpolicy="no-referrer">`;
          html += `<div class="tpRow" style="margin-top:10px">${r.options.map((o, i) =>
            `<button data-opt="${i}" class="primary">下载：${esc(o.label)}</button>`).join('')}</div></div>`;
          out.innerHTML = html;
          out.querySelectorAll('[data-opt]').forEach(b => {
            b.onclick = async () => {
              const opt = r.options[+b.getAttribute('data-opt')];
              b.disabled = true; b.textContent = '下载中…';
              try {
                const blob = await VideoResolver.download(opt);
                saveBlob(blob, safeName(r.title) + '_' + opt.label.replace(/\s/g, '') + '.' + opt.ext);
              } catch (err) { showToast('下载失败：' + (err.message || err)); }
              b.disabled = false; b.textContent = '下载：' + opt.label;
            };
          });
        } catch (err) { out.innerHTML = '<div class="warnNote">' + esc(err.message || err) + '</div>'; }
        btn.disabled = false; btn.textContent = '解析';
      };
      body.querySelector('#vdClear').onclick = () => { body.querySelector('#vdIn').value = ''; body.querySelector('#vdOut').innerHTML = ''; };
    };

  }

  /* ── 导出（Node 测试用；浏览器里挂 window.Tools） ── */
  if (typeof module !== 'undefined' && module.exports) module.exports = T;
  root.Tools = T;
})(typeof window !== 'undefined' ? window : globalThis);

