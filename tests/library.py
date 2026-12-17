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
pkg='tw.mama.reader.stable.test'
def start():
    adb('shell','am','start','-W','-n',pkg+'/tw.mama.reader.MainActivity')
import json
from PIL import Image
def pref(key):
    data=adb('exec-out','run-as',pkg,'cat','shared_prefs/reader.xml')
    return json.loads(ET.fromstring(data).find("./string[@name='%s']"%key).text)
def share(title):
    text=title+'_'+('sampleText_'*75)
    adb('shell','am','start','-W','-a','android.intent.action.SEND','-t','text/plain','--es',
        'android.intent.extra.TEXT',text,'-n',pkg+'/tw.mama.reader.MainActivity')
    time.sleep(2)
    tap(find('閱讀'))
    time.sleep(2)
def rows():
    return [n for n in ui() if '貼上文字・' in n.get('text')]
def top(title):
    names=[n.get('text')[:5] for n in rows()]
    print('Shelf order',names)
    assert names[0].startswith(title)
def click_zone(fraction):
    n=next(n for n in ui() if n.get('resource-id').endswith(':id/paper'))
    x,y,r,b=bounds(n)
    adb('shell','input','tap',(x+r)//2,int(y+fraction*(b-y)))
    time.sleep(1.5)
share('Alpha')
click_zone(.81)
offset=pref('history')[-1]['offset']
assert offset>0
click_zone(.17)
assert pref('history')[-1]['offset']<offset
tap(find('存書籤'))
assert any(n.get('text')=='已存好' for n in ui())
share('Beta')
tap(find('存書籤'))
tap(find('書架'))
top('Beta')
assert not any(n.get('text') in ('移除','改名','匯出','匯入','置頂') for n in ui())
tap(find('管理'))
tap(find('完成'))
assert not any(n.get('text')=='移除' for n in ui())
tap(find('管理'))
tap(find('置頂'))
tap(find('關閉'))
share('Gamma')
click_zone(.8)
third=pref('history')[-1]['offset']
assert third>0
tap(find('書架'))
tap(find('閱讀紀錄'))
tap(next(n for n in ui() if n.get('text').startswith('Alpha')))
time.sleep(2)
tap(find('書架'))
top('Beta')
tap(find('android.widget.EditText'))
adb('shell','input','text','Alpha')
time.sleep(1)
top('Alpha')
adb('shell','input','keyevent','BACK')
tap(find('關閉'))
tap(find('換底色'))
tap(find('夜間暗色'))
tap(find('書架'))
im=Image.open(io.BytesIO(adb('exec-out','screencap','-p'))).convert('L')
w,h=im.size
crop=im.crop((w//5,h//3,4*w//5,2*h//3))
assert sum(crop.histogram()[:120])>crop.width*crop.height*.7
print('Night shelf, pin, search and two tap zones passed')
tap(find('閱讀紀錄'))
tap(next(n for n in ui() if n.get('text').startswith('Gamma')))
time.sleep(2)
assert pref('history')[-1]['offset']==third
assert len(pref('books'))==2
print('Unbookmarked pasted text resumed',third)
tap(find('換底色'))
tap(find('點擊翻頁'))
tap(find('關閉'))
click_zone(.8)
assert pref('history')[-1]['offset']==third
print('Tap paging disabled successfully')
try:
    adb('shell','settings','put','system','font_scale','1.6')
    time.sleep(3)
    start()
    time.sleep(2)
    nodes=ui()
    for label in ['貼網址','字變大','字變小','存書籤','書架']:
        n=next(n for n in nodes if n.get('text')==label)
        left,top,right,bottom=bounds(n)
        assert right>left and bottom>top
    print('Large font controls present')
finally:
    adb('shell','settings','put','system','font_scale','1.0')
