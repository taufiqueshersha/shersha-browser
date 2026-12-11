(function() {
  if (window.__shershaGeckoCaptchaInit) return;
  window.__shershaGeckoCaptchaInit = true;
  var lastCaptchaInput = null;

  function isVisible(el) {
    return !!(el && (el.offsetParent !== null || el.getClientRects().length > 0));
  }

  function labelHint(el) {
    try {
      if (el.id) {
        var lb = document.querySelector('label[for="' + el.id + '"]');
        if (lb) return lb.innerText || '';
      }
      if (el.parentElement) return (el.parentElement.innerText || '').slice(0, 80);
    } catch (e) {}
    return '';
  }

  function isCaptchaInput(el) {
    if (!el || el.tagName !== 'INPUT' || !isVisible(el)) return false;
    var t = (el.type || 'text').toLowerCase();
    if (t === 'hidden' || t === 'submit' || t === 'button' || t === 'checkbox' || t === 'radio' || t === 'password' || t === 'file' || t === 'email') return false;
    var s = ((el.id || '') + ' ' + (el.name || '') + ' ' + (el.placeholder || '') + ' ' + (el.className || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + labelHint(el)).toLowerCase();
    return /captcha|sec_?code|verif|imgcode|txtcode|security|kaptcha|chapcha/.test(s);
  }

  function findFirstCaptchaInput() {
    var inputs = document.querySelectorAll('input');
    for (var i = 0; i < inputs.length; i++) {
      if (isCaptchaInput(inputs[i])) return inputs[i];
    }
    return null;
  }

  function findCaptchaMedia(nearEl) {
    var imgs = Array.prototype.slice.call(document.querySelectorAll('img, canvas, svg'));
    var best = null, bestScore = -1;
    for (var i = 0; i < imgs.length; i++) {
      var m = imgs[i];
      if (!isVisible(m)) continue;
      var r = m.getBoundingClientRect();
      var w = Number(m.naturalWidth || r.width || 0);
      var h = Number(m.naturalHeight || r.height || 0);
      if (w < 20 || h < 12 || w > 500 || h > 250) continue;
      var s = ((m.id || '') + ' ' + (m.name || '') + ' ' + (m.alt || '') + ' ' + (m.className || '') + ' ' + (m.src || '')).toLowerCase();
      var score = 0;
      if (/captcha|seccode|verif|code|rand|kaptcha|ashx|jcaptcha|chapcha/.test(s)) score += 100;
      if (m.tagName === 'CANVAS') score += 15;
      if (nearEl) {
        var r1 = nearEl.getBoundingClientRect();
        var dist = Math.abs(r1.top - r.top) + Math.abs(r1.left - r.left);
        if (dist < 400) score += (400 - dist) / 10;
      }
      if (score > bestScore) {
        bestScore = score;
        best = m;
      }
    }
    return bestScore >= 15 ? best : null;
  }

  function fillInput(target, code) {
    if (!target || !code) return;
    var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
    if (setter) setter.call(target, code);
    else target.value = code;
    target.dataset.shershaAutoFilled = '1';
    target.dispatchEvent(new Event('input', { bubbles: true }));
    target.dispatchEvent(new Event('change', { bubbles: true }));
    target.dispatchEvent(new Event('blur', { bubbles: true }));
  }

  function scanAndSend(nearEl, force) {
    var target = nearEl || lastCaptchaInput || findFirstCaptchaInput();
    if (!target) return;
    lastCaptchaInput = target;
    if (!force && target.value && target.value.trim().length > 0) return;

    var media = findCaptchaMedia(target);
    var payload = null;
    function rectPayload(el, hasM) {
      var r = el.getBoundingClientRect();
      var vv = window.visualViewport;
      var vw = (vv && vv.width) ? vv.width : (window.innerWidth || document.documentElement.clientWidth || 1);
      var vh = (vv && vv.height) ? vv.height : (window.innerHeight || document.documentElement.clientHeight || 1);
      var ox = (vv && vv.offsetLeft) ? vv.offsetLeft : 0;
      var oy = (vv && vv.offsetTop) ? vv.offsetTop : 0;
      return {
        type: 'FALLBACK',
        rx: Math.max(0, (r.left - ox) / vw),
        ry: Math.max(0, (r.top - oy) / vh),
        rw: Math.max(0.05, r.width / vw),
        rh: Math.max(0.03, r.height / vh),
        hasMedia: hasM
      };
    }
    if (!media) {
      payload = rectPayload(target, false);
    } else {
      if (media.tagName === 'IMG' && (!media.complete || !media.naturalWidth)) {
        media.addEventListener('load', function() { scanAndSend(target, force); }, { once: true });
        return;
      }
      var sig = (media.src || 'canvas') + '|' + (media.naturalWidth || media.width || 0);
      if (!force && target.dataset.shershaLastSig === sig && target.value) return;
      target.dataset.shershaLastSig = sig;
      try {
        var w = media.naturalWidth || media.width || media.clientWidth || 180;
        var h = media.naturalHeight || media.height || media.clientHeight || 50;
        var c = document.createElement('canvas');
        c.width = w * 3;
        c.height = h * 3;
        var ctx = c.getContext('2d');
        ctx.fillStyle = '#FFFFFF';
        ctx.fillRect(0, 0, c.width, c.height);
        ctx.drawImage(media, 0, 0, c.width, c.height);
        payload = { type: 'OCR', dataUrl: c.toDataURL('image/png') };
      } catch (e) {
        payload = rectPayload(media, true);
      }
    }

    try {
      browser.runtime.sendNativeMessage('shershaCaptcha', payload).then(function(resp) {
        if (resp && resp.code) {
          fillInput(target, resp.code);
        }
      }).catch(function() {
        target.dataset.shershaLastSig = '';
      });
    } catch (e) {
      target.dataset.shershaLastSig = '';
    }
  }

  document.addEventListener('load', function(e) {
    var m = e.target;
    if (m && m.tagName === 'IMG') {
      var t = lastCaptchaInput || findFirstCaptchaInput();
      if (t && (!t.value || t.dataset.shershaAutoFilled === '1')) {
        var curMedia = findCaptchaMedia(t);
        if (curMedia === m) {
          t.value = '';
          scanAndSend(t, true);
        }
      }
    }
  }, true);

  document.addEventListener('focusin', function(e) {
    if (isCaptchaInput(e.target)) {
      lastCaptchaInput = e.target;
      if (!e.target.value) scanAndSend(e.target, true);
    }
  }, true);

  var obsTimer = null;
  if (typeof MutationObserver !== 'undefined' && document.body) {
    new MutationObserver(function() {
      clearTimeout(obsTimer);
      obsTimer = setTimeout(function() { scanAndSend(null, false); }, 450);
    }).observe(document.body, { childList: true, subtree: true });
  }

  function scheduleSpaScan() {
    setTimeout(function() { scanAndSend(null, false); }, 350);
    setTimeout(function() { scanAndSend(null, false); }, 1000);
  }
  window.addEventListener('popstate', scheduleSpaScan);
  window.addEventListener('hashchange', scheduleSpaScan);
  try {
    var origPush = history.pushState;
    history.pushState = function() {
      var r = origPush.apply(this, arguments);
      scheduleSpaScan();
      return r;
    };
    var origReplace = history.replaceState;
    history.replaceState = function() {
      var r = origReplace.apply(this, arguments);
      scheduleSpaScan();
      return r;
    };
  } catch (e) {}

  scanAndSend(null, false);
  setTimeout(function() { scanAndSend(null, false); }, 400);
  setTimeout(function() { scanAndSend(null, false); }, 1200);
  setTimeout(function() { scanAndSend(null, false); }, 2500);
})();
