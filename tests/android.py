"""Tes Beres HP di Chrome Android: pilih folder, pindai, karantina, balikin, hapus permanen."""
import hashlib, io, json, os, re, subprocess, sys, time, traceback, urllib.request
import xml.etree.ElementTree as ET
import websocket
from PIL import Image

OUT = 'hasil'; os.makedirs(OUT, exist_ok=True)
QD = '_Karantina Beres HP'
log_f = open(f'{OUT}/log.txt', 'w'); results = []; shot_n = 0
def log(*a):
    print(*a, flush=True); print(*a, file=log_f, flush=True)
def adb(*a, check=True):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=180)
    if check and r.returncode: raise RuntimeError(f'adb {a}: {r.stderr.decode()[:300]}')
    return r.stdout.decode(errors='replace')
def sh(c, check=True): return adb('shell', c, check=check)
def shot(name):
    global shot_n; shot_n += 1
    b = subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout
    try:
        i = Image.open(io.BytesIO(b)).convert('RGB'); i.thumbnail((540, 1200)); i.save(f'{OUT}/{shot_n:02d}-{name}.jpg', quality=75)
    except Exception as e: log('screenshot gagal', e)

# ---------- layar Android ----------
def nodes():
    for _ in range(4):
        x = sh('uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml; rm -f /sdcard/ui.xml', check=False)
        try: return [n.attrib for n in ET.fromstring(x[x.index('<?xml'):]).iter('node')]
        except Exception: time.sleep(1)
    return []
def match(ns, rx, flags=re.I):
    for n in ns:
        for k in ('text', 'content-desc'):
            if re.fullmatch(rx, n.get(k, '').strip(), flags): return n
def tap(n):
    a, b, c, d = map(int, re.findall(r'\d+', n['bounds'])); sh(f'input tap {(a+c)//2} {(b+d)//2}')
def wait_tap(rx, t=20, scroll=False, flags=re.I):
    end = time.time() + t
    while time.time() < end:
        ns = nodes(); n = match(ns, rx, flags)
        if n: tap(n); time.sleep(1.2); return n
        if scroll: sh('input swipe 500 1700 500 900 300')
        time.sleep(.7)
    log('teks di layar:', [n['text'] or n['content-desc'] for n in ns if n['text'] or n['content-desc']])
    raise RuntimeError('tidak ketemu di layar: ' + rx)

# ---------- halaman ----------
class Page:
    def __init__(s):
        for _ in range(40):
            try:
                t = [p for p in json.load(urllib.request.urlopen('http://127.0.0.1:9222/json')) if 'localhost:8080' in p['url'] and p['type'] == 'page']
                if t: break
            except Exception: pass
            time.sleep(1)
        else: raise RuntimeError('halaman tidak muncul di Chrome')
        s.w = websocket.create_connection(t[0]['webSocketDebuggerUrl'], suppress_origin=True, timeout=60); s.i = 0
        s.call('Runtime.enable')
    def call(s, m, **p):
        s.i += 1; s.w.send(json.dumps({'id': s.i, 'method': m, 'params': p}))
        while True:
            r = json.loads(s.w.recv())
            if r.get('method') in ('Runtime.exceptionThrown', 'Runtime.consoleAPICalled'):
                p2 = r['params']; log('KONSOL', json.dumps(p2.get('exceptionDetails') or [x.get('value') or x.get('description') for x in p2['args']])[:500])
            if r.get('id') == s.i: return r.get('result', r)
    def js(s, e):
        r = s.call('Runtime.evaluate', expression=e, awaitPromise=True, returnByValue=True, userGesture=True)
        if 'exceptionDetails' in r: raise RuntimeError(json.dumps(r['exceptionDetails'])[:400])
        return r['result'].get('value')
    def click(s, sel): s.js(f'document.querySelector({json.dumps(sel)}).click()'); time.sleep(.5)
    def text(s, sel): return s.js(f'document.querySelector({json.dumps(sel)}).innerText')
    def idle(s, t=180):
        end = time.time() + t; ok = 0
        while time.time() < end:
            if s.js("!document.getElementById('work').open"):
                ok += 1
                if ok > 3: return
            else: ok = 0
            time.sleep(.4)
        raise RuntimeError('proses tidak selesai')

ALLOW = r'(allow|allow this time|allow on every visit|edit files|save changes|izinkan)'
def choose(pg, parts, label):
    """Tekan Pilih folder lalu telusuri folder di pemilih bawaan Android."""
    pg.click('#pick'); time.sleep(3); shot(label + '-pemilih')
    if not match(nodes(), r'files on (sdk_gphone.*|android sdk.*)'): # belum di folder utama
        for _ in range(8): # jejak folder bisa tergeser: tekan yang paling kiri sampai folder utama terlihat
            n = match(nodes(), r'(sdk_gphone.*|android sdk.*)')
            if n: tap(n); time.sleep(1.5); break
            sh('input swipe 200 315 900 315 200'); time.sleep(.8)
        else: raise RuntimeError('folder utama tidak ketemu')
    for p in parts: wait_tap(re.escape(p), scroll=True, flags=0)
    shot(label + '-folder')
