'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { createHash, randomUUID } = require('node:crypto');
const { inflateSync } = require('node:zlib');

const PORTABLE_FORMAT = 'soundboard-browser-1';
const LOCAL_FORMAT = 'ctrlra-desktop-index-1';
const REVISION = 9;
const MAX_WAV = 5_325_000;
const MAX_PNG = 1_125_000;
const MAX_MEDIA = 80 * 1024 * 1024;
const MAX_JSON = 150 * 1024 * 1024;
const MAX_INDEX = 8 * 1024 * 1024;
const MEDIA_FIELDS = ['audio', 'image', 'defaultImage'];
const PNG_SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
const KEY_CODE = /^(?:Shift\+)?(?:Key[A-Z]|Digit[0-9]|Numpad(?:[0-9]|Add|Subtract|Multiply|Divide|Decimal)|F(?:[2-4]|[6-9]|10))$/;
const BLOB_NAME = /^[a-f0-9]{64}\.(?:wav|png)$/;
const CHECKPOINT_NAME = /^\d{13}-[a-f0-9-]{36}\.json$/;

function requireValid(value, message) {
  if (!value) throw new Error(message);
}

function object(value, label) {
  requireValid(value && typeof value === 'object' && !Array.isArray(value), label);
  return value;
}

function list(value, limit, label) {
  requireValid(Array.isArray(value) && value.length <= limit, label);
  return value;
}

function string(value, limit, label) {
  requireValid(typeof value === 'string' && value.length <= limit, label);
  return value;
}

function number(value, min, max, label) {
  requireValid(Number.isFinite(value) && value >= min && value <= max, label);
  return value;
}

function integer(value, min, max, label) {
  requireValid(Number.isInteger(value), label);
  return number(value, min, max, label);
}

function boolean(value, label) {
  requireValid(typeof value === 'boolean', label);
  return value;
}

function optional(value, fallback) {
  return value === undefined ? fallback : value;
}

function unique(value, seen, label) {
  requireValid(!seen.has(value), label);
  seen.add(value);
  return value;
}

function name(value, seen, label) {
  string(value, 40, label);
  requireValid(value.length > 0 && value === value.trim(), label);
  unique(value.toLowerCase(), seen, label);
  return value;
}

function reference(value, ids, label) {
  requireValid(ids.has(value), label);
  return value;
}

function checkWav(data) {
  const error = 'Требуется WAV PCM 16 бит, 44 100 Гц, стерео.';
  requireValid(data.length >= 48 && data.toString('ascii', 0, 4) === 'RIFF' &&
    data.readUInt32LE(4) === data.length - 8 && data.toString('ascii', 8, 12) === 'WAVE', error);
  let format = false;
  let samples = false;
  for (let offset = 12; offset < data.length;) {
    requireValid(offset + 8 <= data.length, error);
    const tag = data.toString('ascii', offset, offset + 4);
    const length = data.readUInt32LE(offset + 4);
    const start = offset + 8;
    offset = start + length + (length % 2);
    requireValid(offset <= data.length, error);
    if (tag === 'fmt ') {
      requireValid(!format && length >= 16 && data.readUInt16LE(start) === 1 &&
        data.readUInt16LE(start + 2) === 2 && data.readUInt32LE(start + 4) === 44100 &&
        data.readUInt32LE(start + 8) === 176400 && data.readUInt16LE(start + 12) === 4 &&
        data.readUInt16LE(start + 14) === 16, error);
      format = true;
    }
    if (tag === 'data') {
      requireValid(!samples && length > 0 && length % 4 === 0, error);
      samples = true;
    }
  }
  requireValid(format && samples, error);
}

const CRC_TABLE = Uint32Array.from({ length: 256 }, (_, value) => {
  for (let bit = 0; bit < 8; bit++) value = (value >>> 1) ^ ((value & 1) ? 0xedb88320 : 0);
  return value;
});

function crc32(data, start, end) {
  let crc = 0xffffffff;
  for (let i = start; i < end; i++) crc = (crc >>> 8) ^ CRC_TABLE[(crc ^ data[i]) & 255];
  return (crc ^ 0xffffffff) >>> 0;
}

