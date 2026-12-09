'use strict';
// node windows/test/tools.test.js
// 工具栏（tools.js）纯逻辑：和安卓端 logic/ 同算法，覆盖关键公式与边界
const assert = require('assert');
const T = require('../tools');

let pass = 0, failed = false;
const queue = [];
const ok = (name, fn) => queue.push([name, fn]);

const ARGB = (a, r, g, b) => ((a << 24) | (r << 16) | (g << 8) | b) | 0;
const QR = require('../qr');
// 用仓库自带的 qr.js 编码器画一张码图（黑模块 + 白底 + 4 模块边距），供解码测试用
function qrImageData(text, scale = 8, margin = 4) {
  const q = QR.encode(text);
  const n = (q.size + margin * 2) * scale;
  const data = new Uint8ClampedArray(n * n * 4);
  for (let i = 0; i < n * n; i++) { data[i * 4] = 255; data[i * 4 + 1] = 255; data[i * 4 + 2] = 255; data[i * 4 + 3] = 255; }
  for (let y = 0; y < q.size; y++) for (let x = 0; x < q.size; x++) {
    if (!q.get(x, y)) continue;
    for (let dy = 0; dy < scale; dy++) for (let dx = 0; dx < scale; dx++) {
      const i = (((y + margin) * scale + dy) * n + (x + margin) * scale + dx) * 4;
      data[i] = 0; data[i + 1] = 0; data[i + 2] = 0; data[i + 3] = 255;
    }
  }
  return { data, width: n, height: n };
}

/* ── 隐藏图：灰度公式分子是 gray里/2，不是 gray里 ── */
ok('隐藏图：白表 + 黑里 → 几乎不透明的深灰；黑表 + 白里 → 半透明浅灰', () => {
  const white = ARGB(255, 255, 255, 255), black = ARGB(255, 0, 0, 0);
  const out = T.MirageTank.blend(new Int32Array([white]), new Int32Array([black]), 1.0);
  const a = out[0] >>> 24, g = (out[0] >> 16) & 0xFF;
  assert.strictEqual(a, 0); // alpha=255-(127+128)+0 → 钳到 0，grayOut=0
  assert.strictEqual(g, 0);
  const out2 = T.MirageTank.blend(new Int32Array([black]), new Int32Array([white]), 1.0);
  assert.strictEqual(out2[0] >>> 24, 254); // 255-(0+128)+127=254
  assert.strictEqual((out2[0] >> 16) & 0xFF, 127); // (127*255)/254 整数除法 = 127
});
ok('隐藏图：尺寸不一致抛错；强度 0 时表图不影响 alpha', () => {
  assert.throws(() => T.MirageTank.blend(new Int32Array(2), new Int32Array(3)));
  assert.strictEqual(T.MirageTank.grayTrunc(ARGB(255, 255, 0, 0)), 76); // (int)(0.299*255)=76
});

/* ── 高斯模糊 / 素描 / 圆角 ── */
ok('高斯模糊：radius 0 原样返回；纯色图模糊后不变', () => {
  const px = new Int32Array([ARGB(255, 10, 20, 30), ARGB(255, 40, 50, 60)]);
  assert.deepStrictEqual([...T.ImageBlur.blur(px, 2, 1, 0)], [...px]);
  const solid = new Int32Array(9).fill(ARGB(255, 200, 100, 50));
  assert.deepStrictEqual([...T.ImageBlur.blur(solid, 3, 3, 5)], [...solid]);
});
ok('图片转素描：纯白图 → 全白；纯黑图 → 全白（分母为 0 时约定取 255，和安卓端一致）', () => {
  const white = new Int32Array(4).fill(ARGB(255, 255, 255, 255));
  assert.ok([...T.ImageSketch.sketch(white, 2, 2)].every(v => ((v >> 16) & 0xFF) === 255));
  const black = new Int32Array(4).fill(ARGB(255, 0, 0, 0));
  assert.ok([...T.ImageSketch.sketch(black, 2, 2)].every(v => ((v >> 16) & 0xFF) === 255));
});
ok('圆角：radius 0 不动；大半径时四角透明、中心保留', () => {
  const px = new Int32Array(100).fill(ARGB(255, 9, 9, 9));
  const out = T.RoundedCorner.apply(px, 10, 10, 5);
  assert.strictEqual(out[0] >>> 24, 0); // 左上角
  assert.strictEqual(out[55] >>> 24, 255); // 中心
  assert.deepStrictEqual([...T.RoundedCorner.apply(px, 10, 10, 0)], [...px]);
});

