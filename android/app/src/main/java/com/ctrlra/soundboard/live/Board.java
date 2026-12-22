package com.ctrlra.soundboard.live;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** In-memory collection. Media arrays are immutable after publication to the mixer. */
final class Board {
    final ArrayList<Clip> clips = new ArrayList<>();
    final ArrayList<String> categories = new ArrayList<>();
    final SoundLibrary library=new SoundLibrary();
    boolean multi = true, normalize;
    float master = .7f;

    private static final String FORMAT = "soundboard-browser-1", INDEX = "ctrlra-index-1";
    private static final int WAV_MAX = 5325000, PNG_MAX = 1125000;
    private static final long MEDIA_LIMIT = Math.min(80L << 20,
            Math.max(48L << 20, Runtime.getRuntime().maxMemory() / 3));
    private static final Pattern KEY = Pattern.compile(
            "(Shift[+])?(Key[A-Z]|Digit[0-9]|Numpad([0-9]|Add|Subtract|Multiply|Divide|Decimal)|F([2-46-9]|10))");
    private static final Pattern STOCK = Pattern.compile("stock/[scn][0-9]{2}[.](wav|png)");
    private static final Pattern FILE = Pattern.compile("[0-9a-f-]{36}[.](wav|png)");
    // Arrays have identity equality. Snapshots share this weak cache without retaining deleted clips.
    private final Map<byte[],String> paths;
    Board() { this(new WeakHashMap<byte[],String>()); }
    private Board(Map<byte[],String> paths) { this.paths = paths; }

    Board snapshot() {
        Board b = new Board(paths);
        b.master = master;
        b.multi = multi;
        b.normalize = normalize;
        b.categories.addAll(categories);
        library.copyTo(b.library);
        for (Clip c : clips) b.clips.add(c.copy());
        return b;
    }

    private static File directory(Context ctx) { return new File(ctx.getFilesDir(), "board"); }

    static Board defaults(Context ctx) throws IOException {
        Board b = new Board();
        b.addBundled(ctx, false);
        b.library.defaults(b.clips);
        b.validate();
        return b;
    }
    private int catalogRevision;
    private void addBundled(Context ctx, boolean additionsOnly) throws IOException {
        Set<String> seen = new HashSet<>();
        for(Clip c: clips) seen.add(c.id);
        int startSize = clips.size();
        Board b = this;
        try (JsonReader r = new JsonReader(new InputStreamReader(
                ctx.getAssets().open("stock.json"), StandardCharsets.UTF_8))) {
            r.beginArray();
            while (r.hasNext()) {
                Clip c = new Clip();
                r.beginObject();
                while (r.hasNext()) {
                    switch (r.nextName()) {
                        case "id": c.id = r.nextString(); break;
                        case "name": c.name = r.nextString(); break;
                        case "section": c.section = r.nextString(); break;
                        default: r.skipValue();
                    }
                }
                r.endObject();
                if(additionsOnly && (!c.id.matches("s(3[7-9]|4[0-8])|n(0[1-9]|1[01])") || seen.contains(c.id))) continue;
                if(b.clips.size()>=500) break;
                b.bundled(ctx,c,"stock/" + c.id + ".wav");
                c.image = c.defaultImage = b.media(ctx, "stock/" + c.id + ".png", false);
                b.clips.add(c);
            }
            r.endArray();
        }
        if(additionsOnly) {
            try { validate(); }
            catch(IOException tooLarge) { clips.subList(startSize,clips.size()).clear(); }
        }
    }

    static synchronized Board load(Context ctx) throws IOException {
        File index = new File(directory(ctx), "index.json");
        if (!index.exists()) return defaults(ctx);
        try (InputStream in = new FileInputStream(index)) {
            return read(ctx, in, true);
        }
    }

    static Board readBackup(Context ctx, InputStream in) throws IOException {
        return read(ctx, in, false);
    }

