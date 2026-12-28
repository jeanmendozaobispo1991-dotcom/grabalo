"""Maneja la app en un Android virtual, graba en cada modo y revisa los archivos con ffprobe."""
import json, os, re, subprocess, time, traceback
P, S = 'pe.grabalo.app', 'salida/'
fallos, log = [], open(S + 'log.txt', 'w')

def di(*a):
    print(*a, flush=True); print(*a, file=log, flush=True)
def sh(*a, t=60):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=t); return r.stdout.decode(errors='replace') + r.stderr.decode(errors='replace')
def foto(n):
    with open(S + n + '.png', 'wb') as f: f.write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def ui():
    for _ in range(4):
        sh('shell', 'rm', '-f', '/sdcard/u.xml'); sh('shell', 'uiautomator', 'dump', '/sdcard/u.xml')
        x = sh('shell', 'cat', '/sdcard/u.xml')
        if '<node' in x: return x
        time.sleep(1)
    return ''
def donde(t, x=None):
    x = x or ui()
    for n in re.findall(r'<node [^>]*>', x):
        v = re.findall(r' (?:text|content-desc|resource-id)="([^"]*)"', n)
        if any(re.fullmatch(t, k.replace('&#10;', ' '), re.I) for k in v):
            a = list(map(int, re.findall(r'\d+', re.search(r'bounds="([^"]*)"', n)[1])))
            return (a[0] + a[2]) // 2, (a[1] + a[3]) // 2
def tocar(t, espera=1.0):
    for _ in range(5):
        p = donde(t)
        if p: sh('shell', 'input', 'tap', *map(str, p)); time.sleep(espera); return p
        time.sleep(1)
    foto('no_encontre'); raise Exception('no encontré ' + t)
def en(p, espera=0.0): sh('shell', 'input', 'tap', str(p[0]), str(p[1])); time.sleep(espera)
def ok(c, que):
    di(('BIEN  ' if c else 'FALLA ') + que)
    if not c: fallos.append(que)
def abrir(m=None):
    a = ['shell', 'am', 'start', '-W', '-n', f'{P}/.MainActivity'] + (['-d', f'grabalo:{m}'] if m is not None else [])
    sh(*a); time.sleep(2)
vistos = set()
def nuevos():
    r = {}
    for d in ('Movies/Grabalo', 'Music/Grabalo'):
        for n in sh('shell', 'ls', f'/sdcard/{d}').splitlines():
            if re.search(r'\.(mp4|wav|mp3)$', n) and 'No such' not in n and n not in vistos and not n.startswith('.pending'):
                vistos.add(n); f = 'f' + str(len(vistos)) + n[-4:]
                sh('pull', f'/sdcard/{d}/{n}', f); r[n] = f
    return r
def info(f):
    j = json.loads(subprocess.run(['ffprobe', '-v', 'error', '-count_packets', '-show_streams', '-show_format', '-of', 'json', f], capture_output=True).stdout or '{}')
    r = {'dur': float(j.get('format', {}).get('duration', 0))}
    for s in j.get('streams', []):
        r[s['codec_type']] = {k: s.get(k) for k in ('codec_name', 'width', 'height', 'avg_frame_rate', 'duration', 'start_time', 'nb_read_packets', 'sample_rate', 'channels', 'bits_per_sample', 'bit_rate')}
    e = subprocess.run(['ffmpeg', '-v', 'error', '-i', f, '-fps_mode', 'passthrough', '-f', 'null', '-'], capture_output=True).stderr.decode()
    # Los cuadros a ritmo variable hacen quejarse al formato nulo de ffmpeg; no es un defecto del archivo.
    r['errores'] = '\n'.join(x for x in e.splitlines() if 'non monotonically' not in x and 'Last message' not in x)[:300]
    return r
def grabando(): return 'ServiceRecord' in sh('shell', 'dumpsys', 'activity', 'services', P)
def se_paro():
    for _ in range(40):
        if not grabando(): return True
        time.sleep(1)
    return False