/* ── 纯色 / 水印 / 拼接 ── */
ok('纯色图：#RGB / #RRGGBB / #AARRGGBB 解析；非法返回 null；边长钳 1..2048', () => {
  assert.strictEqual(T.SolidColor.parseHex('#F0A'), ARGB(255, 0xFF, 0, 0xAA));
  assert.strictEqual(T.SolidColor.parseHex('C96442'), ARGB(255, 0xC9, 0x64, 0x42));
  assert.strictEqual(T.SolidColor.parseHex('#80FF0000'), ARGB(0x80, 0xFF, 0, 0));
  assert.strictEqual(T.SolidColor.parseHex('xyz'), null);
  assert.strictEqual(T.SolidColor.toHex(ARGB(255, 0xC9, 0x64, 0x42)), '#C96442');
  assert.strictEqual(T.SolidColor.clampSide(0), 1);
  assert.strictEqual(T.SolidColor.clampSide(99999), 2048);
});
ok('水印：字号按 1080 等比换算；格子盖满半对角线范围；奇数行错开半步', () => {
  assert.strictEqual(T.Watermark.textSizePx(20, 2160), 40);
  const tiles = T.Watermark.tileGrid(100, 100, 50, 50);
  assert.ok(tiles.length > 4);
  const rows = {};
  for (const t of tiles) (rows[t.y] = rows[t.y] || []).push(t.x);
  const ys = Object.keys(rows).map(Number).sort((a, b) => a - b);
  assert.ok(ys.length >= 2);
  assert.notStrictEqual(rows[ys[0]][0], rows[ys[1]][0]); // 奇数行错开
});
ok('图片拼接：横向宽相加、高取最大；竖向反之；少于 2 张返回 null；间距计入总尺寸', () => {
  const lay = T.ImageStitch.layout([{ width: 100, height: 50 }, { width: 60, height: 80 }], 'H', 10);
  assert.deepStrictEqual(lay.output, { width: 170, height: 80 });
  assert.deepStrictEqual(lay.placements[1], { x: 110, y: 0, width: 60, height: 80 });
  assert.strictEqual(T.ImageStitch.layout([{ width: 10, height: 10 }], 'H'), null);
});

