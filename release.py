"""Marca una versión nueva de la app para que los celulares que la tienen instalada se actualicen.
Uso: python3 release.py            (versión automática con la fecha de hoy)
     python3 release.py 2026.10.20-2
Después: git commit y git push. GitHub Pages publica solo en 1–2 minutos."""
import re, sys, datetime
cur = re.search(r"const VERSION='([^']*)';", open('sw.js').read()).group(1)
if len(sys.argv) > 1:
    ver = sys.argv[1]
else:
    today = datetime.date.today().strftime('%Y.%m.%d')
    n = int(cur.split('-')[1]) + 1 if cur.startswith(today + '-') else 1
    ver = f'{today}-{n}'
for f, pat, rep in [('sw.js', r"const VERSION='[^']*';", f"const VERSION='{ver}';"),
                    ('index.html', r'window\.__APP_VERSION="[^"]*";', f'window.__APP_VERSION="{ver}";')]:
    s = open(f).read(); s2 = re.sub(pat, rep, s)
    assert s != s2 or ver == cur, f'no se encontró la versión en {f}'
    open(f, 'w').write(s2)
print(cur, '->', ver)

# versión para compartir: copia la app en libre/ (arranca sin rutinas y guarda sus datos aparte)
import shutil, os
L = 'libre'
if os.path.isdir(L): shutil.rmtree(L)
os.makedirs(L)
for d in ['lib', 'icons']: shutil.copytree(d, os.path.join(L, d))
for f in ['anim3d.js', 'sw.js', 'male.glb', 'manifest.webmanifest']: shutil.copy(f, L)
s = open('index.html').read(); s2 = s.replace('window.__PWA=true;', 'window.__PWA=true;window.__FREE=true;', 1)
assert s != s2, 'no se encontró window.__PWA en index.html'
open(os.path.join(L, 'index.html'), 'w').write(s2)
print('libre/ actualizada')
