package com.thxc.recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;
import org.json.JSONObject;

final class SettingsFiles {
    static Path settings(Context context, String game) throws IOException {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) throw new IOException("Settings unavailable");
        return dir.toPath().resolve(ControlTransfers.settings(game));
    }

    static AtomicFile undo(Context context, String game) {
        return new AtomicFile(new File(context.getFilesDir(), "previous-layout-" + game));
    }

    static boolean hasUndo(Context context, String game) {
        return undo(context, game).getBaseFile().isFile();
    }

    static LayoutFile.Profile previous(Context context, String game) throws IOException {
        try (InputStream input = undo(context, game).openRead()) {
            return LayoutFile.read(input);
        }
    }

    static void apply(Context context, String game, String payload) throws IOException {
        String validated = LayoutFile.checked(payload);
        byte[] before = LayoutFile.encode(game, ControlTransfers.source(context, game));
        AtomicFile file = undo(context, game);
        FileOutputStream out = file.startWrite();
        try {
            out.write(before);
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
        if (!ControlTransfers.queue(context, game, validated)) throw new IOException("Transfer failed");
    }

    private static void entry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static byte[] preferences(Context context, String name) {
        SharedPreferences prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE);
        return new JSONObject(prefs.getAll()).toString().getBytes(StandardCharsets.UTF_8);
    }

    static void export(Context context, OutputStream output, String[] games) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            entry(zip, "launcher.json", preferences(context, "launcher"));
            entry(zip, "THPS3/ui.json", preferences(context, "thps3-ui"));
            for (String game : games) {
                Path toml = settings(context, game);
                if (Files.isRegularFile(toml, LinkOption.NOFOLLOW_LINKS))
                    entry(zip, game + "/" + toml.getFileName(), Files.readAllBytes(toml));
                entry(zip, game + "/controls.thxc", LayoutFile.encode(game, ControlTransfers.source(context, game)));
            }
        }
    }

    static void reset(Context context, String game) throws IOException {
        // Only game-specific settings. Never recurse into the game or HDD directories.
        Files.deleteIfExists(settings(context, game));
        ControlTransfers.pendingFile(context, game).delete();
        GameTouchTheme.storage(context, game).delete();
        undo(context, game).delete();
        if (game.equals("THPS3") && !context.getSharedPreferences("thps3-ui", 0).edit().remove("meter").commit())
            throw new IOException("Meter reset failed");
        var prefs = context.getSharedPreferences("launcher", 0).edit();
        prefs.putInt("modsMode." + game, -1);
        if (game.equals("THUG2")) prefs.remove(LauncherActivity.PREF_TOUCH_THEME);
        if (!prefs.commit()) throw new IOException("Reset failed");
    }
}
