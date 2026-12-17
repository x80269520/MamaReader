function reader(enabled) {
  const id = 'mama-clean-sheet';
  const previous = window.__mamaObserver;
  if (previous && previous.disconnect) previous.disconnect();
  const old = document.getElementById(id);
  if (old) old.remove();
  if (!enabled || !document.body) return;
  const sheet = document.createElement('style');
  sheet.id = id;
  const base = [
    'iframe,video,audio,picture,img,canvas,embed,object,ins.adsbygoogle,',
    '[data-ad-slot],[data-ad-client],[id^="google_ads"],[id^="div-gpt-ad"],',
    '.advertisement,.ad-container,.ad-wrapper,.ad-slot,.ads,.ad-banner,',
    '[data-mama-float]{display:none!important}',
    'body *{background-image:none!important}'
  ].join('');
  const focus = [
    'body [data-mama-path] > :not([data-mama-path]):not([data-mama-keep]),',
    'body > :not([data-mama-path]):not([data-mama-keep]){display:none!important}',
    'html,body,body [data-mama-path]{height:auto!important;min-height:0!important;',
    'max-height:none!important;overflow:visible!important;position:static!important;',
    'display:block!important;padding:0!important;margin:0!important;width:auto!important}',
    'body [data-mama-keep]{margin:12px 16px!important;padding:0!important;',
    'overflow-wrap:anywhere!important;line-height:1.9!important}',
    'body .whitespace-pre-line[data-mama-keep]{white-space:pre-line!important;font-size:17px!important}',
    'body h1[data-mama-keep]{font-size:21px!important}',
    'body button[data-mama-keep]{width:auto!important;height:auto!important;',
    'padding:8px!important;border:1px solid!important;font-size:17px!important}',
    'body button[data-mama-keep]:disabled{opacity:.45}'
  ].join('');
  sheet.textContent = base;
  document.head.appendChild(sheet);
  let active = true;
  const site = /(^|\.)celebuzzz\.com$/i.test(location.hostname);
  function update() {
    if (!active) return;
    const blocks = site ? Array.from(document.querySelectorAll('main .whitespace-pre-line'))
      .filter(el => el.textContent.trim().length) : [];
    const targeted = blocks.length && location.pathname.startsWith('/article/');
    if (targeted) {
      const title = document.querySelector('main h1');
      if (title) blocks.push(title);
      document.querySelectorAll('main button,main a').forEach(el => {
        if (/^[上下]一?[頁页章]$/.test(el.textContent.trim())) blocks.push(el);
      });
      for (const el of blocks) {
        el.setAttribute('data-mama-keep','');
        for (let p = el.parentElement; p && p !== document.body; p = p.parentElement) {
          p.setAttribute('data-mama-path','');
        }
      }
    }
    const css = targeted ? base + focus : base;
    if (sheet.textContent !== css) sheet.textContent = css;
    document.querySelectorAll('video,audio').forEach(el => el.pause());
    if (!targeted) {
      document.querySelectorAll('div,aside,section,footer,header').forEach(el => {
        if (el.hasAttribute('data-mama-float')) return;
        const pos = getComputedStyle(el).position;
        if ((pos === 'fixed' || pos === 'sticky') &&
            el.querySelector('iframe,video,ins.adsbygoogle,[data-ad-slot]') &&
            !el.querySelector('article,main')) el.setAttribute('data-mama-float','');
      });
    }
  }
  let timer;
  const observer = new MutationObserver(() => {
    if (!timer) timer = setTimeout(() => { timer = null; update(); }, 160);
  });
  function quiet(e) {
    if (e.target instanceof HTMLMediaElement) e.target.pause();
  }
  window.__mamaObserver = { disconnect() {
    active = false;
    observer.disconnect();
    clearTimeout(timer);
    document.removeEventListener('play',quiet,true);
  }};
  update();
  document.addEventListener('play',quiet,true);
  observer.observe(document.body,{childList:true,subtree:true,characterData:true});
}