    // Android's JsonReader materializes each string. Bound even an unterminated token
    // before it can exhaust the heap, independently of the decoded media budget.
    private static final class LimitedReader extends FilterReader {
        long left = 150L << 20;
        int token = 16384;
        LimitedReader(InputStream in) {
            super(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        @Override public int read(char[] chars, int off, int len) throws IOException {
            int n = super.read(chars, off, len);
            if (n > 0) require((left -= n) >= 0 && (token -= n) >= 0, "Слишком большой файл библиотеки");
            return n;
        }
    }

    private static Board read(Context ctx, InputStream in, boolean local) throws IOException {
        if (in == null) throw new IOException("Не удалось открыть библиотеку");
        Board b = new Board();
        LimitedReader input = new LimitedReader(in);
        JsonReader r = new JsonReader(input);
        boolean format = false, library = false;
        try {
            r.beginObject();
            while (r.hasNext()) {
                switch (r.nextName()) {
                    case "format":
                        require(!format && (local ? INDEX : FORMAT).equals(r.nextString()), "Неизвестный формат библиотеки");
                        format = true;
                        break;
                    case "library":
                        require(!library, "Повтор раздела библиотеки");
                        library = true;
                        b.readLibrary(ctx, r, input, local);
                        break;
                    default: r.skipValue();
                }
            }
            r.endObject();
            require(format && library && r.peek() == JsonToken.END_DOCUMENT, "Некорректная библиотека");
            b.validate();
            if(!local && b.catalogRevision<9 && b.clips.stream().anyMatch(c->c.id.matches("[sc][0-9]{2}")))
                b.addBundled(ctx,true);
            if(b.library.slots.isEmpty())b.library.defaults(b.clips);
            return b;
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new IOException("Некорректные данные библиотеки", e);
        }
    }

    private void readLibrary(Context ctx, JsonReader r, LimitedReader input, boolean local) throws IOException {
        Set<String> seen = new HashSet<>();
        long size = 0;
        r.beginObject();
        while (r.hasNext()) {
            String name = r.nextName();
            require(name.length() <= 64 && seen.size() < 64 && seen.add(name), "Некорректные поля библиотеки");
            input.token = 32768;
            switch (name) {
                case "catalogRevision": catalogRevision=r.nextInt(); break;
                case "multi": multi = r.nextBoolean(); break;
                case "normalize": normalize = r.nextBoolean(); break;
                case "localVolume": master = number(r, 0, 1); break;
                case "history":
                    if(local)readIds(r,input,library.history,SoundLibrary.MAX_HISTORY);
                    else r.skipValue();
                    break;
                case "quickSlots":
                    readIds(r,input,library.slots,SoundLibrary.CAPACITY);
                    break;
                case "soundSets":
                    r.beginArray();
                    while(r.hasNext()){
                        require(library.sets.size()<SoundLibrary.MAX_SETS,"Слишком много наборов");
                        input.token=16384;
                        SoundLibrary.SoundSet set=new SoundLibrary.SoundSet("");
                        r.beginObject();
                        Set<String> fields=new HashSet<>();
                        while(r.hasNext()){
                            String key=r.nextName();
                            require(fields.size()<16&&fields.add(key),"Неверное поле набора");
                            if("name".equals(key))set.name=string(r,40);
                            else if("ids".equals(key))readIds(r,input,set.ids,500);
                            else r.skipValue();
                        }
                        r.endObject();
                        require(fields.contains("ids"),"Нет списка звуков набора");
                        library.sets.add(set);
                    }
                    r.endArray();
                    break;
                case "categories":
                    r.beginArray();
                    while (r.hasNext()) {
                        require(categories.size() < 50, "Можно создать до 50 категорий");
                        categories.add(string(r, 40));
                    }
                    r.endArray();
                    break;
                case "clips":
                    r.beginArray();
                    while (r.hasNext()) {
                        require(clips.size() < 500, "В библиотеке больше 500 звуков");
                        Clip c = readClip(ctx, r, input, local);
                        size += bytes(c);
                        require(size <= MEDIA_LIMIT, "Недостаточно памяти для такой библиотеки");
                        clips.add(c);
                    }
                    r.endArray();
                    break;
                default: r.skipValue();
            }
        }
        r.endObject();
        require(seen.contains("clips") && seen.contains("localVolume"), "Неполная библиотека");
    }

    private static void readIds(JsonReader r,LimitedReader input,List<String> ids,int limit) throws IOException {
        r.beginArray();
        while(r.hasNext()){
            require(ids.size()<limit,"Слишком много записей");
            input.token=16384;
            ids.add(string(r,120));
        }
        r.endArray();
    }

    private Clip readClip(Context ctx, JsonReader r, LimitedReader input, boolean local) throws IOException {
        Clip c = new Clip();
        Set<String> fields = new HashSet<>();
        r.beginObject();
        while (r.hasNext()) {
            String field = r.nextName();
            require(field.length() <= 64 && fields.size() < 64 && fields.add(field), "Некорректные поля звука");
            input.token = 16384;
            switch (field) {
                case "id": c.id = string(r, 120); break;
                case "name": c.name = string(r, 80); break;
                case "section": c.section = string(r, 16); break;
                case "category": c.category = string(r, 40); break;
                case "hotkey": c.hotkey = string(r, 32); break;
                case "labelColor": c.color=r.nextInt(); break;
                case "pinned": c.pinned = r.nextBoolean(); break;
                case "favorite": c.favorite = r.nextBoolean(); break;
                case "loop": c.loop = r.nextBoolean(); break;
                case "count":
                    require(r.peek() == JsonToken.NUMBER, "Некорректный счётчик");
                    c.count = r.nextInt();
                    break;
                case "volume": c.volume = number(r, 0, 1); break;
                case "speed": c.speed = number(r, .5, 2); break;
                case "audio": case "image": case "defaultImage":
                    boolean audio = field.equals("audio");
                    int max = local ? 64 : audio ? 7100000 : 1500000;
                    input.token = max + 4096;
                    String value = string(r, max);
                    input.token = 16384;
                    if(local&&audio&&STOCK.matcher(value).matches()&&value.endsWith(".wav")){
                        bundled(ctx,c,value);
                        break;
                    }
                    byte[] data = local ? media(ctx, value, audio) : decode(value, audio);
                    if (audio) c.wav = data;
                    else if (field.equals("image")) c.image = data;
                    else c.defaultImage = data;
                    break;
                default: r.skipValue();
            }
        }
        r.endObject();
        require(fields.containsAll(Arrays.asList("id","name","section","favorite","count",
                "audio","image","defaultImage")), "Неполная карточка звука");
        if ("classic".equals(c.section)) c.section = "server";
        if (Arrays.equals(c.image, c.defaultImage)) c.defaultImage = c.image;
        if (!local && c.id.matches("s(0[1-9]|[1-3][0-9]|4[0-8])|c0[1-6]|n(0[1-9]|1[01])")) {
            // Old Windows backups left the classic clips' audio empty.
            String base = "stock/" + c.id;
            byte[] stock = media(ctx, base + ".wav", true);
            if ((c.wav == null && c.id.startsWith("c")) || Arrays.equals(c.wav, stock)) bundled(ctx,c,base+".wav");
            byte[] icon = media(ctx, base + ".png", false);
            if (Arrays.equals(c.image, icon)) c.image = icon;
            if (Arrays.equals(c.defaultImage, icon)) c.defaultImage = icon;
        }
        return c;
    }

    private static float number(JsonReader r, double min, double max) throws IOException {
        require(r.peek() == JsonToken.NUMBER, "Ожидается число");
        double value = r.nextDouble();
        require(value >= min && value <= max, "Проверьте громкость и скорость");
        return (float) value;
    }

    private static String string(JsonReader r, int max) throws IOException {
        require(r.peek() == JsonToken.STRING, "Ожидается строка");
        String s = r.nextString();
        require(s.length() <= max, "Слишком длинное поле библиотеки");
        return s;
    }

    private static int length(byte[] a) { return a == null ? 0 : a.length; }
    private static int bytes(Clip c) { return c.audioSize() + length(c.image) + length(c.defaultImage); }
    private static void require(boolean valid, String message) throws IOException {
        if (!valid) throw new IOException(message);
    }

    void validate() throws IOException {
        require(clips.size() <= 500 && categories.size() <= 50 && master >= 0 && master <= 1,
                "Проверьте размер библиотеки и громкость");
        Set<String> groups = new HashSet<>(), ids = new HashSet<>(), keys = new HashSet<>();
        for (String s : categories) {
            require(!s.isEmpty() && s.trim().equals(s) && s.length() <= 40 &&
                    groups.add(s.toLowerCase(Locale.ROOT)), "Некорректная категория");
        }
        long size = 0;
        for (Clip c : clips) {
            require(!c.id.isEmpty() && c.id.length() <= 120 && ids.add(c.id) &&
                    !c.name.trim().isEmpty() && c.name.length() <= 80 && c.count >= 0 &&
                    ("server".equals(c.section) || "custom".equals(c.section)) &&
                    (c.category.isEmpty() || categories.contains(c.category)), "Некорректная карточка звука");
            require(c.color>=0&&c.color<SoundLibrary.colors.length,"Неверный цвет метки");
            require(c.volume >= 0 && c.volume <= 1 && c.speed >= .5f && c.speed <= 2 &&
                    (c.hotkey.isEmpty() || (KEY.matcher(c.hotkey).matches() && keys.add(c.hotkey))),
                    "Проверьте громкость, скорость и горячие клавиши");
            require(c.audioSize() >= 48 && c.audioSize() <= WAV_MAX &&
                    length(c.image) <= PNG_MAX && length(c.defaultImage) <= PNG_MAX,
                    "Проверьте запись или обложку «" + c.name + "»");
            size += bytes(c);
            require(size <= MEDIA_LIMIT, "Недостаточно памяти для такой библиотеки");
        }
        require(library.valid(ids),"Проверьте названия наборов и ссылки на звуки");
    }

    private void bundled(Context ctx, Clip c, String path) throws IOException {
        require(STOCK.matcher(path).matches()&&path.endsWith(".wav"),"Некорректный ресурс");
        try (android.content.res.AssetFileDescriptor asset=ctx.getAssets().openFd(path);
             FileInputStream stream=new FileInputStream(asset.getFileDescriptor())) {
            long length=asset.getLength();
            require(length>=48&&length<=WAV_MAX&&length%4==0,"Размер WAV");
            ByteBuffer pcm=stream.getChannel().map(java.nio.channels.FileChannel.MapMode.READ_ONLY,
                    asset.getStartOffset(),length).order(ByteOrder.LITTLE_ENDIAN);
            require(pcm.getInt(0)==0x46464952&&pcm.getInt(8)==0x45564157&&pcm.getInt(12)==0x20746d66
                    &&pcm.getShort(20)==1&&pcm.getShort(22)==2&&pcm.getInt(24)==44100&&pcm.getShort(34)==16
                    &&pcm.getInt(36)==0x61746164&&pcm.getInt(40)==length-44,"Заголовок WAV");
            c.mapped=pcm;c.asset=path;c.wav=null;
        }catch(IOException|UnsupportedOperationException ex){
            // A custom packager may compress assets or add RIFF metadata.
            c.mapped=null;c.asset=null;c.wav=media(ctx,path,true);
        }
    }

    private byte[] media(Context ctx, String path, boolean audio) throws IOException {
        if (path.isEmpty()) return null;
        boolean stock = STOCK.matcher(path).matches();
        require((stock || FILE.matcher(path).matches()) && path.endsWith(audio ? ".wav" : ".png"),
                "Некорректный путь к файлу");
        File file = new File(directory(ctx), path);
        try (InputStream in = stock ? ctx.getAssets().open(path) : new FileInputStream(file)) {
            long length = stock ? in.available() : file.length();
            require(length > 0 && length <= (audio ? WAV_MAX : PNG_MAX), "Некорректный размер файла");
            byte[] data = new byte[(int) length];
            new DataInputStream(in).readFully(data);
            require(in.read() == -1, "Некорректный файл");
            if (audio) data = wave(data);
            else if (!stock) checkImage(data);
            paths.put(data, path);
            return data;
        }
    }

    private static byte[] decode(String s, boolean audio) throws IOException {
        if (s.isEmpty()) return null;
        require(s.length() % 4 == 0, "Повреждён файл в библиотеке");
        byte[] data = Base64.getDecoder().decode(s);
        if (audio) return wave(data);
        checkImage(data);
        return data;
    }

    private static void checkImage(byte[] data) throws IOException {
        String error = "Требуется обложка PNG до 1024 × 1024";
        require(data.length >= 24 && ByteBuffer.wrap(data).getLong() == 0x89504e470d0a1a0aL, error);
        BitmapFactory.Options info = new BitmapFactory.Options();
        info.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, info);
        require(info.outWidth > 0 && info.outWidth <= 1024 && info.outHeight > 0 && info.outHeight <= 1024, error);
        Bitmap image = BitmapFactory.decodeByteArray(data, 0, data.length);
        require(image != null, error);
        image.recycle();
    }

