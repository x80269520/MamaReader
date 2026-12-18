import subprocess as sp, time, re, xml.etree.ElementTree as ET, hashlib, io
def adb(*args):
    return sp.check_output(['adb',*map(str,args)])
def ui():
    for _ in range(4):
        try:
            adb('shell','uiautomator','dump','/sdcard/view.xml')
            return list(ET.fromstring(adb('exec-out','cat','/sdcard/view.xml')).iter('node'))
        except ET.ParseError: time.sleep(1)
    raise RuntimeError('no UI')
def bounds(n): return list(map(int,re.findall(r'\d+',n.get('bounds'))))
def tap(n):
    a,b,c,d=bounds(n)
    adb('shell','input','tap',(a+c)//2,(b+d)//2)
def find(label):
    return next(n for n in ui() if n.get('text')==label or n.get('class')==label)

def read(page):
    for attempt in range(10):
        nodes=ui()
        for n in nodes:
            if n.get('resource-id').endswith(':id/storyText'):
                s=n.get('text')
                if len(s)>100 and ('第 %s 頁'%page) in s:
                    assert not any(x.get('class')=='android.webkit.WebView' for x in nodes)
                    print('Native page',page,'characters',len(s))
                    return s
        time.sleep(2)
    raise RuntimeError('Native text did not load')

adb('install','app/build/outputs/apk/debug/app-debug.apk')
pkg='tw.mama.reader.stable.test'
def start():
    adb('shell','am','start','-W','-n',pkg+'/tw.mama.reader.MainActivity')
start()
time.sleep(4)
base='https://www.celebuzzz.com'
for path in ['/article/0']:
    url=base+path
    tap(find('貼網址'))
    tap(find('android.widget.EditText'))
    adb('shell','input','text',url)
    assert find('android.widget.EditText').get('text')==url
    tap(find('開啟'))
    first=read(1)
    tap(find('存書籤'))
    assert '浮動廣告' not in first and 'shop.invalid' not in first
    adb('shell','input','tap',350,550)
    time.sleep(8)
    w,h=map(int,re.findall(r'\d+',adb('shell','wm','size').decode())[-2:])
    for i in range(45):
        adb('shell','input','swipe',w//2,int(h*.77),w//2,int(h*.23),120)
        time.sleep(.9)
        nodes=ui()
        assert any(n.get('resource-id').endswith(':id/paper') for n in nodes)
        assert not any(n.get('class')=='android.webkit.WebView' for n in nodes)
        nxt=next((n for n in nodes if n.get('text')=='下一頁' and bounds(n)[3]-bounds(n)[1]>40),None)
        if nxt is not None:
            tap(nxt)
            second=read(2)
            assert first[-80:]!=second[-80:]
            print('Passed scroll and next page',i+1)
            break
    else: raise RuntimeError('No next page')

import json
def progress():
    xml=adb('exec-out','run-as',pkg,'cat','shared_prefs/reader.xml')
    entries=json.loads(ET.fromstring(xml).find("./string[@name='books']").text)
    assert len(entries)==1
    entries[0].pop('recent',None)
    return entries[0]

adb('shell','input','swipe',w//2,int(h*.75),w//2,int(h*.3),650)
time.sleep(2)
tap(find('書架'))
def shelf_row(name):
    return next(n for n in ui() if n.get('text').splitlines()[:1]==[name])
row=shelf_row('離線閱讀測試')
assert not any('https://' in n.get('text') for n in ui())
a,b,c,d=bounds(row)
adb('shell','input','swipe',(a+c)//2,(b+d)//2,(a+c)//2,(b+d)//2,950)
edit=find('android.widget.EditText')
tap(edit)
adb('shell','input','keyevent','KEYCODE_MOVE_END')
adb('shell','input','text','Book')
name=find('android.widget.EditText').get('text')
assert 'Book' in name
tap(find('儲存'))
tap(find('關閉'))
before=progress()
assert before['offset']>0 and before['line']>1 and before['url'].endswith('?page=2')
assert before['title']==name
adb('shell','am','force-stop',pkg)
start()
read(2)
tap(find('書架'))
tap(shelf_row(name))
read(2)
time.sleep(1)
after=progress()
assert before==after,(before,after)
print('Renamed and resumed page 2 at line',after['line'],'offset',after['offset'])

# Serve real HTML to the emulator without relying on a third-party novel site.
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from threading import Thread
clean_pages=set()
ad_hits=[]
class Site(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith('/shop'):
            ad_hits.append(self.path)
            self.send_response(204)
            self.end_headers()
            return
        if self.path.startswith('/clean/'):
            clean_pages.add(self.path[6:])
            self.send_response(204)
            self.end_headers()
            return
        if self.path.startswith('/unavailable'):
            self.send_error(503)
            return
        chapter=2 if self.path.startswith('/second') else 1
        link='/second' if chapter==1 else '/second?page=2'
        label='次のエピソード' if chapter==1 else '다음화'
        body=''.join(f'<p>第{i}段，午後的陽光照在院子裡，小貓正睡得香甜。</p>' for i in range(90))
        data=f'''<meta charset="utf-8"><meta name="viewport" content="width=device-width">
        <title>春日故事</title><article><a target="_blank" href="{link}" style="display:block;padding:15px">{label}</a>
        <h1>第{chapter}章</h1>{body}</article>
        <a href="/shop" style="position:absolute;top:45vh;left:0;width:100%;height:14vh;z-index:90">下一頁</a>
        <script>
        for (let event of ['touchstart','pointerdown','click']) {{
          document.addEventListener(event,()=>fetch('/shop?event='+event),true);
        }}
        </script>
        <section id="splash" style="position:fixed;inset:0;z-index:9999">廣告 ×</section>
        <script>
        setTimeout(()=>{{
          let box=document.createElement('div');
          box.innerHTML='<button>×</button> ▶ 00:00 <input type="range">';
          document.body.appendChild(box);
          setTimeout(()=>{{
            box.style.cssText='position:fixed;right:0;bottom:0;z-index:999';
            document.body.style.overflow='hidden';
          }},100);
          setTimeout(()=>{{
            if (!box.getClientRects().length && !document.getElementById('splash').getClientRects().length &&
                document.querySelector('article').offsetHeight>100 && getComputedStyle(document.body).overflowY!='hidden')
              fetch('/clean'+location.pathname+location.search);
          }},650);
        }},600);
        </script>'''.encode()
        self.send_response(200)
        self.send_header('Content-Type','text/html; charset=utf-8')
        self.end_headers()
        self.wfile.write(data)

server=ThreadingHTTPServer(('127.0.0.1',18763),Site)
Thread(target=server.serve_forever,daemon=True).start()
adb('reverse','tcp:18763','tcp:18763')
def web_progress():
    time.sleep(2)
    xml=adb('exec-out','run-as',pkg,'cat','shared_prefs/reader.xml')
    entries=json.loads(ET.fromstring(xml).find("./string[@name='books']").text)
    entries[0].pop('recent',None)
    assert len(entries)==2 and entries[0]==before
    print('Web progress',entries[1]['url'],entries[1].get('position',{}).get('index'))
    return entries[1]
tap(find('貼網址'))
tap(find('android.widget.EditText'))
adb('shell','input','text','http://127.0.0.1:18763/start')
tap(find('開啟'))
time.sleep(4)
tap(find('存書籤'))
assert web_progress()['position']['chapter']=='第1章'
x,y,r,b=bounds(find('android.webkit.WebView'))
adb('shell','input','tap',(x+r)//2,(y+b)//2)
time.sleep(1)
assert not ad_hits, ad_hits
assert web_progress()['url'].endswith('/start')
print('Fake next button ignored')
for target in ['/second','/second?page=2']:
    view=find('android.webkit.WebView')
    x,y,r,b=bounds(view)
    adb('shell','input','tap',(x+r)//2,y+int(h*.043))
    time.sleep(2)
    assert web_progress()['url'].endswith(target)
assert {'/start','/second','/second?page=2'} <= clean_pages, clean_pages
print('Ad overlays hidden on all three pages',clean_pages)
adb('shell','input','swipe',w//2,int(h*.75),w//2,int(h*.25),520)
saved=web_progress()['position']
assert not ad_hits, ad_hits
print('No webpage touch or ad requests')
assert saved['chapter']=='第2章' and saved['page']=='2' and saved['index']>0
tap(find('書架'))
tap(shelf_row(name))
read(2)
tap(find('書架'))
row=shelf_row('春日故事')
assert '第2章' in row.get('text') and '第 2 頁' in row.get('text') and 'http' not in row.get('text')
tap(row)
time.sleep(3)
returned=web_progress()['position']
assert returned['index']==saved['index'] and abs(returned['lines']-saved['lines'])<0.15
print('Web chapter, pagination and two independent books passed',returned['index']+1)
tap(next(n for n in ui() if n.get('resource-id').endswith(':id/larger')))
resized=web_progress()['position']
assert resized['mark']['ordinal']==returned['mark']['ordinal'], (returned['mark'],resized['mark'])
print('Font resize retained the text node')
from urllib.parse import quote
for i,host in enumerate(['l.facebook.com/l.php','l.instagram.com/','l.threads.net/','l.messenger.com/l.php']):
    path='/shared'+str(i)
    wrapped='https://'+host+'?u='+quote('http://127.0.0.1:18763'+path,safe='')
    adb('shell','am','start','-W','-a','android.intent.action.SEND','-t','text/plain','--es',
        'android.intent.extra.TEXT',wrapped,'-n',pkg+'/tw.mama.reader.MainActivity')
    time.sleep(3)
    xml=adb('exec-out','run-as',pkg,'cat','shared_prefs/reader.xml')
    assert ET.fromstring(xml).find("./string[@name='last']").text.endswith(path)
    print('Shared link passed',host)
previous=web_progress()
adb('shell','am','start','-W','-a','android.intent.action.VIEW','-d','http://127.0.0.1:18763/unavailable','-n',pkg+'/tw.mama.reader.MainActivity')
time.sleep(3)
assert any('503' in n.get('text') and '重試' in n.get('text') for n in ui())
assert previous==web_progress()
assert 'unavailable' not in adb('exec-out','run-as',pkg,'cat','shared_prefs/reader.xml').decode()
print('HTTP failure preserved progress')

