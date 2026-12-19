"""Check the generated Windows library against the shared Android assets."""
import base64
import collections
import hashlib
import io
import json
import re
import wave
from build_windows import ASSETS, WINDOWS


def pcm(data):
    with wave.open(io.BytesIO(data), 'rb') as wav:
        if wav.getparams()[:3] != (2, 2, 44100):
            raise ValueError('Unexpected audio format')
        content = wav.readframes(wav.getnframes())
        if not any(content) or len(content) != wav.getnframes() * 4:
            raise ValueError('Silent or truncated recording')
        return hashlib.sha256(content).digest()


def check():
    page = (WINDOWS / 'Soundboard.html').read_bytes()
    match = re.search(rb'<script id="initial" type="application/json">(.*?)</script>', page)
    if not match:
        raise ValueError('Missing data')
    clips = json.loads(match[1])['clips']
    catalog = json.loads((ASSETS / 'stock.json').read_bytes())
    if not catalog or len(clips) != len(catalog):
        raise ValueError('Catalog length mismatch')
    sounds, ids = set(), set()
    for entry, clip in zip(catalog, clips):
        uid = entry['id']
        if uid in ids or any(entry[k] != clip[k] for k in ('id', 'name', 'section')):
            raise ValueError(f'Bad catalog entry {uid}')
        ids.add(uid)
        sound = pcm(base64.b64decode(clip['audio'], validate=True))
        if sound in sounds or sound != pcm((ASSETS / 'stock' / (uid + '.wav')).read_bytes()):
            raise ValueError(f'Duplicate or mismatched audio {uid}')
        sounds.add(sound)
        png = (ASSETS / 'stock' / (uid + '.png')).read_bytes()
        for key in ('image', 'defaultImage'):
            if base64.b64decode(clip[key], validate=True) != png:
                raise ValueError(f'Mismatched PNG {uid}')
    print('OK', len(clips), dict(collections.Counter(c['section'] for c in clips)))


if __name__ == '__main__':
    check()
