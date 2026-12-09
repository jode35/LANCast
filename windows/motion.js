/* 瞬流 v16 动效编排（Windows）：只负责「错峰延迟」和「动态新增元素的入场」，
 * 动画本体全在 motion.css。本文件是经典 script，必须自包 IIFE、不得声明任何全局
 * const/let/function —— 与 renderer.js 等同页脚本共用全局作用域，撞名会让整页脚本死掉
 * （v17 事故教训，见 AGENTS.md）。 */
(function () {
  'use strict';
  var reduce = false;
  try { reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches; } catch (e) { /* 查不到就照常 */ }
  if (reduce) return;

  function stagger(nodes, step, cap) {
    var n = Math.min(nodes.length, cap || 14);
    for (var i = 0; i < n; i++) {
      nodes[i].style.setProperty('--lc-delay', (i * (step || 55)) + 'ms');
    }
  }

  /* 首页卡片错峰：按 DOM 顺序逐个延迟（Anime.js 的 stagger 思路） */
  function staggerHome() {
    stagger(Array.prototype.slice.call(document.querySelectorAll('#home .card, #home .statusBar')), 60, 10);
  }
  /* 工具栏卡片错峰：工具是打开工具页时才渲染的，所以每次变可见时重排一次 */
  function staggerTools() {
    stagger(Array.prototype.slice.call(document.querySelectorAll('#tools .toolBtn')), 28, 30);
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', staggerHome);
  } else {
    staggerHome();
  }

  /* 动态新增的行：补一个入场动画。
   * v17.4 修复「已配对设备栏一直抽搐」：.peer 行会被 renderPeers 随发现广播频繁整表重建，
   * 每次重建都重播入场动画 = 肉眼可见的抖动，所以设备行一律不加入场动画；
   * .xf 传输行是复用节点（一条传输建一次），保留入场。聊天消息已有 CSS 入场，跳过。 */
  var mo = new MutationObserver(function (muts) {
    for (var i = 0; i < muts.length; i++) {
      var added = muts[i].addedNodes;
      for (var j = 0; j < added.length; j++) {
        var el = added[j];
        if (el.nodeType !== 1) continue;
        if (el.classList && el.classList.contains('xf')) {
          el.classList.add('lc-in');
        }
        if (el.classList && el.classList.contains('toolBtn')) staggerTools();
      }
    }
  });
  /* v17.5 丝滑：#tools 的 hidden 切换单独用一个只盯它的属性观察者，
   * 不再让全页观察者监听所有属性变化（聊天/传输高频更新时那是白白抢帧）。 */
  var toolsMo = new MutationObserver(function () {
    var t = document.getElementById('tools');
    if (t && !t.hidden) staggerTools();
  });
  function watchTools() {
    var t = document.getElementById('tools');
    if (t) toolsMo.observe(t, { attributes: true, attributeFilter: ['hidden'] });
  }
  /* v17.2 Lottie（GitHub airbnb/lottie-web 官方播放器 + 标准模板 JSON）：
   * 盯着状态栏文字：搜索/连接/等待中 → 雷达循环；出现「已连接/成功」→ 对勾播一次后收起；
   * 其它状态收起。播放器没加载成功就静默跳过，不影响主功能。 */
  var lcAnim = null;
  var lcMode = '';
  function lcLottie(mode) {
    var box = document.getElementById('lcLottie');
    if (!box || typeof lottie === 'undefined') return;
    if (mode === lcMode) return;
    lcMode = mode;
    if (lcAnim) { lcAnim.destroy(); lcAnim = null; }
    if (!mode) { box.hidden = true; return; }
    box.hidden = false;
    lcAnim = lottie.loadAnimation({
      container: box,
      renderer: 'svg',
      loop: mode === 'radar',
      autoplay: true,
      path: mode === 'radar' ? 'lottie/radar.json' : 'lottie/check.json'
    });
    if (mode === 'check') {
      lcAnim.addEventListener('complete', function () {
        setTimeout(function () { lcLottie(''); }, 350);
      });
    }
  }
  function lcWatchStatus() {
    var st = document.getElementById('status');
    if (!st) return;
    var check = function () {
      var t = st.textContent || '';
      if (/已连接|连接成功|配对成功|发送成功|传输完成/.test(t)) lcLottie('check');
      else if (/搜索|扫描|连接中|等待|正在|配对中/.test(t)) lcLottie('radar');
      else lcLottie('');
    };
    new MutationObserver(check).observe(st, { childList: true, characterData: true, subtree: true });
    check();
  }

  function startObserve() {
    if (!document.body) return;
    mo.observe(document.body, { childList: true, subtree: true });
    watchTools();
    lcWatchStatus();
  }
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', startObserve);
  } else {
    startObserve();
  }
})();
