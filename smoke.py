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

adb('install','app/build/outputs/apk/debug/app-debug.apk')
pkg='tw.mama.reader.shelf'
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
    return entries[0]

adb('shell','input','swipe',w//2,int(h*.75),w//2,int(h*.3),650)
time.sleep(2)
tap(find('書架'))
row=find('離線閱讀測試')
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
tap(find(name))
read(2)
time.sleep(1)
after=progress()
assert before==after,(before,after)
print('Renamed and resumed page 2 at line',after['line'],'offset',after['offset'])