    // Windows stock files carry a LIST chunk. Preserve the PCM samples, stripping
    // metadata so every clip has the fixed 44-byte header used by the mixer.
    private static byte[] wave(byte[] data) throws IOException {
        String error = "Требуется WAV PCM 16 бит, 44 100 Гц, стерео";
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        require(data.length >= 48 && b.getInt(0) == 0x46464952 && b.getInt(4) == data.length - 8
                && b.getInt(8) == 0x45564157, error);
        int fmt = 0, pcm = 0, length = 0;
        for (int p = 12; p < data.length;) {
            require(p + 8 <= data.length, error);
            int tag = b.getInt(p), n = b.getInt(p + 4);
            p += 8;
            require(n >= 0 && n <= data.length - p, error);
            if (tag == 0x20746d66) {
                require(fmt == 0 && n >= 16 && b.getShort(p) == 1 && b.getShort(p+2) == 2 &&
                        b.getInt(p+4) == 44100 && b.getInt(p+8) == 176400 &&
                        b.getShort(p+12) == 4 && b.getShort(p+14) == 16, error);
                fmt = p;
            } else if (tag == 0x61746164) {
                require(pcm == 0 && n > 0 && n % 4 == 0, error);
                pcm = p;
                length = n;
            }
            p += n + (n & 1);
        }
        require(fmt != 0 && pcm != 0, error);
        if (fmt == 20 && pcm == 44 && data.length == length + 44) return data;
        ByteBuffer out = ByteBuffer.allocate(44 + length).order(ByteOrder.LITTLE_ENDIAN);
        out.put(data, 0, 4).putInt(length + 36).put(data, 8, 4);
        out.putInt(0x20746d66).putInt(16).put(data, fmt, 16);
        out.putInt(0x61746164).putInt(length).put(data, pcm, length);
        return out.array();
    }

