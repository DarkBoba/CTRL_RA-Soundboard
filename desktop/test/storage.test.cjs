'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const { createStore } = require('../storage.cjs');

const repo = path.resolve(__dirname, '../..');
const assets = path.join(repo, 'android/app/src/main/assets');
const png = fs.readFileSync(path.join(assets, 'stock/s01.png')).toString('base64');

function wave(sample = 0) {
  const wav = Buffer.alloc(48);
  wav.write('RIFF', 0);
  wav.writeUInt32LE(40, 4);
  wav.write('WAVEfmt ', 8);
  wav.writeUInt32LE(16, 16);
  wav.writeUInt16LE(1, 20);
  wav.writeUInt16LE(2, 22);
  wav.writeUInt32LE(44100, 24);
  wav.writeUInt32LE(176400, 28);
  wav.writeUInt16LE(4, 32);
  wav.writeUInt16LE(16, 34);
  wav.write('data', 36);
  wav.writeUInt32LE(4, 40);
  wav.writeInt16LE(sample, 44);
  return wav.toString('base64');
}

function clip(id, fields = {}) {
  return {
    id, name: 'Одинаковое название', section: 'server', favorite: false, count: 0,
    audio: wave(), image: png, defaultImage: png, ...fields,
  };
}

function board(clips) {
  return { catalogRevision: 9, localVolume: 0.7, clips };
}

function input(library, format = 'soundboard-browser-1') {
  return JSON.stringify({ format, library });
}

function directory(context) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ctrlra-storage-test-'));
  context.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function readStock() {
  const entries = JSON.parse(fs.readFileSync(path.join(assets, 'stock.json'), 'utf8'));
  return board(entries.map(entry => clip(entry.id, {
    ...entry,
    audio: fs.readFileSync(path.join(assets, 'stock', `${entry.id}.wav`)).toString('base64'),
    image: fs.readFileSync(path.join(assets, 'stock', `${entry.id}.png`)).toString('base64'),
    defaultImage: fs.readFileSync(path.join(assets, 'stock', `${entry.id}.png`)).toString('base64'),
  })));
}

test('preserves the Android Board.writeBackup fixture field for field', context => {
  const store = createStore(directory(context), board([clip('s01')]));
  const exportedByAndroid = fs.readFileSync(path.join(__dirname, 'fixtures/android-0.20.1-edited.json'), 'utf8');
  const library = store.inspect(exportedByAndroid);
  assert.equal(library.clips.length, 2);
  assert.equal(library.clips[0].name, library.clips[1].name);
  assert.equal(library.quickSlots[0], '');
  assert.deepEqual(library.soundSets[0].ids, ['custom-fixture-2', 'custom-fixture-1']);
  store.save(library, true);
  assert.deepEqual(JSON.parse(store.exportJSON()), JSON.parse(exportedByAndroid));
});

test('round-trips an Android-shaped edited library, with history local to the app', context => {
  const dir = directory(context);
  const stock = board([clip('s01'), clip('s02'), clip('s03')]);
  const store = createStore(dir, stock);
  const edited = {
    ...board([clip('s02', { favorite: true, count: 83, volume: 0.37, speed: 1.65, loop: true, hotkey: 'Shift+KeyG', labelColor: 7 }),
      clip('my-recording', { section: 'custom', category: 'Записи', pinned: true, audio: wave(7), image: '' })]),
    categories: ['Записи'], slotSet: 'Переименованный',
    soundSets: [{ name: 'Переименованный', ids: ['my-recording', 's02'] }],
    quickSlots: ['', 's02', '', 'my-recording'], normalize: true, multi: false,
    history: ['s02'], local: 'some audio-device ID', remote: 'something else',
  };
  const reviewed = store.inspect(input(edited));
  assert.deepEqual(reviewed.history, []);
  assert.equal(reviewed.local, -1);
  assert.equal(reviewed.remote, -2);
  assert.deepEqual(reviewed.clips.map(item => item.id), ['s02', 'my-recording']);
  reviewed.history = ['s02', 's02', 'my-recording'];
  store.save(reviewed, true);
  assert.deepEqual(createStore(dir, stock).load(), reviewed);
  const exported = JSON.parse(store.exportJSON());
  assert.equal('history' in exported.library, false);
  assert.deepEqual(store.inspect(store.exportJSON()), { ...reviewed, history: [] });
});

