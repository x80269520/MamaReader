function position(saved, cueOnly, tap) {
  if (tap) {
    const el = document.elementFromPoint(innerWidth*tap[0],innerHeight*tap[1]);
    if (!el) return {};
    for (let p=el; p && p!==document.body; p=p.parentElement) {
      if (['fixed','sticky'].includes(getComputedStyle(p).position)) return {};
    }
    const a = el.closest('a[href]');
    if (!a) return {text:!!el.closest('article,main,p,pre,blockquote,#content,.chapter-content') &&
      !el.closest('button,input,select,textarea,[role],[onclick],[contenteditable]')};
    const label = a.innerText.replace(/[\s<《«‹>»›→←]+/g,'');
    if (!/^(?:[上下]一?[章回節节頁页話话]|[前後]一[章頁页]|次(?:へ|の話|のページ|のエピソード)|前(?:へ|の話|のページ|のエピソード)|(?:다음|이전)(?:화|회|편|페이지)|(?:next|prev|previous)(?:chapter|episode|page|part)?)$/i.test(label)) return {};
    const url = new URL(a.href,location.href);
    if (url.origin !== location.origin || url.username || url.password || a.hasAttribute('download') ||
        url.pathname+url.search === location.pathname+location.search ||
        /(?:^|[\/_.-])(?:ads?|advert|click|promo|offer|shop|redirect|out|go|track|jump|sponsor)(?:[\/_.-]|$)/i.test(decodeURIComponent(url.pathname)) ||
        /(?:https?:|\/\/|(?:^|[?&])(?:url|target|dest|redirect|link|to|next|return)=)/i.test(decodeURIComponent(url.search))) return {};
    return {chapterUrl:url.href};
  }
  const root = document.querySelector('#chaptercontent,#chapterContent,#content,.chapter-content,.read-content,.novel-content,article,main') || document.body;
  if (!root) return null;
  const blocks = Array.from(root.querySelectorAll('p,.whitespace-pre-line,pre,blockquote,div'))
    .filter(el => el.offsetHeight && !el.querySelector('p,div,pre,blockquote') && el.textContent.trim().length >= 4);
  if (!blocks.length) blocks.push(root);
  const key = el => el.textContent.trim().slice(0,64);
  const lineSize = el => parseFloat(getComputedStyle(el).lineHeight) || parseFloat(getComputedStyle(el).fontSize)*1.5 || 24;
  // A single text node can span hundreds of lines. Record the actual visible
  // character, with a short context to relocate it after edits or reflow.
  function locate(mark) {
    const range = document.createRange();
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    let n, ordinal = 0, best = null, distance = Infinity;
    while ((n = walker.nextNode())) {
      if (!n.data.trim() || n.parentElement.closest('script,style,textarea,[contenteditable],noscript')) continue;
      ordinal++;
      if (mark) {
        const at = n.data.slice(mark.start,mark.start+mark.sample.length) === mark.sample ?
          mark.start : n.data.indexOf(mark.sample);
        if (at < 0 || Math.abs(ordinal-mark.ordinal) >= distance) continue;
        const k = at + mark.delta;
        if (k < 0 || k >= n.length) continue;
        range.setStart(n,k); range.setEnd(n,k+1);
        const box = range.getBoundingClientRect();
        if (!box.height) continue;
        best = scrollY + box.top - mark.inset * box.height;
        distance = Math.abs(ordinal-mark.ordinal);
        if (!distance) break;
        continue;
      }
      range.selectNodeContents(n);
      const r = range.getBoundingClientRect();
      if (!r.height || r.bottom < 1 || r.top > innerHeight) continue;
      const parent = n.parentElement;
      if (getComputedStyle(parent).visibility !== 'visible') continue;
      let fixed = false;
      for (let p=parent; p && p!==document.body; p=p.parentElement) {
        if (['fixed','sticky'].includes(getComputedStyle(p).position)) { fixed=true; break; }
      }
      if (fixed) continue;
      let lo=0, hi=n.length;
      while (lo<hi) {
        const mid=(lo+hi)>>1;
        range.setStart(n,mid); range.setEnd(n,mid+1);
        if (range.getBoundingClientRect().bottom<1) lo=mid+1;
        else hi=mid;
      }
      if (lo>=n.length) continue;
      range.setStart(n,lo); range.setEnd(n,lo+1);
      const box=range.getBoundingClientRect();
      if (!box.height) continue;
      if (cueOnly) return {y:box.top/innerHeight,h:box.height/innerHeight};
      const start=Math.max(0,lo-20);
      return {ordinal,start,delta:lo-start,sample:n.data.slice(start,lo+44),inset:box.top/box.height};
    }
    return best;
  }
  if (cueOnly) return locate(null);
  if (saved) {
    if (saved.mark && saved.top > 0) {
      const y = locate(saved.mark);
      if (Number.isFinite(y)) {
        window.scrollTo(0,y);
        return true;
      }
    }
    let el = blocks[saved.index];
    if (!el || key(el) !== saved.key) el = blocks.find(b => key(b) === saved.key);
    const y = el && saved.top > 0 ?
      scrollY + el.getBoundingClientRect().top + saved.lines * lineSize(el) : saved.top;
    window.scrollTo(0, y || 0);
    return true;
  }
  let index = blocks.findIndex(b => b.getBoundingClientRect().bottom > 1);
  if (index < 0) index = blocks.length - 1;
  const el = blocks[index];
  const lines = -el.getBoundingClientRect().top / lineSize(el);
  const title = Array.from(document.querySelectorAll('h1,h2,.chapter-title')).slice(0,5)
    .map(h => h.textContent.trim()).join(' ') + ' ' + document.title;
  const chapter = (title.match(/第\s*[0-9零〇一二三四五六七八九十百千萬两兩]+\s*[章回節节卷話话]|(?:chapter|episode|part)\s*\d+|제?\s*\d+\s*[화장]/i)||[''])[0];
  const page = (title.match(/第\s*\d+\s*[页頁]/)||[''])[0] || new URL(location.href).searchParams.get('page') || '';
  const links = Array.from(document.links).filter(a =>
    a.origin === location.origin && (/\b(next|prev)\b/i.test(a.rel) ||
    /^(?:[上下]一?[章回節节頁页話话]|[前後]一[章頁页]|次(?:へ|の|話|ページ)|前(?:へ|の|話|ページ)|다음(?:화|회|편|페이지)|이전(?:화|회|편|페이지)|next(?:chapter|episode|page|part|\b)|prev(?:ious)?(?:chapter|episode|page|part|\b))/i.test(
      (a.textContent.trim() || a.title || a.getAttribute('aria-label') || '').replace(/^[\s<《«‹>»›→←]+/,'').replace(/\s+/g,''))))
    .slice(0,20).map(a => a.href);
  return {mark:locate(null),index,key:key(el),lines,top:scrollY,chapter,page,links};
}
