"""Tes aplikasi Beres HP di emulator: izin, penilaian foto, saran, Sampah, balikin, hapus permanen, pratinjau."""
import io, json, os, re, subprocess, sys, time, traceback, urllib.request, wave
import websocket
from PIL import Image, ImageDraw, ImageFilter, ImageFont, ImageEnhance
from skimage import data
OUT = 'hasil'; os.makedirs(OUT, exist_ok=True); PKG = 'id.bereshp'
lf = open(f'{OUT}/log.txt', 'w'); n_shot = 0; bad = []
def log(*a): print(*a, flush=True); print(*a, file=lf, flush=True)
def adb(*a, check=True):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=240)
    if check and r.returncode: raise RuntimeError(f'{a}: {(r.stderr + r.stdout).decode()[:300]}')
    return r.stdout.decode(errors='replace')
def sh(c, check=False): return adb('shell', c, check=check)
def shot(n):
    global n_shot; n_shot += 1; time.sleep(.7)
    try: i = Image.open(io.BytesIO(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)).convert('RGB'); i.thumbnail((540, 1200)); i.save(f'{OUT}/{n_shot:02d}-{n}.jpg', quality=78)
    except Exception as e: log('screenshot gagal', e)
def ok(name, cond, extra=''):
    log('LULUS' if cond else 'GAGAL', name, extra)
    if not cond: bad.append(name)

class Web:
    def __init__(s):
        for _ in range(40):
            pid = sh(f'pidof {PKG}').strip()
            if pid:
                adb('forward', 'tcp:9333', f'localabstract:webview_devtools_remote_{pid}', check=False)
                try:
                    t = [p for p in json.load(urllib.request.urlopen('http://127.0.0.1:9333/json', timeout=5)) if 'beres.local' in p['url']]
                    if t: break
                except Exception: pass
            time.sleep(1)
        else: raise RuntimeError('WebView tidak muncul:\n' + sh('logcat -d -b crash | tail -40'))
        s.w = websocket.create_connection(t[0]['webSocketDebuggerUrl'], suppress_origin=True, timeout=60); s.i = 0; s.call('Runtime.enable')
    def call(s, m, **p):
        s.i += 1; s.w.send(json.dumps({'id': s.i, 'method': m, 'params': p}))
        while True:
            r = json.loads(s.w.recv())
            if r.get('method') == 'Runtime.exceptionThrown': log('KONSOL', json.dumps(r['params'])[:500]); bad.append('galat JavaScript')
            if r.get('id') == s.i: return r.get('result', r)
    def js(s, e):
        r = s.call('Runtime.evaluate', expression=e, awaitPromise=True, returnByValue=True, userGesture=True)
        if 'exceptionDetails' in r: raise RuntimeError(json.dumps(r['exceptionDetails'])[:400])
        return r['result'].get('value')
    def click(s, q): s.js(f'document.querySelector({json.dumps(q)}).click()'); time.sleep(.6)
    def text(s, q): return s.js(f'document.querySelector({json.dumps(q)}).innerText')
    def idle(s, t=240):
        time.sleep(1); e = time.time() + t
        while time.time() < e:
            if not json.loads(s.js('App.state()'))['run']: time.sleep(1.2); return
            time.sleep(.5)
        raise RuntimeError('pindai tidak selesai')
    def list(s): return {f['p']: f for f in json.loads(s.js('App.list()'))}