function checkPng(data) {
  const error = 'Требуется исправная обложка PNG до 1024 × 1024.';
  requireValid(data.length >= 57 && data.subarray(0, 8).equals(PNG_SIGNATURE), error);
  requireValid(data.readUInt32BE(8) === 13 && data.toString('ascii', 12, 16) === 'IHDR', error);
  const width = data.readUInt32BE(16);
  const height = data.readUInt32BE(20);
  const depth = data[24];
  const type = data[25];
  const depths = { 0: [1, 2, 4, 8, 16], 2: [8, 16], 3: [1, 2, 4, 8], 4: [8, 16], 6: [8, 16] };
  const channels = { 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 };
  const interlaced = data[28];
  requireValid(width > 0 && width <= 1024 && height > 0 && height <= 1024 &&
    depths[type]?.includes(depth) && data[26] === 0 && data[27] === 0 && interlaced <= 1, error);

  const compressed = [];
  let ended = false;
  let palette = false;
  for (let offset = 8; offset < data.length;) {
    requireValid(offset + 12 <= data.length, error);
    const length = data.readUInt32BE(offset);
    const body = offset + 8;
    const end = body + length;
    requireValid(end + 4 <= data.length && crc32(data, offset + 4, end) === data.readUInt32BE(end), error);
    const tag = data.toString('ascii', offset + 4, body);
    requireValid(tag !== 'IHDR' || offset === 8, error);
    if (tag === 'PLTE') {
      requireValid(!palette && compressed.length === 0 && length > 0 && length <= 768 && length % 3 === 0, error);
      palette = true;
    }
    if (tag === 'IDAT') compressed.push(data.subarray(body, end));
    if (tag === 'IEND') {
      requireValid(length === 0 && end + 4 === data.length, error);
      ended = true;
    }
    offset = end + 4;
  }
  requireValid(ended && compressed.length > 0 && (type !== 3 || palette), error);
  const passes = interlaced ?
    [[0, 0, 8, 8], [4, 0, 8, 8], [0, 4, 4, 8], [2, 0, 4, 4], [0, 2, 2, 4], [1, 0, 2, 2], [0, 1, 1, 2]] :
    [[0, 0, 1, 1]];
  const rows = [];
  let expected = 0;
  for (const [x, y, dx, dy] of passes) {
    if (x >= width || y >= height) continue;
    const stride = 1 + Math.ceil(Math.ceil((width - x) / dx) * channels[type] * depth / 8);
    const count = Math.ceil((height - y) / dy);
    rows.push({ stride, count });
    expected += stride * count;
  }
  let pixels;
  try {
    pixels = inflateSync(Buffer.concat(compressed), { maxOutputLength: expected });
  } catch {
    throw new Error(error);
  }
  requireValid(pixels.length === expected, error);
  let row = 0;
  for (const { stride, count } of rows) {
    for (let i = 0; i < count; i++, row += stride) requireValid(pixels[row] <= 4, error);
  }
}

function blobName(data, audio) {
  return createHash('sha256').update(data).digest('hex') + (audio ? '.wav' : '.png');
}

function decodeMedia(value, audio) {
  const max = audio ? MAX_WAV : MAX_PNG;
  const error = 'Некорректный файл или превышен допустимый размер.';
  string(value, Math.ceil(max / 3) * 4, error);
  if (!value && !audio) return null;
  const data = Buffer.from(value, 'base64');
  // Buffer accepts whitespace and ignores invalid characters, so verify the representation.
  const canonical = data.toString('base64');
  requireValid(data.length <= max && (canonical === value || canonical.slice(0, unpaddedLength(canonical)) === value), error);
  if (audio) checkWav(data);
  else checkPng(data);
  return data;
}