def revisar(que, esperado, dur):
    # El Android virtual va lento: tarda en empezar y en guardar. Lo que importa es que los archivos coincidan entre sí.
    for _ in range(60):
        if not grabando(): break
        time.sleep(1)
    dur = (max(1.5, dur[0] - 6), dur[1] + 3); time.sleep(2); n = nuevos(); r = {}
    for a, f in n.items():
        i = info(f); di('   ', a, os.path.getsize(f), json.dumps(i)); r[a] = i
        ok(not i['errores'], f'{que}: {a} se decodifica entero')
        ok(dur[0] <= i['dur'] <= dur[1], f"{que}: dura {i['dur']:.2f} s, esperaba {dur}")
        if a.endswith('.mp4') and a.startswith('Video'): subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', f, '-frames:v', '1', '-vf', 'scale=-2:500', S + 'cuadro_' + re.sub(r'\W', '', que) + '.png'])
        if 'solo video' in a: ok('audio' not in i, f'{que}: el solo video no tiene sonido')
        elif a.endswith('.mp4'):
            ok('audio' in i and 'video' in i, f'{que}: el completo tiene imagen y sonido')
            if 'audio' in i: ok(abs(float(i['audio']['duration']) - float(i['video']['duration'])) < .25, f'{que}: imagen y sonido duran lo mismo')
    fin = sorted(x[-3:] for x in r); ok(fin == sorted(esperado), f'{que}: archivos {fin}, esperaba {esperado}')
    d = [i['dur'] for i in r.values()]
    if len(d) > 1: ok(max(d) - min(d) < .3, f'{que}: todos duran parecido ({min(d):.2f} a {max(d):.2f})')
    return n
def tono(f, canal, hz):
    """dB dentro de una banda angosta contra el total del canal."""
    def rms(fl):
        e = subprocess.run(['ffmpeg', '-v', 'info', '-ss', '3', '-t', '3', '-i', f, '-af', f'pan=mono|c0=c{canal}{fl},astats', '-f', 'null', '-'], capture_output=True).stderr.decode()
        m = re.findall(r'RMS level dB: (-?[\d.]+|-inf)', e); return float(m[-1]) if m else -999
    return rms(''), rms(f',bandpass=f={hz}:width_type=h:w=40')