    void writeBackup(OutputStream out) throws IOException {
        validate();
        write(out, null, null);
    }

    // Write new media first. One atomic rename publishes the entire revision.
    // Only then can files no longer referenced by the previous index be deleted.
    void save(Context ctx) throws IOException {
        synchronized (Board.class) {
            validate();
            File dir = directory(ctx);
            require(dir.isDirectory() || dir.mkdirs(), "Не удалось создать папку библиотеки");
            Set<String> live = new HashSet<>();
            File tmp = new File(dir, "index.tmp");
            try (FileOutputStream stream = new FileOutputStream(tmp)) {
                write(stream, dir, live);
                stream.getFD().sync();
            }
            require(tmp.renameTo(new File(dir, "index.json")), "Не удалось обновить библиотеку");
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) {
                if (FILE.matcher(f.getName()).matches() && !live.contains(f.getName())) f.delete();
            }
        }
    }

    private String store(byte[] data, boolean audio, File dir, Set<String> live) throws IOException {
        if (length(data) == 0) return "";
        if (dir == null) return Base64.getEncoder().encodeToString(data);
        String path = paths.get(data);
        if (path != null && path.startsWith("stock/")) return path;
        if (path == null || !new File(dir, path).isFile()) {
            path = UUID.randomUUID().toString() + (audio ? ".wav" : ".png");
            try (FileOutputStream file = new FileOutputStream(new File(dir, path))) {
                file.write(data);
                file.getFD().sync();
            }
            paths.put(data, path);
        }
        live.add(path);
        return path;
    }

