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
    '.video-js,.jwplayer,.plyr,.vjs-control-bar,.jw-controls,.ima-ad-container,',
    '.ad-overlay,.ad-interstitial,.video-ad,.floating-ad,[id^="google_vignette"],',
    '[data-mama-float]{display:none!important}',
    'body *{background-image:none!important}',
    'html[data-mama-scroll],html[data-mama-scroll] body{overflow:visible!important;height:auto!important;max-height:none!important;touch-action:auto!important}'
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
    if (!sheet.isConnected) (document.head || document.documentElement).appendChild(sheet);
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
    const media = 'video,iframe,ins.adsbygoogle,[data-ad-slot],.jwplayer,.video-js,.plyr,canvas';
    const player = /(?:^|[-_ ])(?:player|vast|vpaid|outstream|preroll|interstitial|vignette|videoad|adslot|adunit|adbox|ads?)(?:[-_ ]|$)/i;
    const protect = 'article,main,#content,.chapter-content,form,[data-mama-keep]';
    let blocked = false;
    document.querySelectorAll('div,aside,section,footer,header,dialog,[role="dialog"],[popover]').forEach(el => {
      const pos = getComputedStyle(el).position;
      if (!['fixed','sticky','absolute'].includes(pos) && !el.matches('dialog,[popover]')) return;
      if (el.matches(protect) || el.querySelector(protect)) return;
      const text = el.textContent.trim();
      if (/[上下]一?[章頁页回]|登入|登錄|登录|訂閱|订阅|付費|付费/.test(text) ||
          el.querySelector('a[rel~=next],a[rel~=prev]')) return;
      const controls = /\b\d{1,2}:\d{2}\b/.test(text) &&
        (el.querySelector('button,[role=button],svg,input[type=range]') || /[×✕▶]/.test(text));
      if (!player.test(el.id+' '+el.className) && !controls &&
          !el.querySelector(media) && !(/廣告|广告|Advertisement/i.test(text) && text.length < 90)) return;
      if (el.querySelector('p') && text.length > 240) return;
      blocked = true;
      if (!el.hasAttribute('data-mama-float')) el.setAttribute('data-mama-float','');
      if (el.tagName === 'DIALOG' && el.close && el.open) el.close();
    });
    document.querySelectorAll('a[target="_blank"]').forEach(a => {
      if (a.origin === location.origin && (a.rel === 'next' || a.rel === 'prev' ||
          /[上下]一?[章頁页回]|next|prev|次の|다음/i.test(a.textContent))) {
        a.setAttribute('data-mama-blank','');
        a.target = '_self';
      }
    });
    document.documentElement.toggleAttribute('data-mama-scroll',blocked);
  }
  let timer;
  const observer = new MutationObserver(() => {
    if (!timer) timer = requestAnimationFrame(() => { timer = null; update(); });
  });
  function quiet(e) {
    if (e.target instanceof HTMLMediaElement) e.target.pause();
  }
  window.__mamaObserver = { disconnect() {
    active = false;
    observer.disconnect();
    cancelAnimationFrame(timer);
    document.querySelectorAll('[data-mama-blank]').forEach(a => {
      a.target = '_blank';
      a.removeAttribute('data-mama-blank');
    });
    document.documentElement.removeAttribute('data-mama-scroll');
    document.querySelectorAll('[data-mama-float]').forEach(el=>el.removeAttribute('data-mama-float'));
    document.removeEventListener('play',quiet,true);
  }};
  update();
  document.addEventListener('play',quiet,true);
  observer.observe(document.documentElement,{childList:true,subtree:true,characterData:true,
    attributes:true,attributeFilter:['class','style','open','hidden','id']});
}