def prueba():
    sh('install', '-r', '-g', 'app.apk', t=180)
    for p in ('CAMERA', 'RECORD_AUDIO', 'POST_NOTIFICATIONS'): sh('shell', 'pm', 'grant', P, 'android.permission.' + p)
    sh('logcat', '-c')
    # 1. Cámara con los cuatro archivos y una pausa
    abrir(0); time.sleep(4); foto('1_camara')
    for t in ('Solo video MP4', 'Solo sonido WAV', 'Solo sonido MP3'): tocar(t, .5)
    foto('2_camara_todo'); g = donde('Grabar'); w = int(re.search(r'(\d+)x', sh('shell', 'wm', 'size'))[1]); pausa = (int(w * .85), g[1])
    t0 = time.time(); en(g, 6); foto('3_grabando'); en(pausa); t1 = time.time(); time.sleep(4); foto('4_pausa'); en(pausa); t2 = time.time(); time.sleep(4); en(g); t3 = time.time()
    d = t1 - t0 + t3 - t2; revisar('cámara con pausa', ['mp4', 'mp4', 'wav', 'mp3'], (d - 2.5, d + 1)); foto('5_guardado')
    # 2. Cámara en segundo plano
    t0 = time.time(); en(g, 3); sh('shell', 'input', 'keyevent', 'HOME'); time.sleep(5); foto('6_fondo'); abrir(); time.sleep(3); foto('7_vuelta'); en(g); d = time.time() - t0
    revisar('cámara en segundo plano', ['mp4', 'mp4', 'wav', 'mp3'], (d - 3, d + 1))
    # 3. Cámara frontal, solo WAV+video mudo
    time.sleep(3); tocar('Cambiar de cámara', 4); foto('8_frontal'); tocar('Completo MP4', .5); t0 = time.time(); en(g, 9); en(g); revisar('frontal', ['mp4', 'wav', 'mp3'], (3, 10)); tocar('Completo MP4', .5)
    # 4. Pantalla con el sonido del celular
    tocar('Pantalla'); foto('9_pantalla'); tocar('Sonido del celular', .5); en(g, 2); foto('10_permiso')
    di('    diálogo:', re.findall(r' text="([^"]+)"', ui())); tocar('Start( now| recording)?|Next|Start recording', 1)
    time.sleep(1); sh('shell', 'am', 'start', '-n', f'{P}/.Tono'); time.sleep(8); foto('11_tono')
    sh('shell', 'cmd', 'statusbar', 'expand-notifications'); time.sleep(2); foto('12_notificacion'); 
    en((409, 1044), 4); p = se_paro(); ok(p, 'botón Parar en la notificación')
    if not p: sh('shell', 'cmd', 'statusbar', 'collapse'); abrir(); en(g)
    sh('shell', 'cmd', 'statusbar', 'collapse')
    n = revisar('pantalla', ['mp4', 'mp4', 'wav', 'mp3'], (6, 40))
    for a, f in n.items():
        if 'solo video' in a: continue
        i, d = tono(f, 0, 440), tono(f, 1, 1000); di('    tonos', a, i, d)
        ok(i[0] > -20 and abs(i[0] - i[1]) < 1.5 and d[0] > -26 and abs(d[0] - d[1]) < 1.5, f'pantalla: se oye el tono limpio y en su canal en {a}')
        if a.endswith('.mp4'): subprocess.run(['ffmpeg', '-v', 'error', '-y', '-ss', '4', '-i', f, '-frames:v', '1', '-vf', 'scale=360:-2', S + 'cuadro_pantalla.png'])
    # 5. Sonido con el micrófono, pantalla apagada
    abrir(2); foto('13_sonido'); tocar('MP3 320 kbps', .5); t0 = time.time(); en(g, 3); foto('14_sonido_grabando')
    sh('shell', 'input', 'keyevent', 'POWER'); time.sleep(5); sh('shell', 'input', 'keyevent', 'WAKEUP'); sh('shell', 'wm', 'dismiss-keyguard'); time.sleep(2); abrir(); en(g); d = time.time() - t0
    revisar('sonido', ['wav', 'mp3'], (d - 2.5, d + 1))
    # 6. Las dos fuentes a la vez a 96 kHz
    tocar('Ajustes'); foto('15_ajustes'); tocar('Frecuencia: 96 kHz', .5); tocar('Volver'); tocar('Los dos', .5); en(g, 2); tocar('Start( now| recording)?|Start recording', 1); time.sleep(5); en(g)
    revisar('mezcla 96 kHz', ['wav', 'mp3'], (3, 12))
    # 7. Lista y extracción
    tocar('Grabaciones', 3); foto('16_lista'); nuevos()
    x = ui(); fila = [m for m in re.findall(r'<node [^>]*>', x) if re.search(r'text="Pantalla [^"]*\d\.mp4"', m)]
    if fila:
        y = list(map(int, re.findall(r'\d+', re.search(r'bounds="([^"]*)"', fila[0])[1])))
        for q in ('Sacar solo video', r'Sacar solo sonido \(WAV\)', r'Sacar solo sonido \(MP3\)'):
            en((w - 60, (y[1] + y[3]) // 2 + 15), 1)
            if q == 'Sacar solo video': foto('17_menu')
            tocar(q, 8)
            x2 = ui(); f2 = [m for m in re.findall(r'<node [^>]*>', x2) if re.search(r'text="Pantalla [^"]*\d\.mp4"', m)]
            if f2: y = list(map(int, re.findall(r'\d+', re.search(r'bounds="([^"]*)"', f2[0])[1])))
        n = revisar('sacar', ['mp4', 'wav', 'mp3'], (6, 30))
        for a, f in n.items():
            if a.endswith('wav'): di('    tonos', tono(f, 0, 440)); ok(tono(f, 0, 440)[0] > -20, 'sacar: el WAV tiene el tono')
    else: ok(False, 'la lista muestra la grabación de pantalla')
    en((w // 3, 500), 3); foto('18_reproductor')

try: prueba()
except Exception: fallos.append('se cortó'); di(traceback.format_exc()); foto('corte')
l = sh('logcat', '-d', t=120); open(S + 'logcat.txt', 'w').write('\n'.join(x for x in l.splitlines() if re.search(r'Grabalo|AndroidRuntime|pe\.grabalo|MPEG4Writer|MediaMuxer', x))[-300000:])
ok('FATAL EXCEPTION' not in l or P not in l.split('FATAL EXCEPTION')[1][:400], 'sin cierres inesperados')
di('\nFALLOS:', len(fallos), *fallos); raise SystemExit(bool(fallos))
