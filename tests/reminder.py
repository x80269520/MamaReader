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
        assert not any(n.get('class')=='android.webkit.WebView' for n in nodes)
        for n in nodes:
            if n.get('resource-id').endswith(':id/storyText'):
                s=n.get('text')
                if len(s)>100 and ('第 %s 頁'%page) in s:
                    print('Native page',page,'characters',len(s))
                    return s
        time.sleep(2)
    raise RuntimeError('Native text did not load')

adb('install','reader.apk')
import os
pkg=os.environ.get('READER_PACKAGE','tw.mama.reader.stable.test')
def start():
    adb('shell','am','start','-W','-n',pkg+'/tw.mama.reader.MainActivity')
from PIL import Image
def screen():
    im=Image.open(io.BytesIO(adb('exec-out','screencap','-p'))).convert('RGB')
    w,h=im.size
    return im.crop((0,int(h*.22),w,int(h*.78))).tobytes()
def prefs():
    return ET.fromstring(adb('exec-out','run-as',pkg,'cat','shared_prefs/reader.xml'))
def seed(ms,url):
    adb('shell','am','force-stop',pkg)
    data=f'<map><long name="session" value="{ms}"/><long name="total" value="{ms}"/><long name="due" value="2100000"/><string name="last">{url}</string></map>'
    sp.run(['adb','shell',f"run-as {pkg} sh -c 'mkdir -p shared_prefs; cat > shared_prefs/reader.xml'"],input=data.encode(),check=True)
    start()
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from threading import Thread
class Site(BaseHTTPRequestHandler):
    def do_GET(self):
        chapter=2 if self.path.startswith('/second') else 1
        link='/second' if chapter==1 else '/second?page=2'
        label='下一章' if chapter==1 else '下一頁'
        body=''.join(f'<p>第{i}段，午後的陽光照在院子裡，小貓正睡得香甜。</p>' for i in range(90))
        data=f'''<meta charset="utf-8"><meta name="viewport" content="width=device-width">
        <title>春日故事</title><article><a href="{link}" style="display:block;padding:15px">{label}</a>
        <h1>第{chapter}章</h1>{body}</article>'''.encode()
        self.send_response(200)
        self.send_header('Content-Type','text/html; charset=utf-8')
        self.end_headers()
        self.wfile.write(data)

server=ThreadingHTTPServer(('127.0.0.1',18763),Site)
Thread(target=server.serve_forever,daemon=True).start()
adb('reverse','tcp:18763','tcp:18763')

for mode,url in [('paper','https://www.celebuzzz.com/article/0?page=2'),('web','http://127.0.0.1:18763/second')]:
    for label in ['再看 5 分鐘','我知道了，休息一下']:
        seed(2080000,url)
        time.sleep(5)
        w,h=map(int,re.findall(r'\d+',adb('shell','wm','size').decode())[-2:])
        adb('shell','input','swipe',w//2,int(h*.75),w//2,int(h*.25),550)
        time.sleep(2)
        tap(find('存書籤'))
        time.sleep(4)
        import json
        def book():
            return json.loads(prefs().find("./string[@name='books']").text)[0]
        old=book()
        assert old.get('offset',old.get('y',0))>0
        before=screen()
        time.sleep(9)
        nodes=ui()
        assert any('35 分鐘囉' in n.get('text') for n in nodes)
        tap(next(n for n in nodes if n.get('text')==label))
        time.sleep(2)
        if label.startswith('我') and pkg.endswith('.test'):
            nodes=ui()
            assert any(n.get('text')=='休息中' for n in nodes)
            assert prefs().find("./boolean[@name='resting']").get('value')=='true'
            time.sleep(4)
            assert prefs().find("./long[@name='session']").get('value')=='0'
            tap(find('繼續閱讀'))
            time.sleep(2)
            print('Rest paused until explicit resume',mode)
        after=screen()
        changed=sum(a!=b for a,b in zip(before,after))/len(before)
        tap(find('書架'))
        time.sleep(1)
        assert book()==old and changed<0.001, changed
        fields={n.get('name'):int(n.get('value')) for n in prefs().findall('long')}
        if label.startswith('再'): assert fields['due']-fields['session']==300000
        else: assert fields['session']==0 and fields['due']==2100000
        print('Reminder passed',mode,label,'position',old.get('offset',old.get('y')),'pixel change',changed)

