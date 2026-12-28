package com.thxc.recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

final class SettingsImport {
    static { System.loadLibrary("thug2_disc"); }
    private static native boolean validToml(byte[] data);
    private static final int LIMIT = 1 << 20;
    private static final String[] GAMES = {"THUG2", "THUG", "THPS3", "THPS4", "THAW"};
    private static final String LAUNCHER = "launcher.json", UI = "THPS3/ui.json";
    private static final String[] GLOBAL = {"language", "selectedGame", "inputMode", "preset",
            "motionSpeed", "renderScale", "theme", "thugTheme", "thps3Theme", "thps4Theme", "thawTheme"};
    private static final String SCOPE = "scope.txt";
    private final Map<String,byte[]> files = new LinkedHashMap<>();
    private final Map<String,Object> preferences = new HashMap<>();
    private final Map<String,String> profiles = new HashMap<>();
    private Integer meter;

    private static String toml(String game) { return game + "/" + ControlTransfers.settings(game); }
    private static String controls(String game) { return game + "/controls.thxc"; }

    private static void require(boolean condition) throws IOException {
        if (!condition) throw new IOException("Invalid THXC settings archive");
    }

    private static byte[] limited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = in.read(buffer)) != -1;) {
            require(n <= limit - out.size());
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static JSONObject json(byte[] data) throws IOException {
        try {
            String input = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            JSONTokener parser = new JSONTokener(input);
            Object result = parser.nextValue();
            require(result instanceof JSONObject && parser.nextClean() == 0);
            return (JSONObject)result;
        } catch (JSONException | StackOverflowError e) { throw new IOException("Invalid settings JSON", e); }
    }

    private static AtomicFile backup(Context c) {
        return new AtomicFile(new File(c.getFilesDir(), "settings-before-import.zip"));
    }

    static boolean hasBackup(Context c) { return backup(c).getBaseFile().isFile(); }

    static SettingsImport read(Context c, InputStream input) throws IOException {
        require(input != null);
        Set<String> allowed = new HashSet<>(Arrays.asList(LAUNCHER, UI));
        for (String game : GAMES) {
            allowed.add(toml(game));
            allowed.add(controls(game));
        }
        SettingsImport result = new SettingsImport();
        Path temp = Files.createTempFile(c.getCacheDir().toPath(), "settings-", ".zip");
        try {
            Files.write(temp, limited(input, 8 * LIMIT));
            try (ZipFile zip = new ZipFile(temp.toFile())) {
                require(zip.size() <= allowed.size());
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    require(allowed.remove(name) && entry.getSize() >= 0 && entry.getSize() <= LIMIT);
                    try (InputStream stream = zip.getInputStream(entry)) {
                        byte[] bytes = limited(stream, LIMIT);
                        CRC32 crc = new CRC32();
                        crc.update(bytes);
                        require(entry.getSize() == bytes.length && entry.getCrc() == crc.getValue());
                        result.files.put(name, bytes);
                    }
                }
            }
        } finally { Files.deleteIfExists(temp); }
        require(result.files.containsKey(LAUNCHER) && result.files.containsKey(UI));
        result.parsePreferences();
        for (String game : GAMES) {
            require(result.files.containsKey(controls(game)));
            var profile = LayoutFile.read(new ByteArrayInputStream(result.files.get(controls(game))));
            require(profile.game().equals(game));
            result.profiles.put(game, profile.payload());
            byte[] data = result.files.get(toml(game));
            if (data != null) require(validToml(data));
        }
        return result;
    }

    private static Set<String> keys(Set<String> scope) {
        Set<String> keys = new HashSet<>();
        if (scope.contains("launcher")) Collections.addAll(keys, GLOBAL);
        for (String game : GAMES) if (scope.contains(game)) {
            keys.add("modsMode." + game);
            if (game.equals("THUG2")) keys.add("touchTheme");
        }
        return keys;
    }

    private void parsePreferences() throws IOException {
        JSONObject prefs = json(files.get(LAUNCHER));
        Set<String> all = new HashSet<>(Arrays.asList(GAMES));
        all.add("launcher");
        for (String key : keys(all)) {
            if (!prefs.has(key)) continue;
            Object value = prefs.opt(key);
            if (key.equals("language") || key.equals("selectedGame") || key.endsWith("Theme") && !key.equals("touchTheme")
                    || key.equals("theme")) {
                require(value instanceof String && ((String)value).length() < 128);
            } else require(value instanceof Integer);
            preferences.put(key, value);
        }
        // Older launchers used one shared mod switch.
        if (prefs.opt("modsMode") instanceof Integer legacy)
            for (String game : GAMES) if (!game.equals("THUG")) preferences.putIfAbsent("modsMode." + game, legacy);
        JSONObject ui = json(files.get(UI));
        if (ui.has("meter")) {
            require(ui.opt("meter") instanceof Integer);
            meter = (Integer)ui.opt("meter");
        }
    }

    private static void write(AtomicFile file, byte[] bytes) throws IOException {
        if (bytes == null) {
            file.delete();
            require(!file.getBaseFile().exists());
            return;
        }
        FileOutputStream out = file.startWrite();
        try {
            out.write(bytes);
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
        require(Arrays.equals(bytes, file.readFully()));
    }

    private static Map<String,AtomicFile> targets(Context c, Set<String> scope) throws IOException {
        Map<String,AtomicFile> targets = new LinkedHashMap<>();
        for (String game : GAMES) if (scope.contains(game)) {
            targets.put(toml(game), new AtomicFile(SettingsFiles.settings(c, game).toFile()));
            targets.put(controls(game), ControlTransfers.pendingFile(c, game));
            targets.put(game + "/theme", GameTouchTheme.storage(c, game));
            targets.put(game + "/undo", SettingsFiles.undo(c, game));
        }
        return targets;
    }

    private static SettingsImport snapshot(Context c, Set<String> scope) throws IOException {
        SettingsImport state = new SettingsImport();
        state.files.put(SCOPE, String.join(",", scope).getBytes(StandardCharsets.US_ASCII));
        for (String name : new String[]{LAUNCHER, UI}) {
            String store = name.equals(UI) ? "thps3-ui" : "launcher";
            state.files.put(name, new JSONObject(c.getSharedPreferences(store, 0).getAll())
                    .toString().getBytes(StandardCharsets.UTF_8));
        }
        state.parsePreferences();
        for (var entry : targets(c, scope).entrySet()) {
            AtomicFile file = entry.getValue();
            if (file.getBaseFile().exists()) {
                try (var stream = file.openRead()) { state.files.put(entry.getKey(), limited(stream, LIMIT)); }
            }
        }
        return state;
    }

    private byte[] serialize() throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(data)) {
            for (var entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return data.toByteArray();
    }

    private void install(Context c, Set<String> scope) throws IOException {
        for (var entry : targets(c, scope).entrySet()) write(entry.getValue(), files.get(entry.getKey()));
        if (scope.contains("THPS3")) {
            var editor = c.getSharedPreferences("thps3-ui", 0).edit();
            if (meter == null) editor.remove("meter"); else editor.putInt("meter", meter);
            require(editor.commit());
        }
        SharedPreferences.Editor editor = c.getSharedPreferences("launcher", 0).edit();
        for (String key : keys(scope)) {
            Object value = preferences.get(key);
            if (value instanceof Integer n) editor.putInt(key, n);
            else if (value instanceof String text) editor.putString(key, text);
            else editor.remove(key);
        }
        require(editor.commit());
    }

    static synchronized void restore(Context c) throws IOException {
        SettingsImport state = new SettingsImport();
        try (ZipInputStream zip = new ZipInputStream(backup(c).openRead())) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;)
                state.files.put(e.getName(), limited(zip, LIMIT));
        }
        require(state.files.containsKey(SCOPE) && state.files.containsKey(LAUNCHER) && state.files.containsKey(UI));
        state.parsePreferences();
        Set<String> scope = new HashSet<>(Arrays.asList(new String(state.files.get(SCOPE),
                StandardCharsets.US_ASCII).split(",")));
        state.install(c, scope);
        backup(c).delete();
    }

    void apply(Context c, Set<String> scope) throws IOException {
        require(!scope.isEmpty());
        SettingsImport next = new SettingsImport();
        next.preferences.putAll(preferences);
        next.meter = meter;
        for (String game : GAMES) if (scope.contains(game)) {
            String payload = profiles.get(game);
            next.files.put(toml(game), files.get(toml(game)));
            next.files.put(controls(game), payload.getBytes(StandardCharsets.US_ASCII));
            int theme = Integer.parseInt(payload.substring(0, payload.indexOf(':')));
            if (theme >= 0) next.files.put(game + "/theme", new byte[]{(byte)theme});
            if (game.equals("THUG2")) next.preferences.put("touchTheme", theme);
        }
        synchronized (SettingsImport.class) {
            SettingsImport before = snapshot(c, scope);
            write(backup(c), before.serialize());
            try { next.install(c, scope); }
            catch (IOException | RuntimeException e) {
                before.install(c, scope);
                throw e;
            }
        }
    }
}
