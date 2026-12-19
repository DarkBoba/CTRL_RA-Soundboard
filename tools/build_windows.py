"""Generate the portable offline HTML from the common asset directory."""
import base64
import io
import json
from pathlib import Path
import re
import struct
import wave

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'android/app/src/main/assets'
WINDOWS = ROOT / 'windows'


def b64(data):
    return base64.b64encode(data).decode('ascii')


def make_library():
    options = json.loads((WINDOWS / 'defaults.json').read_bytes())
    catalog = json.loads((ASSETS / 'stock.json').read_bytes())
    info = base64.b64decode(options['infoChunk'], validate=True)
    clips, seen = [], set()
    for entry in catalog:
        uid = entry['id']
        if not re.fullmatch(r'[A-Za-z0-9_-]+', uid) or uid in seen:
            raise ValueError(f'Invalid or repeated id {uid}')
        seen.add(uid)
        if entry['section'] not in ('server', 'custom') or not entry['name'].strip():
            raise ValueError(uid)
        source = ASSETS / 'stock' / uid
        wav = source.with_suffix('.wav').read_bytes()
        png = source.with_suffix('.png').read_bytes()
        if not png.startswith(b'\x89PNG\r\n\x1a\n') or wav[36:40] != b'data':
            raise ValueError(f'Bad PNG or nonstandard WAV header in {uid}')
        with wave.open(io.BytesIO(wav), 'rb') as sound:
            if sound.getparams()[:3] != (2, 2, 44100) or not sound.getnframes():
                raise ValueError(f'Expected 44.1 kHz 16-bit stereo audio in {uid}')
            if sound.getnframes() * 4 != len(wav) - 44:
                raise ValueError(f'Bad audio length in {uid}')
        images = dict(image=b64(png), defaultImage=b64(png))
        # Restore the original Windows metadata and field order for v0.9.0.
        if uid in options['legacyWavInfo']:
            size = struct.pack('<I', len(wav) + len(info) - 8)
            wav = wav[:4] + size + wav[8:36] + info + wav[36:]
            clip = dict(entry, audio=b64(wav), **images)
        else:
            clip = dict(entry, **images, audio=b64(wav))
        clips.append(dict(clip, count=0, favorite=False))
    return dict(clips=clips, **options['settings'])


def build():
    template = (WINDOWS / 'Soundboard.template.html').read_bytes()
    if template.count(b'@@STOCK_JSON@@') != 1 or template.count(b'@@LOGO_PNG@@') != 2:
        raise ValueError('Template placeholders are missing')
    library = make_library()
    data = json.dumps(library, ensure_ascii=False, separators=(',', ':')).replace('<', r'\u003c')
    logo = (WINDOWS / 'Logo/CTRL_RA_Soundboard.png').read_bytes()
    page = template.replace(b'@@LOGO_PNG@@', base64.b64encode(logo))
    target = WINDOWS / 'Soundboard.html'
    target.write_bytes(page.replace(b'@@STOCK_JSON@@', data.encode('utf-8')))
    print(target, len(library['clips']), 'sounds')


if __name__ == '__main__':
    build()