test('migrates a pre-9 Windows-style library and retains edited fields and list order', context => {
  const store = createStore(directory(context), board([clip('s01'), clip('c01'), clip('s37'), clip('n01')]));
  const old = {
    clips: [
      clip('c01', { section: 'classic', audio: '', count: 9, favorite: true }),
      clip('mine', { section: 'custom', name: 'Моя запись', audio: wave(221) }),
    ],
    localVolume: 0.64,
  };
  const reviewed = store.inspect(input(old));
  assert.deepEqual(reviewed.clips.map(item => item.id), ['c01', 'mine', 's37', 'n01']);
  assert.equal(reviewed.clips[0].section, 'server');
  assert.equal(reviewed.clips[0].audio, wave());
  assert.equal(reviewed.clips[0].count, 9);
  assert.deepEqual(reviewed.quickSlots, ['c01', 'mine', 's37', 'n01', '', '', '', '']);
  assert.equal(store.importWarnings.length, 2);
});

test('rejects invalid media, references, duplicate IDs and unsupported versions without replacing the current library', context => {
  const dir = directory(context);
  const stock = board([clip('x'), clip('y')]);
  const store = createStore(dir, stock);
  store.save(store.load());
  const original = fs.readFileSync(path.join(dir, 'index.json'));
  for (const invalid of [
    input(stock, 'soundboard-browser-2'),
    input({ ...stock, catalogRevision: 10 }),
    input({ ...stock, clips: [clip('x'), clip('x')] }),
    input({ ...stock, quickSlots: ['x', 'x'] }),
    input({ ...stock, quickSlots: ['missing'] }),
    input({ ...stock, soundSets: [{ name: 'Набор', ids: ['missing'] }] }),
    input({ ...stock, soundSets: [{ name: 'Набор', ids: ['x', 'x'] }] }),
    input({ ...stock, slotSet: 'Удалённый' }),
    input({ ...stock, clips: [clip('x', { audio: 'd2F2' })] }),
    input({ ...stock, clips: [clip('x', { audio: wave() + '!' })] }),
    input({ ...stock, clips: [clip('x', { image: png.slice(0, -16) })] }),
  ]) {
    assert.throws(() => store.inspect(invalid));
  }
  assert.deepEqual(fs.readFileSync(path.join(dir, 'index.json')), original);
});

test('handles 500 clips and 50 sets, with metadata writes leaving all media and the checkpoint untouched', context => {
  const dir = directory(context);
  const stock = board([clip('stock')]);
  const store = createStore(dir, stock);
  const clips = Array.from({ length: 500 }, (_, i) => clip(`id-${i}`, { audio: wave(i), image: '', defaultImage: '' }));
  const soundSets = Array.from({ length: 50 }, (_, i) => ({
    name: `Набор ${i}`, ids: clips.map(item => item.id),
  }));
  const large = store.inspect(input({ ...board(clips), soundSets }));
  store.save(large, true);
  const mediaDir = path.join(dir, 'media');
  const media = fs.readdirSync(mediaDir);
  const mtimes = () => media.map(item => fs.statSync(path.join(mediaDir, item)).mtimeMs);
  const moments = mtimes();
  const checkpoints = path.join(dir, 'checkpoints');
  const before = fs.readdirSync(checkpoints);
  large.clips[0].count++;
  large.history.unshift(large.clips[0].id);
  store.save(large);
  assert.deepEqual(mtimes(), moments);
  assert.deepEqual(fs.readdirSync(checkpoints), before);
  const reopened = createStore(dir, stock);
  assert.deepEqual(reopened.load(), large);
  assert.equal(reopened.restore().clips[0].id, 'stock');
});

