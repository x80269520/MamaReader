import subprocess as sp, time, re, xml.etree.ElementTree as ET, hashlib, io
from bs4 import BeautifulSoup
from urllib.request import urlopen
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

adb('install','app/build/outputs/apk/debug/app-debug.apk')
adb('shell','am','start','-W','-n','tw.mama.reader.paper/tw.mama.reader.MainActivity')
time.sleep(4)
base='https://www.celebuzzz.com'
home=BeautifulSoup(urlopen(base,timeout=20).read(),'html.parser')
links=list(dict.fromkeys(a['href'] for a in home.select('a[href]') if re.fullmatch('/article/[0-9]+',a['href'])))
assert links
for path in links[:2]:
    url=base+path
    tap(find('貼網址'))
    tap(find('android.widget.EditText'))
    adb('shell','input','text',url)
    assert find('android.widget.EditText').get('text')==url
    tap(find('開啟'))
    first=read(1)
    time.sleep(8)
    w,h=map(int,re.findall(r'\d+',adb('shell','wm','size').decode())[-2:])
    for i in range(25):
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