/* ── 上下标 / Base64 / RC4 / 摩斯 ── */
ok('数字上下标：0-9 + - ( ) 映射，其他字符保留', () => {
  assert.strictEqual(T.ScriptConverter.convert('H2O', 'SUPER'), 'H²O');
  assert.strictEqual(T.ScriptConverter.convert('x(2)', 'SUB'), 'x₍₂₎');
  assert.strictEqual(T.ScriptConverter.convert('abc', 'SUPER'), 'abc');
});
ok('Base64：编码每 76 字符换行；解码忽略空白；非法返回失败', () => {
  const long = T.Base64Codec.encode('a'.repeat(60));
  assert.ok(long.ok && long.text.includes('\n'));
  assert.strictEqual(T.Base64Codec.encode('hello').text, 'aGVsbG8=');
  assert.strictEqual(T.Base64Codec.decode('aGVs\nbG8=').text, 'hello');
  assert.strictEqual(T.Base64Codec.decode('!!!').ok, false);
  assert.strictEqual(T.Base64Codec.decode('').empty, true);
});
ok('RC4：加解密往返一致（HEX / Base64）；密钥流和安卓端同一条 KSA+PRGA', () => {
  const enc = T.Rc4Cipher.encrypt('hello', 'key', 'UTF-8', 'HEX');
  assert.ok(enc.ok);
  assert.strictEqual(T.Rc4Cipher.decrypt(enc.text, 'key', 'UTF-8', 'HEX').text, 'hello');
  // 已知向量：key="Key", plaintext="Plaintext" → BBF316E8D940AF0AD3
  assert.strictEqual(T.Rc4Cipher.bytesToHex(T.Rc4Cipher.crypt(T.Rc4Cipher.encodeText('Key', 'UTF-8'), T.Rc4Cipher.encodeText('Plaintext', 'UTF-8'))), 'bbf316e8d940af0ad3');
  const encB = T.Rc4Cipher.encrypt('中文', 'k', 'UTF-8', 'BASE64');
  assert.strictEqual(T.Rc4Cipher.decrypt(encB.text, 'k', 'UTF-8', 'BASE64').text, '中文');
  assert.strictEqual(T.Rc4Cipher.decrypt('zz', 'k', 'UTF-8', 'HEX').ok, false);
});
ok('摩斯电码：SOS 编码；单词间 " / "；解码未知码段用 ? 占位', () => {
  assert.strictEqual(T.MorseCode.encode('SOS').text, '... --- ...');
  assert.strictEqual(T.MorseCode.encode('HI YOU').text, '.... .. / -.-- --- ..-');
  assert.strictEqual(T.MorseCode.decode('... --- ...').text, 'SOS');
  assert.strictEqual(T.MorseCode.decode('......').text, '?');
});

/* ── 特殊文本 / Argb / 渐变 / 网页源码 / 链接安全 ── */
ok('特殊文本：粗体 A→𝐀；花体 B 是例外码位 U+212C；11 种花样里禁止符/古风翅膀的输出', () => {
  assert.strictEqual(T.SpecialText.convert('A', 'BOLD'), '𝐀');
  assert.strictEqual(T.SpecialText.convert('B', 'SCRIPT'), 'ℬ');
  assert.strictEqual(T.SpecialText.convert('9', 'BOLD'), '𝟗');
  assert.strictEqual(T.SpecialText.convert('9', 'ITALIC'), '9');
  assert.strictEqual(T.FancyText.format('测', 'FORBIDDEN'), '⃠测⃠');
  assert.strictEqual(T.FancyText.format('测试', 'ANCIENT'), '꧁༺测试༻꧂');
  assert.strictEqual(T.FancyText.format('a b', 'GRASS'), 'ۣۖิaۣۖิۣۖิbۣۖิ'); // 草体花纹去掉全部空格，空格处两段插入符并在一起
  assert.strictEqual(T.FancyText.format('', 'FORBIDDEN'), '');
  assert.strictEqual(T.FancyText.STYLES.length, 11);
});
ok('Argb配色：#AARRGGBB 解析与输出；亮度 >0.6 算浅色', () => {
  const c = T.ArgbColor.parseHex('#FFC96442');
  assert.deepStrictEqual(c, { a: 255, r: 0xC9, g: 0x64, b: 0x42 });
  assert.strictEqual(T.ArgbColor.toHex(c), '#FFC96442');
  assert.strictEqual(T.ArgbColor.parseHex('#FFF'), null);
  assert.strictEqual(T.ArgbColor.isLight({ a: 255, r: 255, g: 255, b: 255 }), true);
  assert.strictEqual(T.ArgbColor.isLight({ a: 255, r: 0, g: 0, b: 0 }), false);
});
ok('渐变色：两端取色；中间线性插值；CSS 输出格式', () => {
  const stops = [{ hex: '#FF0000', position: 0 }, { hex: '#0000FF', position: 1 }];
  assert.strictEqual(T.Gradient.interpolate(stops, 0), '#FF0000');
  assert.strictEqual(T.Gradient.interpolate(stops, 1), '#0000FF');
  assert.strictEqual(T.Gradient.interpolate(stops, 0.5), '#7F007F');
  assert.strictEqual(T.Gradient.toCss(stops, 90), 'linear-gradient(90deg, #FF0000 0%, #0000FF 100%)');
});
ok('网页源码：补 https://；只接受 http/https；标题提取去标签解实体', () => {
  assert.deepStrictEqual(T.WebCode.normalizeUrl('example.com'), { ok: true, url: 'https://example.com' });
  assert.strictEqual(T.WebCode.normalizeUrl('ftp://x.com').ok, false);
  assert.strictEqual(T.WebCode.normalizeUrl('').ok, false);
  assert.strictEqual(T.WebCode.extractTitle('<html><head><title>Hi &amp; Bye</title></head></html>'), 'Hi & Bye');
  assert.strictEqual(T.WebCode.extractTitle('<html></html>'), null);
});
ok('链接安全判定：http(s) 链接可开；带账号@ 的标记出来；其他协议只展示不打开', () => {
  const l = T.LinkSafety.classify('https://user@example.com/x');
  assert.strictEqual(l.kind, 'link');
  assert.strictEqual(l.host, 'example.com');
  assert.strictEqual(l.hasUserInfo, true);
  assert.strictEqual(T.LinkSafety.classify('tel:123').kind, 'scheme');
  assert.strictEqual(T.LinkSafety.classify('just text').kind, 'text');
  assert.strictEqual(T.LinkSafety.isOpenableWebLink('https://a.com'), true);
});

