function position(saved) {
  const root = document.querySelector('#chaptercontent,#chapterContent,#content,.chapter-content,.read-content,.novel-content,article,main') || document.body;
  if (!root) return null;
  const blocks = Array.from(root.querySelectorAll('p,.whitespace-pre-line,pre,blockquote,div'))
    .filter(el => el.offsetHeight && !el.querySelector('p,div,pre,blockquote') && el.textContent.trim().length >= 4);
  if (!blocks.length) blocks.push(root);
  const key = el => el.textContent.trim().slice(0,64);
  const lineSize = el => parseFloat(getComputedStyle(el).lineHeight) || parseFloat(getComputedStyle(el).fontSize)*1.5 || 24;
  if (saved) {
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
  const chapter = (title.match(/第\s*[0-9零〇一二三四五六七八九十百千萬两兩]+\s*[章回節节卷話话]|chapter\s*\d+/i)||[''])[0];
  const page = (title.match(/第\s*\d+\s*[页頁]/)||[''])[0] || new URL(location.href).searchParams.get('page') || '';
  const links = Array.from(document.links).filter(a =>
    a.origin === location.origin && (/\b(next|prev)\b/i.test(a.rel) ||
    /^(?:[上下]一?[章回節节頁页話话]|[前後]一[章頁页]|next\b|prev(?:ious)?\b)/i.test(
      (a.textContent.trim() || a.title || a.getAttribute('aria-label') || '').replace(/^[\s<《«‹>»›→←]+/,'').replace(/\s+/g,''))))
    .slice(0,20).map(a => a.href);
  return {index,key:key(el),lines,top:scrollY,chapter,page,links};
}
