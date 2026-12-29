"""Cross-build the two desktop candidates on Linux from verified runtime downloads."""
from pathlib import Path
import hashlib, json, shutil, subprocess as sp, tempfile, zipfile, sys

app = Path(__file__).resolve().parent
cache = app/'build'
out = app/'dist'
cache.mkdir(exist_ok=True)
out.mkdir(exist_ok=True)
version = json.loads((app/'package.json').read_text())['version']
runtimes = {
    'electron-v45.8.2-win32-x64.zip': '995589212d0daceb6e37e828dcc565765c343aba9bf2b7acbc4f912c8b1be3b3',
    'electron-v45.8.2-linux-x64.zip': 'fac4e412c83c71d4fe78c098aba46486db84e76e7511bce28dfe914ee2c737a3',
    'runtime-x86_64': '617aa77314d57c8b8e4fae9c3f0b35af7b30d5529cb69e98f64f92510ed98a46'
}
def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f,'sha256').hexdigest()
def download(name):
    p = cache/name
    if not p.exists():
        url = ('https://github.com/electron/electron/releases/download/v45.8.2/' if name.startswith('electron') else
               'https://github.com/AppImage/type2-runtime/releases/download/continuous/')
        sp.run(['curl','-fsSL','--retry','2',url+name,'-o',p],check=True)
    if digest(p) != runtimes[name]:
        raise ValueError(f'Checksum failed for {name}. Review upstream version before rebuilding.')
    return p

def package(win):
    kind = 'win32' if win else 'linux'
    runtime = download(f'electron-v45.8.2-{kind}-x64.zip')
    with tempfile.TemporaryDirectory(dir=cache) as tmp:
        base=Path(tmp)
        product=base/'CTRL_RA Soundboard'
        product.mkdir()
        sp.run(['unzip','-qo',runtime,'-d',product],check=True)
        (product/'resources/default_app.asar').unlink(missing_ok=True)
        dest=product/'resources/app'
        dest.mkdir()
        for filename in ['package.json','main.cjs','preload.cjs','storage.cjs','index.html','ui.js','ui.css',
                         'thumbnails.js','stop.js','stop.css','mini.css','mini.js','mini.html','client.js','audio.js','audio.css','banana.html','editor.js','editor.css','logo.png']:
            shutil.copyfile(app/filename,dest/filename)
        (dest/'icons').mkdir()
        for filename in ['settings.webp','panels.webp','plus-one.webp']:
            shutil.copyfile(app/'icons'/filename,dest/'icons'/filename)
        shutil.copytree(app.parent/'android/app/src/main/assets',dest/'assets')
        shutil.copyfile(app/'README.md',product/'README.md')
        if win:
            ico=base/'ctrlra.ico'
            sp.run(['convert',app/'logo.png','-define','icon:auto-resize=256,128,64,48,32,16',ico],check=True)
            sp.run(['node',app/'brand.mjs',product/'electron.exe',ico,product/'CTRL_RA Soundboard.exe'],check=True)
            (product/'electron.exe').unlink()
            target=out/f'CTRL_RA_Soundboard_Windows_Portable_v{version}_x64.zip'
            with zipfile.ZipFile(target,'w',zipfile.ZIP_DEFLATED,compresslevel=5) as z:
                for p in sorted(product.rglob('*')):
                    if p.is_file(): z.write(p,p.relative_to(base))
        else:
            stub=download('runtime-x86_64')
            (product/'electron').rename(product/'ctrl-ra-soundboard')
            shutil.copyfile(app/'logo.png',product/'ctrl-ra.png')
            (product/'.DirIcon').symlink_to('ctrl-ra.png')
            shutil.copyfile(app/'ctrl-ra-pipewire.sh',product/'ctrl-ra-pipewire.sh')
            (product/'ctrl-ra-pipewire.sh').chmod(0o755)
            (product/'org.ctrl_ra.Soundboard.desktop').write_text("""[Desktop Entry]
Type=Application
Name=CTRL_RA Soundboard
Exec=ctrl-ra-soundboard
Icon=ctrl-ra
Terminal=false
Categories=AudioVideo;Audio;
""")
            (product/'AppRun').write_text("""#!/bin/sh
set -eu
root=$(dirname "$(readlink -f "$0")")
case "${1-}" in
  --pipewire) exec "$root/ctrl-ra-pipewire.sh" ;;
  --help-ctrl-ra) cat "$root/README.md"; exit ;;
esac
exec "$root/ctrl-ra-soundboard" "$@"
""")
            (product/'AppRun').chmod(0o755)
            target=out/f'CTRL_RA_Soundboard_Linux_v{version}_x86_64.AppImage'
            sq=base/'image.sqfs'
            sp.run(['mksquashfs',product,sq,'-noappend','-comp','gzip','-b','1M','-all-root','-no-progress',
                    '-processors','3','-quiet'],check=True)
            with target.open('wb') as f:
                for part in (stub,sq):
                    with part.open('rb') as src:shutil.copyfileobj(src,f)
            target.chmod(0o755)
        print(digest(target),target.name,flush=True)
if __name__=='__main__':
    sp.run(['npm','run','build'],cwd=app,check=True)
    for name in sys.argv[1:] or ['win32','linux']:
        if name not in ('win32','linux'):raise ValueError(name)
        package(name=='win32')
