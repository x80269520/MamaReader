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

pkg='tw.mama.reader.stable'
component=pkg+'/tw.mama.reader.MainActivity'
def launch():
    adb('shell','am','start','-W','-n',component)
    time.sleep(2)
def row():
    return next(n for n in ui() if n.get('text').startswith('離線閱讀測試\n'))
def remove():
    tap(find('管理'))
    tap(find('移除'))
    tap(find('確認移除'))
    assert any('尚未加入' in n.get('text') for n in ui())
adb('install','earlier.apk')
adb('shell','am','start','-W','-a','android.intent.action.VIEW','-d','https://www.celebuzzz.com/article/0?page=2','-n',component)
read(2)
tap(find('存書籤'))
w,h=map(int,re.findall(r'\d+',adb('shell','wm','size').decode())[-2:])
adb('shell','input','swipe',w//2,int(h*.75),w//2,int(h*.3),650)
time.sleep(2)
tap(find('書架'))
saved=row().get('text')
print('Earlier shelf',saved)
assert '第 2 頁' in saved
adb('install','-r','MamaReader.apk')
launch()
read(2)
tap(find('書架'))
assert row().get('text')==saved
print('Signed upgrade retained shelf and position')
remove()
tap(find('管理'))
tap(find('復原'))
tap(find('離線閱讀測試'))
assert row().get('text')==saved
print('Remove and undo passed')
tap(find('管理'))
tap(find('匯出'))
tap(find('選擇位置'))
time.sleep(2)
buttons=[n for n in ui() if n.get('text').lower() in ['save','儲存'] or n.get('resource-id').endswith(':id/button1')]
tap(buttons[-1])
time.sleep(3)
tap(find('書架'))
remove()
tap(find('管理'))
tap(find('匯入'))
time.sleep(2)
tap(next(n for n in ui() if 'MamaReader-books' in n.get('text')))
time.sleep(2)
tap(find('確認匯入'))
assert row().get('text')==saved
print('Document export and import retained progress')