test('preserves both committed generations after an interrupted replacement', context => {
  const dir = directory(context);
  const stock = board([clip('old')]);
  const store = createStore(dir, stock);
  store.save(board([clip('current', { audio: wave(1) })]), true);
  const prior = store.load();
  const index = path.join(dir, 'index.json');
  const rename = fs.renameSync;
  fs.renameSync = (src, dest) => {
    if (dest === index) throw Object.assign(new Error('ENOSPC'), { code: 'ENOSPC' });
    rename(src, dest);
  };
  try {
    assert.throws(() => store.save(board([clip('new', { audio: wave(2) })]), true), /ENOSPC/);
  } finally {
    fs.renameSync = rename;
  }
  const reopened = createStore(dir, stock);
  assert.deepEqual(reopened.load(), prior);
  assert.equal(reopened.restore().clips[0].id, 'old');
});

test('reports corrupted active or backup data and protects the available copy', context => {
  const stock = board([clip('local')]);
  const firstDir = directory(context);
  const secondDir = directory(context);
  for (const dir of [firstDir, secondDir]) {
    const store = createStore(dir, stock);
    store.save(board([clip('mine', { audio: wave(5) })]), true);
  }

  fs.writeFileSync(path.join(firstDir, 'index.json'), '{"format":');
  const first = createStore(firstDir, stock);
  assert.equal(first.load().clips[0].id, 'local');
  assert.match(first.warning, /недоступна/);
  assert.throws(() => first.save(board([clip('another')])), /недоступна/);
  assert.equal(first.restore().clips[0].id, 'local');
  assert.equal(createStore(firstDir, stock).load().clips[0].id, 'local');

  const snapshots = path.join(secondDir, 'checkpoints');
  fs.writeFileSync(path.join(snapshots, fs.readdirSync(snapshots)[0]), '{}');
  const second = createStore(secondDir, stock);
  assert.equal(second.load().clips[0].id, 'mine');
  assert.match(second.warning, /повреждена/);
  assert.equal(second.hasBackup(), false);
  assert.throws(() => second.restore(), /отсутствует/);
});

test('opens the actual Windows 0.9.0 catalog with RIFF LIST chunks and the actual Android stock assets', context => {
  const builder = path.join(repo, 'tools/build_windows.py');
  if (!fs.existsSync(builder)) return context.skip('Windows catalog generator is unavailable.');
  const stock = readStock();
  const store = createStore(directory(context), stock);
  const legacyRaw = execFileSync('python3', ['-B', '-c', [
    'import json, sys',
    'sys.path.insert(0, "tools")',
    'from build_windows import make_library',
    'print(json.dumps({"format": "soundboard-browser-1", "library": make_library()}))',
  ].join('\n')], { cwd: repo, maxBuffer: 150 * 1024 * 1024, encoding: 'utf8' });
  const legacy = store.inspect(legacyRaw);
  const android = store.inspect(input(stock));
  assert.deepEqual(legacy.clips.map(item => item.id), android.clips.map(item => item.id));
  const wav = Buffer.from(legacy.clips[0].audio, 'base64');
  const original = Buffer.from(android.clips[0].audio, 'base64');
  assert.equal(wav.toString('ascii', 36, 40), 'LIST');
  const data = 44 + wav.readUInt32LE(40);
  assert.equal(wav.toString('ascii', data, data + 4), 'data');
  assert.deepEqual(wav.subarray(data + 8), original.subarray(44));
  store.save(legacy);
  assert.deepEqual(store.inspect(store.exportJSON()), legacy);
});

test('desktop send levelling is saved locally without changing Android backups', context => {
  const dir = directory(context);
  const stock = board([clip('s01')]);
  const store = createStore(dir, stock);
  const current = store.load();
  assert.equal(current.levelSend, true);
  current.levelSend = false;
  store.save(current);
  assert.equal(createStore(dir, stock).load().levelSend, false);
  assert.equal('levelSend' in JSON.parse(store.exportJSON()).library, false);
});