function normalizeLibrary(input, media, { portable = false, stock, notices } = {}) {
  object(input, 'Отсутствует библиотека.');
  const categoryNames = new Set();
  const categories = list(optional(input.categories, []), 50, 'Неверный список категорий.')
    .map(value => name(value, categoryNames, 'Некорректная или повторяющаяся категория.'));
  const ids = new Set();
  const keys = new Set();

  function clip(raw) {
    object(raw, 'Некорректная карточка звука.');
    const id = unique(string(raw.id, 120, 'Некорректный ID звука.'), ids, 'Повторяющийся ID звука.');
    const title = string(raw.name, 80, 'Некорректное название звука.');
    const section = raw.section === 'classic' ? 'server' : raw.section;
    requireValid(id && title.trim() && (section === 'server' || section === 'custom'), 'Некорректная карточка звука.');
    const category = optional(raw.category, '');
    requireValid(category === '' || categories.includes(category), 'Неизвестная категория звука.');
    const hotkey = string(optional(raw.hotkey, ''), 32, 'Недопустимая горячая клавиша.');
    if (hotkey) {
      requireValid(KEY_CODE.test(hotkey), 'Недопустимая горячая клавиша.');
      unique(hotkey, keys, 'Одна клавиша назначена нескольким звукам.');
    }
    const result = {
      id, name: title, section, category, hotkey,
      favorite: boolean(optional(raw.favorite, false), 'Некорректное избранное.'),
      pinned: boolean(optional(raw.pinned, false), 'Некорректное закрепление.'),
      labelColor: integer(optional(raw.labelColor, 0), 0, 7, 'Неверный цвет метки.'),
      loop: boolean(optional(raw.loop, false), 'Некорректный цикл.'),
      count: integer(optional(raw.count, 0), 0, 2147483647, 'Некорректный счётчик.'),
      volume: number(optional(raw.volume, 1), 0, 1, 'Некорректная громкость звука.'),
      speed: number(optional(raw.speed, 1), 0.5, 2, 'Некорректная скорость звука.'),
    };
    for (const field of MEDIA_FIELDS) {
      let value = optional(raw[field], '');
      if (portable && field === 'audio' && value === '' && /^c0[1-6]$/.test(id)) {
        const original = stock.clips.find(entry => entry.id === id);
        if (original) {
          value = original.audio;
          notices.push(`Встроенный WAV восстановлен для карточки «${title}».`);
        }
      }
      try {
        result[field] = media(value, id, field);
      } catch (error) {
        throw new Error(`«${title}» (${id}). ${error.message}`, { cause: error });
      }
    }
    return result;
  }

  const clips = list(input.clips, 500, 'Неверный список звуков или превышен предел в 500 карточек.').map(clip);
  const revision = integer(optional(input.catalogRevision, portable ? 0 : REVISION), 0, 2147483647, 'Неизвестная версия каталога.');
  requireValid(revision <= REVISION, 'Неизвестная версия каталога.');
  const setNames = new Set();
  const soundSets = list(optional(input.soundSets, []), 50, 'Неверный список наборов.').map(raw => {
    object(raw, 'Некорректный набор звуков.');
    const setName = name(raw.name, setNames, 'Некорректное или повторяющееся имя набора.');
    const seen = new Set();
    const references = list(raw.ids, 500, 'Неверный список звуков набора.').map(id =>
      unique(reference(id, ids, 'Набор ссылается на отсутствующий звук.'), seen, 'Звук повторяется в наборе.'));
    return { name: setName, ids: references };
  });
  const slotSet = string(optional(input.slotSet, ''), 40, 'Некорректный источник быстрых слотов.');
  requireValid(slotSet === '' || soundSets.some(set => set.name === slotSet), 'Источник быстрых слотов отсутствует.');
  const assigned = new Set();
  const quickSlots = list(optional(input.quickSlots, []), 8, 'Неверный список быстрых слотов.').map(id =>
    id === '' ? '' : unique(reference(id, ids, 'Слот ссылается на отсутствующий звук.'), assigned, 'Звук повторяется в быстрых слотах.'));
  const history = portable ? [] : list(optional(input.history, []), 50, 'Неверная история запусков.')
    .map(id => reference(id, ids, 'История ссылается на отсутствующий звук.'));

  if (portable && revision < REVISION && clips.some(entry => /^[sc]\d{2}$/.test(entry.id))) {
    const additions = stock.clips.filter(entry => /^(?:s(?:3[7-9]|4[0-8])|n(?:0[1-9]|1[01]))$/.test(entry.id) && !ids.has(entry.id));
    const before = clips.length;
    for (const entry of additions.slice(0, 500 - before)) {
      if (!media.canAdd?.(entry)) break;
      clips.push(clip(entry));
    }
    if (clips.length > before) notices.push(`Добавлены новые звуки штатного каталога. Количество — ${clips.length - before}.`);
  }

  if (input.quickSlots === undefined || quickSlots.length === 0) {
    for (let index = 0; index < 8; index++) quickSlots.push(clips[index]?.id ?? '');
  }
  return {
    catalogRevision: REVISION,
    local: -1,
    remote: -2,
    remoteVolume: number(optional(input.remoteVolume, 0.7), 0, 1, 'Некорректная громкость передачи.'),
    localVolume: number(optional(input.localVolume, 1), 0, 1, 'Некорректная общая громкость.'),
    multi: boolean(optional(input.multi, true), 'Некорректный режим воспроизведения.'),
    levelSend: boolean(optional(input.levelSend, true), 'Некорректное выравнивание передачи.'),
    normalize: boolean(optional(input.normalize, false), 'Некорректный режим громкости.'),
    history, slotSet, quickSlots, soundSets, categories, clips,
  };
}