def use(pg, label):
    ns = nodes(); n = match(ns, r'use this folder')
    if not n or n.get('enabled') == 'false':
        log('tombol pilih:', n, [x['text'] for x in ns if x['text']]); return False
    tap(n); time.sleep(1.5); shot(label + '-izin')
    end = time.time() + 60
    while time.time() < end:
        if pg.js("!document.getElementById('app').hidden || document.getElementById('work').open"): break
        n = match(nodes(), ALLOW)
        if n: log('izin:', n['text'] or n['content-desc']); tap(n)
        elif pg.js("!document.getElementById('msg').hidden"): raise RuntimeError(pg.text('#msg'))
        time.sleep(1)
    else: raise RuntimeError('folder tidak terbuka')
    return True
def files(base):
    out = sh(f"cd '{base}' && find . -type f -exec sha256sum {{}} +", check=False)
    return {l[66:].strip().removeprefix('./'): l[:64] for l in out.splitlines() if len(l) > 66}
def eq(a, b, m):
    if a != b: raise AssertionError(f'{m}\n  dapat: {a}\n  harusnya: {b}')

def flow(label, base, parts, protected=()):
    pg = Page(); pg.js("location.reload()"); time.sleep(3); pg = Page()
    first = files(base); mine = {k: v for k, v in first.items() if k not in protected}; keep = {k: first[k] for k in protected}
    choose(pg, parts, label)
    if not use(pg, label): raise RuntimeError('folder tidak bisa dipilih')
    t = time.time(); pg.idle(); shot(label + '-hasil')
    log('  ringkasan:', pg.text('#sub'), '|', pg.text('#cats').replace('\n', ' '), f'| {time.time()-t:.1f} dtk')
    assert f': {len(mine)} file' in pg.text('#sub'), f'jumlah file salah, harusnya {len(mine)}'
    def quarantine():
        pg.click('#t1'); pg.click('[data-c=every]'); pg.click('#all'); pg.click('#go'); pg.click('#yes'); time.sleep(1)
        for _ in range(3): # Chrome bisa minta izin tulis sekali lagi
            n = match(nodes(), ALLOW)
            if n: tap(n); time.sleep(1)
        pg.idle(); log('  ', pg.text('#toast'))
    quarantine(); shot(label + '-karantina')
    eq(files(base), {**keep, **{QD + '/' + k: v for k, v in mine.items()}}, 'isi karantina')
    pg.click('#t2'); shot(label + '-daftar-karantina'); pg.click('#qall'); pg.click('#go'); time.sleep(1); pg.idle(); log('  ', pg.text('#toast'))
    eq(files(base), first, 'file yang dibalikin')
    quarantine(); pg.click('#t2'); pg.click('#qdel'); pg.click('#yes'); time.sleep(1); pg.idle(); log('  ', pg.text('#toast'))
    eq(files(base), keep, 'setelah hapus permanen'); shot(label + '-selesai')
    assert 'sudah lega' in pg.text('#toast') and 'Karantina kosong' in pg.text('#qinfo'), 'layar tidak diperbarui setelah hapus permanen'

def case(name, fn):
    log('\n==', name)
    try: fn(); results.append((name, True, '')); log('LULUS')
    except Exception as e:
        results.append((name, False, str(e)[:600])); log('GAGAL', traceback.format_exc()); shot('GAGAL')
        for _ in range(3):
            if 'documentsui' in sh('dumpsys window | grep mCurrentFocus', check=False).lower(): sh('input keyevent 4'); time.sleep(1)

# ---------- persiapan ----------
def push(path, data, old=False):
    open('/tmp/f', 'wb').write(data); d = os.path.dirname(path)
    adb('push', '/tmp/f', '/data/local/tmp/f')
    for i in range(12): # penyimpanan bersama kadang belum siap sesaat setelah boot
        r = subprocess.run(['adb', 'shell', f"mkdir -p '{d}' && cp /data/local/tmp/f '{path}'"], capture_output=True)
        if not r.returncode: break
        log('menunggu penyimpanan:', r.stderr.decode().strip()[:200]); time.sleep(5)
    else: raise RuntimeError('tidak bisa menulis ' + path)
    if old: sh(f"touch -d '2026-01-05 10:00:00' '{path}'", check=False)
def jpg(c):
    b = io.BytesIO(); Image.effect_noise((900, 1200), 60).convert('RGB').save(b, 'JPEG'); return b.getvalue()