    private void write(OutputStream stream, File dir, Set<String> live) throws IOException {
        if (stream == null) throw new IOException("Не удалось открыть файл для записи");
        JsonWriter w = new JsonWriter(new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8)));
        w.beginObject().name("format").value(dir == null ? FORMAT : INDEX);
        w.name("library").beginObject();
        w.name("catalogRevision").value(9);
        w.name("local").value(-1).name("remote").value(-2).name("remoteVolume").value(.7);
        w.name("localVolume").value(Float.valueOf(master)).name("multi").value(multi).name("normalize").value(normalize);
        if(dir!=null){
            w.name("history").beginArray();
            for(String id:library.history)w.value(id);
            w.endArray();
        }
        w.name("quickSlots").beginArray();
        for(String id:library.slots)w.value(id);
        w.endArray();
        w.name("soundSets").beginArray();
        for(SoundLibrary.SoundSet set:library.sets){
            w.beginObject().name("name").value(set.name).name("ids").beginArray();
            for(String id:set.ids)w.value(id);
            w.endArray().endObject();
        }
        w.endArray();
        w.name("categories").beginArray();
        for (String name : categories) w.value(name);
        w.endArray().name("clips").beginArray();
        for (Clip c : clips) {
            w.beginObject().name("id").value(c.id).name("name").value(c.name);
            w.name("section").value(c.section).name("category").value(c.category);
            w.name("hotkey").value(c.hotkey).name("favorite").value(c.favorite);
            w.name("pinned").value(c.pinned).name("labelColor").value(c.color);
            w.name("loop").value(c.loop).name("count").value(c.count);
            w.name("volume").value(Float.valueOf(c.volume)).name("speed").value(Float.valueOf(c.speed));
            w.name("audio").value(c.mapped!=null&&dir!=null?c.asset:store(c.exportWav(), true, dir, live));
            w.name("image").value(store(c.image, false, dir, live));
            w.name("defaultImage").value(store(c.defaultImage, false, dir, live));
            w.endObject();
        }
        w.endArray().endObject().endObject();
        w.flush();
    }
}