function mediaBudget() {
  let bytes = 0;
  return size => {
    bytes += size;
    requireValid(bytes <= MAX_MEDIA, 'Аудио и обложки превышают общий предел в 80 МБ.');
    return bytes;
  };
}

function base64Length(value) {
  return Math.floor(unpaddedLength(value) * 3 / 4);
}

function unpaddedLength(value) {
  if (value.endsWith('==')) return value.length - 2;
  if (value.endsWith('=')) return value.length - 1;
  return value.length;
}

function copyLibrary(library) {
  return {
    ...library,
    history: [...library.history],
    categories: [...library.categories],
    quickSlots: [...library.quickSlots],
    soundSets: library.soundSets.map(set => ({ ...set, ids: [...set.ids] })),
    clips: library.clips.map(clip => ({ ...clip })),
  };
}

function freezeLibrary(library) {
  for (const clip of library.clips) Object.freeze(clip);
  for (const set of library.soundSets) {
    Object.freeze(set.ids);
    Object.freeze(set);
  }
  for (const value of Object.values(library)) {
    if (Array.isArray(value)) Object.freeze(value);
  }
  return Object.freeze(library);
}

function inlineMedia() {
  const budget = mediaBudget();
  const validate = (value, _id, field) => {
    const data = decodeMedia(value, field === 'audio');
    budget(data?.length ?? 0);
    return data?.toString('base64') ?? '';
  };
  validate.canAdd = entry => budget(0) + MEDIA_FIELDS.reduce((size, field) => size + base64Length(entry[field]), 0) <= MAX_MEDIA;
  return validate;
}

function readBounded(file, limit) {
  const fd = fs.openSync(file, 'r');
  try {
    const { size } = fs.fstatSync(fd);
    requireValid(size <= limit, 'Слишком большой файл библиотеки.');
    const result = Buffer.alloc(size);
    requireValid(fs.readSync(fd, result, 0, size, null) === size, 'Файл библиотеки повреждён.');
    return result;
  } finally {
    fs.closeSync(fd);
  }
}

function flushDirectory(directory) {
  if (process.platform === 'win32') return;
  const fd = fs.openSync(directory, 'r');
  try {
    fs.fsyncSync(fd);
  } finally {
    fs.closeSync(fd);
  }
}

function atomicWrite(file, data) {
  const temp = `${file}.${randomUUID()}.tmp`;
  try {
    const fd = fs.openSync(temp, 'wx', 0o600);
    try {
      fs.writeFileSync(fd, data);
      fs.fsyncSync(fd);
    } finally {
      fs.closeSync(fd);
    }
    requireValid(readBounded(temp, data.length).equals(data), 'Записанный файл не прошёл проверку.');
    fs.renameSync(temp, file);
  } finally {
    try { fs.rmSync(temp, { force: true }); } catch { /* A failed cleanup cannot invalidate the committed file. */ }
  }
}