# ---------- file uji ----------
def arr(n): return Image.fromarray(getattr(data, n)()).convert('RGB')
def jpg(i, q=92): b = io.BytesIO(); i.save(b, 'JPEG', quality=q); return b.getvalue()
def big(i): return i.resize((1600, 1600 * i.height // i.width), Image.LANCZOS)
def card(lines, bg='white', fg='black'):
    i = Image.new('RGB', (1080, 1600), bg); d = ImageDraw.Draw(i)
    f = ImageFont.truetype(next(p for p in ('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf', '/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf', '/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf') if os.path.exists(p)), 58)
    for k, l in enumerate(lines): d.text((90, 240 + k * 120), l, fill=fg, font=f)
    return i
F = {}
def put(p, b, old=True): F[p] = (b, old)
C = 'DCIM/Camera/'; W = 'Android/media/com.whatsapp/WhatsApp/Media/'
base = {n: big(arr(n)) for n in ('astronaut', 'coffee', 'chelsea', 'rocket')}
for k, (n, i) in enumerate(base.items()):
    put(f'{C}IMG_2026010{k+1}_101500.jpg', jpg(i))
    put(f'{C}IMG_2026020{k+1}_101500.jpg', jpg(i.filter(ImageFilter.GaussianBlur(9))))
put(C + 'IMG_20260301_090000.jpg', jpg(ImageEnhance.Brightness(base['coffee']).enhance(.03)))
b2 = base['chelsea'].crop((20, 14, 1590, 1050))
put(C + 'IMG_20260104_120000.jpg', jpg(base['chelsea'].filter(ImageFilter.GaussianBlur(2)))); put(C + 'IMG_20260104_120003.jpg', jpg(b2))
bokeh = base['astronaut'].filter(ImageFilter.GaussianBlur(14)); bokeh.paste(base['astronaut'].crop((500, 100, 1000, 800)), (500, 100)); put(C + 'IMG_20260305_100000.jpg', jpg(bokeh))
put(W + 'WhatsApp Images/Sent/IMG-20260110-WA0001.jpg', F[C + 'IMG_20260101_101500.jpg'][0])
put(W + 'WhatsApp Images/IMG-20260111-WA0002.jpg', jpg(card(['Selamat pagi', 'Semoga harimu', 'menyenangkan'], '#ffd9a0')))
put(W + 'WhatsApp Images/IMG-20260112-WA0003.jpg', jpg(card(['Transfer berhasil', 'Rp 250.000', 'No. Referensi 8812733'])))
put(W + 'WhatsApp Images/IMG-20260113-WA0004.jpg', jpg(big(arr('camera'))))
put(W + 'Databases/msgstore.db.crypt15', os.urandom(50000)); put(W + 'WhatsApp Voice Notes/202601/PTT-20260114-WA0005.opus', os.urandom(30000))
put('Pictures/Screenshots/Screenshot_20260115_080000.png', jpg(card(['Kode booking tiket', 'ABC123', 'Berangkat 08.00'])))
put('Pictures/Screenshots/Screenshot_20260116_080000.png', jpg(card(['resep masakan rumahan', 'tumis bawang sampai harum'])))
put('Movies/film.mp4', os.urandom(105_000_000)); put('Download/lama.zip', os.urandom(60000)); put('Download/baru.pdf', b'%PDF-1.4 baru' + os.urandom(20000), False)
put('Download/catatan.txt', b'catatan rapat bulan lalu', True); put('Download/putus.crdownload', os.urandom(2000)); put('Documents/rahasia/.kunci', os.urandom(30000)); put('Android/media/com.lain/data.bin', os.urandom(30000))

def tree(): return {l[66:].strip().removeprefix('./'): l[:64] for l in sh("cd /sdcard && find . -type f -not -path './Android/data/*' -exec sha256sum {} +").splitlines() if len(l) > 66 and not l.endswith('.nomedia')}
def main():
    os.makedirs('/tmp/s', exist_ok=True)
    for p, (b, old) in F.items():
        q = '/tmp/s/' + p; os.makedirs(os.path.dirname(q), exist_ok=True); open(q, 'wb').write(b)
        if old: os.utime(q, (1767600000, 1767600000))
    apk = 'android/app/build/outputs/apk/debug/app-debug.apk'
    adb('install', '-r', apk)
    for i in range(20):
        if subprocess.run(['adb', 'shell', 'mkdir -p /sdcard/Pictures/x && echo a > /sdcard/Pictures/x/a.txt && rm -r /sdcard/Pictures/x'], capture_output=True).returncode == 0: break
        time.sleep(4)
    subprocess.run('cd /tmp/s && tar cf /tmp/s.tar .', shell=True, check=True); adb('push', '/tmp/s.tar', '/data/local/tmp/s.tar'); adb('push', apk, '/sdcard/Download/beres.apk')
    log(sh('cd /sdcard && tar xf /data/local/tmp/s.tar 2>&1 | head -5')); before = tree(); log(len(before), 'file di HP')
    ok('semua file uji tersalin', all(p in before for p in F), [p for p in F if p not in before])
    sh('logcat -c'); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(4); w = Web()
    ok('minta izin dulu', w.js("!document.getElementById('gate').hidden")); shot('izin')
    w.click('#grant'); time.sleep(3); shot('pengaturan-izin'); foc = sh('dumpsys window | grep mCurrentFocus'); ok('pengaturan izin terbuka', 'settings' in foc.lower(), foc.strip())
    sh(f'appops set {PKG} MANAGE_EXTERNAL_STORAGE allow'); sh(f'am start -n {PKG}/.MainActivity'); time.sleep(3)
    w = Web()
    if w.js("!document.getElementById('gate').hidden"): w.js('resumed()')
    t = time.time(); w.idle(); shot('beranda'); log(f'pindai {time.time()-t:.0f} dtk', w.js('App.state()')); L = w.list()
    for p, f in sorted(L.items(), key=lambda x: x[1]['c']): log(f"  [{f['c']}{' aman' if f['a'] else ''}] {p}: {f['w']}")
    cat = lambda p: L.get(p, {}).get('c')
    for k in range(4): ok(f'foto tajam {k+1} dibiarkan', cat(f'{C}IMG_2026010{k+1}_101500.jpg') is None, cat(f'{C}IMG_2026010{k+1}_101500.jpg')); ok(f'foto buram {k+1} ketemu', cat(f'{C}IMG_2026020{k+1}_101500.jpg') == 'buram', cat(f'{C}IMG_2026020{k+1}_101500.jpg'))
    ok('foto gelap', cat(C + 'IMG_20260301_090000.jpg') == 'buram'); ok('latar blur dibiarkan', cat(C + 'IMG_20260305_100000.jpg') is None)
    ok('foto mirip: yang kurang tajam', cat(C + 'IMG_20260104_120000.jpg') == 'mirip' and cat(C + 'IMG_20260104_120003.jpg') is None, (cat(C + 'IMG_20260104_120000.jpg'), cat(C + 'IMG_20260104_120003.jpg')))
    ok('dobel', cat(W + 'WhatsApp Images/Sent/IMG-20260110-WA0001.jpg') == 'dobel'); ok('gambar ucapan', cat(W + 'WhatsApp Images/IMG-20260111-WA0002.jpg') == 'ucapan', cat(W + 'WhatsApp Images/IMG-20260111-WA0002.jpg'))
    ok('bukti transfer dilindungi', cat(W + 'WhatsApp Images/IMG-20260112-WA0003.jpg') is None); ok('tiket dilindungi', cat('Pictures/Screenshots/Screenshot_20260115_080000.png') is None)
    ok('screenshot lama', cat('Pictures/Screenshots/Screenshot_20260116_080000.png') == 'screenshot'); ok('WhatsApp lama', cat(W + 'WhatsApp Images/IMG-20260113-WA0004.jpg') == 'wa' and cat(W + 'WhatsApp Voice Notes/202601/PTT-20260114-WA0005.opus') == 'wa')
    ok('video besar', cat('Movies/film.mp4') == 'video'); ok('unduhan', cat('Download/lama.zip') == 'unduhan' and cat('Download/baru.pdf') is None); ok('sisa', cat('Download/putus.crdownload') == 'sisa'); ok('APK terpasang', cat('Download/beres.apk') == 'apk')
    ok('cadangan chat, file tersembunyi, dan data aplikasi lain dibiarkan', not any('Databases' in p or '.kunci' in p or 'com.lain' in p for p in L)); ok('nggak ada galat JS', 'galat JavaScript' not in bad)
    for c in ('buram', 'mirip'):
        w.click(f'[data-c={c}]'); time.sleep(1.5); shot(c); w.click('#list .th'); time.sleep(1.5); shot(c + '-besar'); ok(f'pratinjau {c} tampil', w.js("[...document.querySelectorAll('#stage img')].length>0&&[...document.querySelectorAll('#stage img')].every(i=>i.naturalWidth>300)")); sh('input keyevent 4'); time.sleep(1); sh('input keyevent 4'); time.sleep(1)
    ok('tombol kembali Android', w.js("!document.getElementById('home').hidden"))
    # buang yang aman -> balikin -> buang lagi -> hapus permanen
    aman = {p for p, f in L.items() if f['a']}; w.click('#safe'); shot('konfirmasi'); w.click('#yes'); time.sleep(3); log(w.text('#toast')); shot('setelah-buang')
    now = tree(); trash = {re.sub(r'^\.BeresHP/\d+/', '', p): h for p, h in now.items() if p.startswith('.BeresHP/')}
    ok('hanya yang aman masuk Sampah', set(trash) == aman and all(trash[p] == before[p] for p in aman), sorted(set(trash) ^ aman)); ok('file lain nggak tersentuh', {p: h for p, h in now.items() if not p.startswith('.BeresHP/')} == {p: h for p, h in before.items() if p not in aman})
    w.click('#bin'); time.sleep(1.5); shot('sampah'); w.click('#all'); w.click('#go'); time.sleep(3); log(w.text('#toast')); ok('semua balik utuh', tree() == before)
    ok('tanggal file tetap', sh(f"stat -c %Y '/sdcard/{W}WhatsApp Images/Sent/IMG-20260110-WA0001.jpg'").strip() == '1767600000')
    w.idle(); t = time.time(); w.js('App.scan()'); w.idle(); log(f'pindai ulang {time.time()-t:.1f} dtk (termasuk jeda tes)')
    w.js('goBack()'); w.click('#safe'); w.click('#yes'); time.sleep(3); w.click('#bin'); time.sleep(1.5); w.click('#wipe'); w.click('#yes'); time.sleep(3); log(w.text('#toast')); shot('kosong')
    ok('hapus permanen hanya yang dipilih', tree() == {p: h for p, h in before.items() if p not in aman}); w.js('goBack()')
    # Simpan = nggak disarankan lagi
    w.click('[data-c=buram]'); w.click('#list .th'); nm = w.text('#vn').split(',')[0]; w.click('#vk'); w.js('goBack()'); w.js('App.scan()'); w.idle(); ok('file yang disimpan nggak disarankan lagi', not any(p.endswith(nm) for p in w.list()), nm)
    # kecepatan: 3.000 foto tambahan
    import random
    os.makedirs('/tmp/b/DCIM/Ramai', exist_ok=True); src = [base[k].resize((1200, 1200 * base[k].height // base[k].width)) for k in base]
    for k in range(3000):
        i = src[k % 4]; x, y = random.randint(0, 200), random.randint(0, 150); i.crop((x, y, x + 1000, y + 600)).save(f'/tmp/b/DCIM/Ramai/foto{k}.jpg', quality=70 + k % 20)
    subprocess.run('cd /tmp/b && tar cf /tmp/b.tar .', shell=True, check=True); adb('push', '/tmp/b.tar', '/data/local/tmp/b.tar'); sh('cd /sdcard && tar xf /data/local/tmp/b.tar 2>/dev/null')
    t = time.time(); w.js("document.getElementById('again').click()"); time.sleep(6); shot('menilai'); s0 = json.loads(w.js('App.state()')); log('6 detik setelah mulai:', s0['phase'], s0['done'], '/', s0['total'], 'dari', s0['files'], 'file'); w.idle(420); log(f'3.000 foto selesai dinilai dalam {time.time()-t:.0f} dtk')
    t = time.time(); w.js('App.scan()'); time.sleep(.3)
    while json.loads(w.js('App.state()'))['run']: time.sleep(.1)
    dt = time.time() - t; log(f'pindai ulang 3.000 foto: {dt:.1f} dtk'); ok('pindai ulang cepat', dt < 15, dt)
    cr = sh('logcat -d -b crash'); ok('nggak ada crash', PKG not in cr, cr[:1500]); log(sh("logcat -d | grep -E 'BeresHP|TransportRuntime|SecurityException' | tail -20"))
try: main()
except Exception: log(traceback.format_exc()); bad.append('tes berhenti'); shot('GAGAL'); log(sh('logcat -d -b crash | tail -40'))
log('\nHASIL:', 'SEMUA LULUS' if not bad else f'GAGAL {bad}'); sys.exit(1 if bad else 0)