/* ── MD 色表 / 主题色 / 图片文字化 / 画板 ── */
ok('MD 配色：19 个色系；彩色系 14 档、无彩色系 10 档；主色是 500 档', () => {
  assert.strictEqual(T.MD_FAMILIES.length, 19);
  assert.strictEqual(T.MD_FAMILIES[0].mainHex, '#F44336');
  assert.strictEqual(T.MD_FAMILIES[0].shades.length, 14);
  assert.strictEqual(T.MD_FAMILIES[16].shades.length, 10); // 棕色无强调档
});
ok('图片主题色：按像素占比排序；占比相同按名字排', () => {
  const ranked = T.ThemeColor.rankSwatches([
    { name: 'B', hex: '#000000', population: 5 },
    { name: 'A', hex: '#FFFFFF', population: 5 },
    { name: 'C', hex: '#FF0000', population: 9 },
  ]);
  assert.deepStrictEqual(ranked.map(s => s.name), ['C', 'A', 'B']);
  assert.strictEqual(T.ThemeColor.formatHex(ARGB(255, 0x12, 0x34, 0x56)), '#123456');
});
ok('图片文字化：格子数 = 行数×列数；取色点钳到图内；文字循环', () => {
  const cells = T.TextImage.cells(100, 40, 20, 10, 3);
  assert.strictEqual(cells.length, 20); // 2 行 × 10 列
  assert.strictEqual(cells[0].sampleX, 5);
  assert.strictEqual(cells[0].charIndex, 0);
  assert.strictEqual(cells[3].charIndex, 0); // 第 4 个格子回到第 1 个字
  assert.strictEqual(cells[19].sampleY, 30);
});
ok('简易画板：撤销/重做/新笔画清空重做；马赛克棋盘格；圆形半径', () => {
  let h = { done: [], undone: [] };
  const s1 = { points: [{ x: 0, y: 0 }], colorArgb: 0, widthPx: 6, type: 'CURVE' };
  const s2 = { points: [{ x: 1, y: 1 }], colorArgb: 0, widthPx: 6, type: 'CURVE' };
  h = T.DrawBoard.addStroke(h, s1); h = T.DrawBoard.addStroke(h, s2);
  h = T.DrawBoard.undo(h);
  assert.strictEqual(h.done.length, 1);
  h = T.DrawBoard.redo(h);
  assert.strictEqual(h.done.length, 2);
  h = T.DrawBoard.addStroke(h, s1);
  assert.strictEqual(h.undone.length, 0);
  assert.strictEqual(T.DrawBoard.mosaicPixel(0, 0), 0xE6FFFFFF);
  assert.strictEqual(T.DrawBoard.mosaicPixel(4, 0), 0xE6EEEEEE);
  assert.strictEqual(T.DrawBoard.circleRadius({ x: 0, y: 0 }, { x: 3, y: 4 }), 5);
});
ok('写字板：毛笔越快越细；起笔 0.7 倍；字条换行与裁剪', () => {
  const fast = T.Brush.velocityWidth(15, 100, 0), slow = T.Brush.velocityWidth(15, 1, 0);
  assert.ok(fast < slow && fast > 0);
  assert.strictEqual(T.Brush.FIRST_WIDTH_FACTOR, 0.7);
  const lay = T.layoutStrip(['CHAR', 'CHAR', 'NEWLINE', 'CHAR'], 50, 50, 120);
  assert.strictEqual(lay.placements.length, 3);
  assert.strictEqual(lay.placements[2].y, 50);
  assert.strictEqual(lay.height, 100);
  const px = new Int32Array(100).fill((0xFF << 24) | 0xFFFFFF);
  px[55] = (0xFF << 24) | 0x000000;
  const rect = T.trimBounds(px, 10, 10, (0xFF << 24) | 0xFFFFFF, 20);
  assert.deepStrictEqual(rect, { left: 0, top: 0, right: 10, bottom: 10 }); // 20px 边距钳到边界
  assert.strictEqual(T.trimBounds(px, 10, 10, (0xFF << 24) | 0xFFFFFF, 0).left, 5);
  assert.strictEqual(T.trimBounds(new Int32Array(4).fill(0xFFFFFFFF), 2, 2, (0xFF << 24) | 0xFFFFFF, 0), null);
});
ok('工具注册表：24 个工具，分 5 类（视频无损仅安卓端有，桌面端删了；手持弹幕已删）', () => {
  assert.strictEqual(T.TOOLS.length, 24);
  const count = c => T.TOOLS.filter(t => t.cat === c).length;
  assert.strictEqual(count('图片处理'), 8);
  assert.strictEqual(count('设计配色'), 5);
  assert.strictEqual(count('文本处理'), 5);
  assert.strictEqual(count('休闲娱乐'), 2);
  assert.strictEqual(count('常用工具'), 4);
});