function createStore(dir, stock) {
  const indexFile = path.join(dir, 'index.json');
  const mediaDir = path.join(dir, 'media');
  const checkpointDir = path.join(dir, 'checkpoints');
  const original = freezeLibrary(normalizeLibrary(stock, inlineMedia()));
  let active;
  let previous;
  let previousName = '';
  let recoveryNeeded = false;
  let warning = '';
  let importWarnings = [];

  function readNames(directory) {
    try {
      return fs.readdirSync(directory);
    } catch (error) {
      if (error.code !== 'ENOENT') throw error;
      return [];
    }
  }

  function readIndex(file) {
    const index = object(JSON.parse(readBounded(file, MAX_INDEX).toString('utf8')), 'Некорректный индекс библиотеки.');
    requireValid(index.format === LOCAL_FORMAT, 'Неизвестный формат индекса библиотеки.');
    requireValid(index.previous === '' || (typeof index.previous === 'string' && CHECKPOINT_NAME.test(index.previous)),
      'Некорректная ссылка на резервную копию.');
    return index;
  }

  function hydrate(index) {
    const contents = new Map();
    const budget = mediaBudget();
    const library = freezeLibrary(normalizeLibrary(index.library, (value, _id, field) => {
      const audio = field === 'audio';
      if (value === '' && !audio) return '';
      requireValid(typeof value === 'string' && BLOB_NAME.test(value) && value.endsWith(audio ? '.wav' : '.png'),
        'Неверная ссылка на медиафайл.');
      if (!contents.has(value)) {
        const data = readBounded(path.join(mediaDir, value), audio ? MAX_WAV : MAX_PNG);
        requireValid(blobName(data, audio) === value, 'Контрольная сумма файла не совпадает.');
        if (audio) checkWav(data);
        else checkPng(data);
        contents.set(value, { base64: data.toString('base64'), size: data.length });
      }
      const cached = contents.get(value);
      budget(cached.size);
      return cached.base64;
    }));
    return { library, index: index.library, entries: new Map(library.clips.map((clip, i) => [clip.id, { clip, stored: index.library.clips[i] }])), contents };
  }

  function getCurrent() {
    if (active) return active;
    const fallback = { library: original, entries: new Map(), contents: new Map() };
    let index;
    try {
      index = readIndex(indexFile);
      active = hydrate(index);
    } catch (error) {
      if (!index && error.code === 'ENOENT') {
        try {
          if (readNames(checkpointDir).every(file => !CHECKPOINT_NAME.test(file))) return (active = fallback);
        } catch { /* Report the unreadable folder below. */ }
      }
      recoveryNeeded = true;
      warning = 'Рабочая библиотека недоступна. Восстановите резервную копию или экспортируйте доступные данные.';
    }

    try {
      const candidates = index ? [index.previous].filter(Boolean) :
        readNames(checkpointDir).filter(file => CHECKPOINT_NAME.test(file)).sort().reverse();
      for (const candidate of candidates) {
        try {
          previous = hydrate(readIndex(path.join(checkpointDir, candidate)));
          previousName = candidate;
          break;
        } catch {
          if (!recoveryNeeded) warning = 'Резервная копия библиотеки повреждена.';
        }
      }
    } catch {
      if (!recoveryNeeded) warning = 'Резервная копия библиотеки недоступна.';
    }
    if (!active) active = previous || fallback;
    return active;
  }

  function prepare(library) {
    const budget = mediaBudget();
    const contents = new Map();
    const blobs = new Map();
    const entries = new Map();
    const stored = normalizeLibrary(library, (value, id, field) => {
      if (typeof value !== 'string') throw new Error('Ожидается файл в формате base64.');
      let key = '';
      for (const snapshot of [active, previous]) {
        const entry = snapshot?.entries.get(id);
        if (!entry || entry.clip[field] !== value) continue;
        key = entry.stored[field];
        if (key) contents.set(key, snapshot.contents.get(key));
        break;
      }
      if (!key && value) {
        const audio = field === 'audio';
        const data = decodeMedia(value, audio);
        key = blobName(data, audio);
        const existing = active.contents.get(key) || previous?.contents.get(key);
        if (!existing) blobs.set(key, data);
        contents.set(key, existing || { base64: data.toString('base64'), size: data.length });
      }
      requireValid(key || field !== 'audio', 'Отсутствует WAV.');
      budget(key ? contents.get(key).size : 0);
      return key;
    });
    const normalized = {
      ...stored,
      clips: stored.clips.map(storedClip => {
        const clip = { ...storedClip };
        for (const field of MEDIA_FIELDS) clip[field] = contents.get(storedClip[field])?.base64 ?? '';
        entries.set(clip.id, { clip, stored: storedClip });
        return clip;
      }),
    };
    return { library: freezeLibrary(normalized), index: stored, entries, contents, blobs };
  }

  function writeBlob(name, bytes) {
    const file = path.join(mediaDir, name);
    try {
      if (readBounded(file, bytes.length).equals(bytes)) return;
    } catch { /* A missing or damaged blob is replaced by the verified data. */ }
    atomicWrite(file, bytes);
  }

  function prune() {
    try {
      for (const name of readNames(checkpointDir)) {
        if (CHECKPOINT_NAME.test(name) && name !== previousName) fs.unlinkSync(path.join(checkpointDir, name));
      }
      for (const name of readNames(mediaDir)) {
        if (BLOB_NAME.test(name) && !active.contents.has(name) && !previous?.contents.has(name)) {
          fs.unlinkSync(path.join(mediaDir, name));
        }
      }
    } catch { /* Retaining unused files is safe when cleanup cannot finish. */ }
  }

  function commit(candidate, checkpoint, reusePrevious = false) {
    const old = active;
    const rollback = checkpoint ? old.index ? old : prepare(old.library) : previous;
    const backupName = checkpoint ?
      `${Date.now()}-${randomUUID()}.json` : previousName;
    let committed = false;
    try {
      fs.mkdirSync(mediaDir, { recursive: true, mode: 0o700 });
      fs.mkdirSync(checkpointDir, { recursive: true, mode: 0o700 });
      for (const snapshot of [candidate, checkpoint ? rollback : undefined]) {
        for (const [name, data] of snapshot?.blobs || []) writeBlob(name, data);
      }
      if (candidate.blobs?.size || rollback?.blobs?.size) flushDirectory(mediaDir);
      if (checkpoint) {
        atomicWrite(path.join(checkpointDir, backupName), Buffer.from(JSON.stringify({
          format: LOCAL_FORMAT, previous: '', library: rollback.index,
        })));
        flushDirectory(checkpointDir);
      }
      atomicWrite(indexFile, Buffer.from(JSON.stringify({
        format: LOCAL_FORMAT, previous: backupName, library: candidate.index,
      })));
      committed = true;
      const mediaChanged = old.contents.size !== candidate.contents.size ||
        [...old.contents.keys()].some(key => !candidate.contents.has(key));
      active = candidate;
      previous = rollback;
      previousName = backupName;
      recoveryNeeded = false;
      warning = '';
      // Keep references and canonical base64 after committing, but release the decoded staging buffers.
      delete active.blobs;
      if (previous) delete previous.blobs;
      try {
        flushDirectory(dir);
      } catch {
        warning = 'Библиотека сохранена. Система не подтвердила запись каталога на диск.';
        return;
      }
      if (checkpoint || mediaChanged || reusePrevious) prune();
    } finally {
      if (!committed && checkpoint) {
        try { fs.rmSync(path.join(checkpointDir, backupName), { force: true }); } catch { /* Leave the prior current snapshot for recovery. */ }
      }
    }
  }

  return {
    get current() { return getCurrent().library; },
    peek() { return getCurrent().library; },
    get warning() { return warning; },
    get importWarnings() { return [...importWarnings]; },
    load() { return copyLibrary(getCurrent().library); },
    save(library, checkpoint = false) {
      getCurrent();
      requireValid(!recoveryNeeded, warning);
      try {
        commit(prepare(library), checkpoint);
      } catch (error) {
        warning = `Не удалось сохранить библиотеку. Можно экспортировать её в JSON. ${error.message}`;
        throw new Error(warning, { cause: error });
      }
    },
    inspect(raw) {
      importWarnings = [];
      requireValid(typeof raw === 'string' && Buffer.byteLength(raw, 'utf8') <= MAX_JSON, 'Слишком большой файл библиотеки.');
      let parsed;
      try {
        // A UTF-8 BOM is commonly added by Windows editors.
        parsed = JSON.parse(raw.startsWith('\ufeff') ? raw.slice(1) : raw);
      } catch {
        throw new Error('Некорректный JSON библиотеки.');
      }
      requireValid(parsed?.format === PORTABLE_FORMAT, 'Неизвестный формат библиотеки.');
      const notices = [];
      const library = normalizeLibrary(parsed.library, inlineMedia(), { portable: true, stock: original, notices });
      importWarnings = notices;
      return library;
    },
    exportJSON(library) {
      const source = library === undefined ? getCurrent().library : normalizeLibrary(library, inlineMedia());
      const { history, levelSend, ...portable } = source;
      return JSON.stringify({ format: PORTABLE_FORMAT, library: portable });
    },
    hasBackup() {
      getCurrent();
      return !!previous;
    },
    restore() {
      getCurrent();
      requireValid(previous, 'Доступная резервная копия отсутствует.');
      try {
        // Re-read and verify a recovery point before publishing it.
        const candidate = hydrate(readIndex(path.join(checkpointDir, previousName)));
        commit(candidate, !recoveryNeeded, recoveryNeeded);
        return copyLibrary(active.library);
      } catch (error) {
        warning = `Не удалось восстановить резервную копию. ${error.message}`;
        throw new Error(warning, { cause: error });
      }
    },
  };
}

module.exports = { createStore };
