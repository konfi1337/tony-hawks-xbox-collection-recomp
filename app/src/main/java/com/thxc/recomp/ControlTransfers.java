package com.thxc.recomp;

import android.content.Context;
import android.util.AtomicFile;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.regex.Pattern;

final class ControlTransfers {
    private static final Pattern CODE = Pattern.compile("THPS4-[A-Za-z0-9_+/=-]{1,400}");
    private static final Pattern SAVED = Pattern.compile("^\\s*controls\\s*=\\s*['\"](THPS4-[A-Za-z0-9_+/=-]{1,400})['\"]\\s*$");

    private ControlTransfers() {}

    static String settings(String game) {
        return switch (game) {
            case "THUG" -> "thug-settings.toml";
            case "THUG2" -> "settings.toml";
            case "THPS4" -> "thps4-settings.toml";
            case "THPS3" -> "thps3-settings.toml";
            case "THAW" -> "thaw-settings.toml";
            default -> throw new IllegalArgumentException("Unknown game");
        };
    }

    static AtomicFile pendingFile(Context context, String game) {
        return new AtomicFile(new File(context.getFilesDir(), "controls-transfer-" + settings(game)));
    }

    private static FileChannel lockFile(Context context) throws IOException {
        return FileChannel.open(new File(context.getFilesDir(), "controls-transfer.lock").toPath(),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    private static String savedCode(Context context, String game) throws IOException {
        File directory = context.getExternalFilesDir(null);
        if (directory == null) return "";
        var path = new File(directory, settings(game)).toPath();
        if (!Files.isRegularFile(path)) return "";
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            for (String line; (line = reader.readLine()) != null; ) {
                var match = SAVED.matcher(line);
                if (match.matches()) return match.group(1);
            }
        }
        return "";
    }

    private static String read(AtomicFile file) throws IOException {
        try {
            return new String(file.readFully(), StandardCharsets.US_ASCII);
        } catch (java.io.FileNotFoundException e) {
            return "";
        }
    }

    private static String withTheme(int theme, String code) {
        return theme + ":" + code;
    }

    static synchronized String queued(Context context, String game) {
        try (var channel = lockFile(context); var ignored = channel.lock()) {
            return read(pendingFile(context, game));
        } catch (IOException e) {
            return "";
        }
    }

    static synchronized String source(Context context, String game) {
        try (var channel = lockFile(context); var ignored = channel.lock()) {
            String pending = read(pendingFile(context, game));
            if (!pending.isEmpty()) return pending;
            int theme = GameTouchTheme.read(context, game);
            if (theme < 0 && game.equals("THUG2"))
                theme = LauncherActivity.readTouchTheme(context.getSharedPreferences("launcher", Context.MODE_PRIVATE));
            return withTheme(theme, savedCode(context, game));
        } catch (IOException e) {
            return "";
        }
    }

    static String copySource(Context context, String game) {
        String payload = source(context, game);
        return payload.endsWith(":") ? "" : payload;
    }

    static synchronized boolean queue(Context context, String game, String payload) {
        int colon = payload.indexOf(':');
        if (colon < 1 || colon > 2 || !payload.substring(0, colon).matches("-1|[0-7]")) return false;
        String code = payload.substring(colon + 1);
        if (!code.isEmpty() && !CODE.matcher(code).matches()) return false;
        AtomicFile file = pendingFile(context, game);
        try (var channel = lockFile(context); var ignored = channel.lock()) {
            FileOutputStream stream = file.startWrite();
            try {
                stream.write(payload.getBytes(StandardCharsets.US_ASCII));
                file.finishWrite(stream);
                return true;
            } catch (IOException e) {
                file.failWrite(stream);
                return false;
            }
        } catch (IOException e) {
            return false;
        }
    }

    static synchronized void complete(Context context, String game, String payload, String saved) {
        try (var channel = lockFile(context); var ignored = channel.lock()) {
            AtomicFile file = pendingFile(context, game);
            if (read(file).equals(payload) && savedCode(context, game).equals(saved)) file.delete();
        } catch (IOException ignored) {
            // Retry the pending transfer on the next launch.
        }
    }
}