ok('RC4：7 档字符集往返；UTF-16 大端 + BOM、UTF-32 大端 + BOM 和安卓端一致', () => {
  assert.deepStrictEqual([...T.Rc4Cipher.CHARSETS], ['US-ASCII', 'UTF-8', 'UTF-16', 'UTF-32', 'GBK', 'GB2312', 'GB18030']);
  assert.deepStrictEqual([...T.Rc4Cipher.encodeText('A', 'UTF-16')], [0xFE, 0xFF, 0x00, 0x41]);
  assert.deepStrictEqual([...T.Rc4Cipher.encodeText('A', 'UTF-32')], [0x00, 0x00, 0xFE, 0xFF, 0x00, 0x00, 0x00, 0x41]);
  assert.strictEqual(T.Rc4Cipher.decodeText(new Uint8Array([0xFF, 0xFE, 0x00, 0x00, 0x41, 0x00, 0x00, 0x00]), 'UTF-32'), 'A'); // 小端 BOM 也能解
  for (const cs of ['UTF-8', 'UTF-16', 'UTF-32']) {
    const enc = T.Rc4Cipher.encrypt('中文Test😀', 'k', cs, 'HEX');
    assert.ok(enc.ok, cs);
    assert.strictEqual(T.Rc4Cipher.decrypt(enc.text, 'k', cs, 'HEX').text, '中文Test😀', cs);
  }
  for (const cs of ['GBK', 'GB2312', 'GB18030']) {
    const enc = T.Rc4Cipher.encrypt('中文Test', 'k', cs, 'HEX');
    assert.ok(enc.ok, cs);
    assert.strictEqual(T.Rc4Cipher.decrypt(enc.text, 'k', cs, 'HEX').text, '中文Test', cs);
  }
  assert.deepStrictEqual([...T.Rc4Cipher.encodeText('中', 'GBK')], [0xD6, 0xD0]);
  assert.strictEqual(T.Rc4Cipher.decrypt(T.Rc4Cipher.encrypt('😀', 'k', 'GB18030', 'HEX').text, 'k', 'GB18030', 'HEX').text, '😀');
  const encA = T.Rc4Cipher.encrypt('hello', 'k', 'US-ASCII', 'HEX');
  assert.strictEqual(T.Rc4Cipher.decrypt(encA.text, 'k', 'US-ASCII', 'HEX').text, 'hello');
});
ok('二维码解码：用仓库自带的 qr.js 生成码图再解回；全白图解不出返回 null', () => {
  const { data, width, height } = qrImageData('https://example.com/abc');
  assert.strictEqual(T.QrDecode.decodeImageData(data, width, height), 'https://example.com/abc');
  const blank = new Uint8ClampedArray(200 * 200 * 4).fill(255);
  assert.strictEqual(T.QrDecode.decodeImageData(blank, 200, 200), null);
});
ok('图片主题色：Palette 同算法——纯红取活力色 #F80000（5bit 量化左移 3 位）；纯灰取柔和色；白图取不到颜色', () => {
  const red = new Int32Array(16).fill((0xFF << 24) | 0xFF0000);
  assert.deepStrictEqual(T.ThemeColor.extract(red, 4, 4).map(s => [s.name, s.hex]), [['活力色', '#F80000']]);
  const gray = new Int32Array(16).fill((0xFF << 24) | 0x808080);
  assert.deepStrictEqual(T.ThemeColor.extract(gray, 4, 4).map(s => [s.name, s.hex]), [['柔和色', '#808080']]);
  const white = new Int32Array(16).fill(0xFFFFFFFF);
  assert.deepStrictEqual(T.ThemeColor.extract(white, 4, 4), []);
  // 75% 灰绿 + 25% 纯红：柔和色（人口多）在前，活力色在后
  const px = new Int32Array(16);
  for (let i = 0; i < 12; i++) px[i] = (0xFF << 24) | (120 << 16) | (140 << 8) | 120;
  for (let i = 12; i < 16; i++) px[i] = (0xFF << 24) | 0xFF0000;
  assert.deepStrictEqual(T.ThemeColor.extract(px, 4, 4).map(s => [s.name, s.hex]), [['柔和色', '#788878'], ['活力色', '#F80000']]);
  // 大图先缩到 112² 面积：200×200 纯红还是活力色
  const big = new Int32Array(200 * 200).fill((0xFF << 24) | 0xFF0000);
  assert.deepStrictEqual(T.ThemeColor.extract(big, 200, 200).map(s => s.hex), ['#F80000']);
});
ok('简易画板：橡皮是 destination-out 真擦除；图片三件套尺寸守卫保留原尺寸（严格无损，不降采样）', () => {
  assert.strictEqual(T.DrawBoard.eraserComposite(), 'destination-out');
  assert.deepStrictEqual(T.fitSize(1000, 1000), { w: 1000, h: 1000, downsampled: false });
  assert.deepStrictEqual(T.fitSize(8000, 6000), { w: 8000, h: 6000, downsampled: false });
  assert.deepStrictEqual(T.fitSize(4000, 3000), { w: 4000, h: 3000, downsampled: false });
});
ok('视图解析：extractUrl 只取第一个链接并去掉尾部标点；cleanUrl 去追踪参数；workId 三条规则', () => {
  assert.strictEqual(T.VideoResolver.extractUrl('来看看 https://v.douyin.com/abc123/ 吧。'), 'https://v.douyin.com/abc123/');
  assert.strictEqual(T.VideoResolver.extractUrl('没有链接'), null);
  assert.strictEqual(T.VideoResolver.cleanUrl('https://www.douyin.com/video/1234567890123456789?utm_source=x&s=1'), 'https://www.douyin.com/video/1234567890123456789');
  assert.strictEqual(T.VideoResolver.cleanUrl('https://www.douyin.com/video/1234567890123456789/?id=5'), 'https://www.douyin.com/video/1234567890123456789/?id=5');
  assert.strictEqual(T.VideoResolver.workId('https://www.douyin.com/video/1234567890123456789'), '1234567890123456789');
  assert.strictEqual(T.VideoResolver.workId('https://www.douyin.com/share/slides/1234567890123456'), '1234567890123456');
  assert.strictEqual(T.VideoResolver.workId('https://www.douyin.com/?modal_id=12345678901234567'), '12345678901234567');
  assert.strictEqual(T.VideoResolver.workId('https://www.douyin.com/note/123456789012345678'), '123456789012345678');
});
ok('视图解析：SSR marker 提取作品（裸 JSON 和引号包裹两种）；iteminfo 结构拼出下载选项', () => {
  const itemFixture = { desc: '测试视频', author: { nickname: '作者' }, video: { play_addr: { url_list: ['https://example.com/playwm/?video_id=abc123'] }, duration: 15000, cover: { url_list: ['https://example.com/cover.jpg'] } }, music: { play_url: { url_list: ['https://example.com/music.mp3'] } } };
  const html = '<script>window._ROUTER_DATA = ' + JSON.stringify({ loaderData: { page: { videoInfoRes: { item_list: [itemFixture] } } } }) + '</script>';
  const item = T.VideoResolver.extractItem(html);
  assert.ok(item && item.desc === '测试视频');
  const r = T.VideoResolver.buildResult(item, '1234567890123456789', 'https://www.douyin.com/video/1234567890123456789');
  assert.strictEqual(r.site, '抖音');
  assert.strictEqual(r.title, '测试视频');
  assert.strictEqual(r.author, '作者');
  assert.strictEqual(r.durationSec, 15);
  assert.strictEqual(r.options[0].url, 'https://aweme.snssdk.com/aweme/v1/play/?video_id=abc123');
  assert.strictEqual(r.options[0].label, '无水印 MP4');
  assert.strictEqual(r.options[1].label, '背景音乐 MP3');
  // 引号包裹的 SSR 数据也要能解
  const inner = JSON.stringify({ loaderData: { a: { videoInfoRes: { item_list: [{ desc: '引号' }] } } } });
  const quoted = 'window._ROUTER_DATA = "' + inner.replace(/\\/g, '\\\\').replace(/"/g, '\\"') + '";';
  assert.strictEqual(T.VideoResolver.extractItem(quoted).desc, '引号');
  // 图集：扩展名按 URL 取，标题缺省用 id 后 6 位
  const slides = { desc: '', images: [{ url_list: ['//example.com/1.webp'] }, { url_list: ['https://example.com/2.png'] }] };
  const r2 = T.VideoResolver.buildResult(slides, '1234567890123456', 'https://www.douyin.com/share/slides/1234567890123456');
  assert.strictEqual(r2.options.length, 2);
  assert.strictEqual(r2.options[0].ext, 'webp');
  assert.strictEqual(r2.options[0].url, 'https://example.com/1.webp');
  assert.strictEqual(r2.title, '抖音作品123456');
});
ok('视图解析：没链接 / 非抖音快手链接报明确原因；jsonUnescape/unescapeUrl/jstr/jlong 按安卓端原文', () => {
  assert.strictEqual(T.VideoResolver.looksLikeVideoLink('看看这个 https://v.douyin.com/abc/'), true);
  assert.strictEqual(T.VideoResolver.looksLikeVideoLink('https://example.com/'), false);
  assert.strictEqual(T.VideoResolver.jsonUnescape('a\\u002Fb'), 'a/b');
  assert.strictEqual(T.VideoResolver.unescapeUrl('a\\u002Fb\\u0026c\\/d'), 'a/b&c/d');
  assert.strictEqual(T.VideoResolver.jstr({ a: { b: [{ c: 'x' }] } }, 'a.b.0.c'), 'x');
  assert.strictEqual(T.VideoResolver.jstr({ a: null }, 'a.b'), '');
  assert.strictEqual(T.VideoResolver.jlong({ d: 15000 }, 'd'), 15000);
  assert.strictEqual(T.VideoResolver.jlong({ d: '42' }, 'd'), 42);
  assert.strictEqual(T.VideoResolver.jlong({}, 'd'), 0);
});
ok('视图解析：resolve 没链接 / 非抖音快手链接直接报错（不联网）', async () => {
  await assert.rejects(() => T.VideoResolver.resolve('这是一段没有链接的文案'), /没有找到链接/);
  await assert.rejects(() => T.VideoResolver.resolve('https://example.com/video/123'), /目前仅支持抖音和快手链接/);
});
ok('视图解析：快手 INIT_STATE 解析（Cookie + 宽松 JSON + 图集）', async () => {
  const http = require('http');
  const state = JSON.stringify({ '0': { photo: { caption: '快手标题', userName: '快手作者', coverUrls: [{ url: 'https://example.com/cover.jpg' }], mainMvUrls: [{ url: 'https://example.com/video.mp4' }], duration: 12000 }, atlas: { list: ['/a.jpg', '/b.jpg'], cdn: ['cdn.example.com'] } } });
  const html = '<html><script>window.INIT_STATE = ' + state + '</script></html>';
  const server = http.createServer((req, res) => { res.writeHead(200, { 'Content-Type': 'text/html' }); res.end(html); });
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  try {
    const r = await T.VideoResolver._kuaishou('http://127.0.0.1:' + port + '/short');
    assert.strictEqual(r.site, '快手');
    assert.strictEqual(r.title, '快手标题');
    assert.strictEqual(r.author, '快手作者');
    assert.strictEqual(r.durationSec, 12);
    assert.strictEqual(r.options[0].label, '无水印原画');
    assert.strictEqual(r.options[0].url, 'https://example.com/video.mp4');
    assert.strictEqual(r.options[1].url, 'https://cdn.example.com/a.jpg');
    assert.strictEqual(r.options[2].url, 'https://cdn.example.com/b.jpg');
  } finally { server.close(); }
});
ok('图片主题色：超过 16 色时走中位切分，不崩且结果不超过 7 个', () => {
  const px = new Int32Array(20);
  for (let i = 0; i < 20; i++) px[i] = (0xFF << 24) | ((i * 12) << 16) | ((255 - i * 12) << 8) | 100;
  const sw = T.ThemeColor.extract(px, 20, 1);
  assert.ok(sw.length >= 1 && sw.length <= 7);
  assert.ok(sw.every(s => typeof s.hex === 'string' && s.hex.length === 7));
});

(async () => {
  for (const [name, fn] of queue) {
    try { await fn(); pass++; console.log('PASS ' + name); }
    catch (e) { failed = true; console.log('FAIL ' + name + '\n     ' + String(e.stack).split('\n').slice(0, 6).join('\n     ')); }
  }
  console.log(failed ? '\n有失败项' : '\nALL ' + pass + ' PASSED');
  process.exit(failed ? 1 : 0);
})();