def main():
    srv = subprocess.Popen([sys.executable, '-m', 'http.server', '8080', '-d', 'public'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    a = jpg(1); vid = os.urandom(60_000_000); same = bytearray(vid[:3_000_000]); diff = bytearray(same); diff[700_000] ^= 1
    P = '/sdcard/Pictures/Uji'; W = '/sdcard/Android/media/com.whatsapp/WhatsApp/Media'; D = '/sdcard/Download/Rapikan'
    push(P + '/foto.jpg', a, True); push(P + '/foto (1).jpg', a); push(P + '/Sub folder/video besar.mp4', vid)
    push(P + '/x.mp4', bytes(same)); push(P + '/y.mp4', bytes(diff)); push(P + '/Screenshots/Screenshot_20260211_091500.jpg', jpg(2))
    push(P + '/catatan.crdownload', b'abc'); push(P + '/Modul kelas.pdf', b'%PDF-1.4 uji', True)
    push(W + '/WhatsApp Images/IMG-20260105-WA0001.jpg', a, True); push(W + '/WhatsApp Images/Sent/IMG-20260105-WA0001.jpg', a, True)
    push(W + '/WhatsApp Video/VID-20260105-WA0002.mp4', vid[:9_000_000]); push(W + '/Databases/msgstore.db.crypt15', b'rahasia')
    push(D + '/aplikasi.apk', vid[:4_000_000]); push(D + '/laporan.docx', vid[:50_000], True); push(D + '/arsip.zip', vid[:90_000])
    log('Android', sh('getprop ro.build.version.release').strip(), '| Chrome', sh('dumpsys package com.android.chrome | grep versionName', check=False).split())
    sh('settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0')
    sh("echo '_ --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line; am set-debug-app --persistent com.android.chrome", check=False)
    sh('pm grant com.android.chrome android.permission.POST_NOTIFICATIONS', check=False)
    adb('reverse', 'tcp:8080', 'tcp:8080'); adb('forward', 'tcp:9222', 'localabstract:chrome_devtools_remote')
    sh('am force-stop com.android.chrome'); sh('am start -a android.intent.action.VIEW -d http://localhost:8080/ com.android.chrome'); time.sleep(12); shot('buka')
    pg = Page(); log('API folder:', pg.js("'showDirectoryPicker' in self"), '| aman:', pg.js('isSecureContext'))
    def demo():
        pg = Page(); pg.click('#demo'); time.sleep(2); pg.idle(); shot('contoh'); log('  ', pg.text('#big')); assert '11 file' in pg.text('#sub')
    JS = """(async()=>{const o=[];const s=async(n,f)=>{try{const v=await f();o.push(n+': ok '+(typeof v=='object'&&v?.size!==undefined?'size '+v.size+' mtime '+v.lastModified:typeof v=='object'?'':v));return v}catch(e){o.push(n+': '+e.name+' '+e.message)}};
      const d=await new Promise(r=>{const q=indexedDB.open('beres-hp');q.onsuccess=()=>{const g=q.result.transaction('k').objectStore('k').get('last');g.onsuccess=()=>r(g.result)}});
      const W=ms=>new Promise(r=>setTimeout(r,ms));
      const dir=async(D,t)=>{for(const n of ['a.txt','b.jpg','c.mp4']){o.push('--'+t+' '+n);const f=await s('buat',()=>D.getFileHandle(n,{create:true}));if(!f)continue;await s('getFile0',()=>f.getFile());
        const w=await s('writable',()=>f.createWritable());if(w){await s('write',()=>w.write('halo'));await s('close',()=>w.close())}
        await s('getFile1',()=>f.getFile());await W(1500);await s('getFile2',()=>f.getFile());
        const h=await s('ambil lagi',()=>D.getFileHandle(n));if(h){await s('getFile3',()=>h.getFile());const x=await s('writable keep',()=>h.createWritable({keepExistingData:true}));if(x){await s('write',()=>x.write('halo2'));await s('close',()=>x.close())}await s('getFile4',()=>h.getFile())}
        await s('hapus',()=>D.removeEntry(n))}};
      o.push('izin '+await d.queryPermission({mode:'readwrite'}));await dir(d,'akar');const q=await s('mkdir',()=>d.getDirectoryHandle('Folder Baru',{create:true}));if(q)await dir(q,'folder baru');const e=await s('folder lama',()=>d.getDirectoryHandle('WhatsApp Video'));if(e)await dir(e,'folder lama');return o.join('\\n')})()"""
    def diag(label, parts, base):
        pg = Page(); pg.js('location.reload()'); time.sleep(3); pg = Page(); choose(pg, parts, label); use(pg, label); pg.idle()
        sh('logcat -c', check=False); log(pg.js(JS)); log(sh(f"ls -laR '{base}' | head -40", check=False))
        log(sh("logcat -d | grep -iE 'ExternalStorageProvider|MediaProvider|chromium|FileNotFound|EPERM|EACCES|Permission' | tail -40", check=False))
    case('diag wa', lambda: diag('wa', ['Android', 'media', 'com.whatsapp', 'WhatsApp', 'Media'], W))
    case('diag pictures', lambda: diag('pic', ['Pictures', 'Uji'], P))
    srv.kill()
try: main()
except Exception: log(traceback.format_exc()); shot('GAGAL-awal'); results.append(('persiapan', False, 'lihat log'))
log('\nHASIL'); [log('LULUS' if ok else 'GAGAL', n, m) for n, ok, m in results]
sys.exit(0 if results and all(r[1] for r in results) else 1)
