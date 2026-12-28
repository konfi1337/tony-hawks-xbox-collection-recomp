package com.thxc.recomp;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// The native hosts read and write this root-level TOML key in their own settings files.
final class GameAutosaveSettings {
    private static final Pattern ENTRY = Pattern.compile("^([ \\t]*autosave[ \\t]*=[ \\t]*)(true|false)([ \\t]*(?:#[^\\r]*)?\\r?)$");
    private static final Pattern KEY = Pattern.compile("^[ \\t]*autosave[ \\t]*=[^\\n]*$");
    private static final Pattern TABLE = Pattern.compile("^[ \\t]*\\[[^\\n]*$");

    private GameAutosaveSettings() {}

    private static Path file(File directory, String game) throws IOException {
        if (directory == null) throw new IOException("External settings directory unavailable");
        String name = switch (game) {
            case "THUG2" -> "settings.toml";
            case "THUG" -> "thug-settings.toml";
            case "THPS4" -> "thps4-settings.toml";
            case "THAW" -> "thaw-settings.toml";
            case "THPS3" -> "thps3-settings.toml";
            default -> throw new IllegalArgumentException("Autosave unavailable for " + game);
        };
        return new File(directory, name).toPath();
    }

    private static String[] lines(Path path) throws IOException {
        if (Files.notExists(path)) return new String[]{""};
        String text = StandardCharsets.UTF_8.newDecoder()
                .decode(ByteBuffer.wrap(Files.readAllBytes(path))).toString();
        return text.split("\\n", -1);
    }

    static synchronized boolean read(File directory, String game) throws IOException {
        String[] lines = lines(file(directory, game));
        Boolean enabled = null;
        for (String line : lines) {
            if (TABLE.matcher(line).matches()) break;
            if (!KEY.matcher(line).matches()) continue;
            Matcher match = ENTRY.matcher(line);
            if (!match.matches() || enabled != null) throw new IOException("Invalid autosave setting");
            enabled = Boolean.parseBoolean(match.group(2));
        }
        return enabled != null && enabled;
    }

    static synchronized void write(File directory, String game, boolean enabled) throws IOException {
        update(file(directory, game), enabled, null);
    }

    static synchronized void saveThps3(File directory, String code, boolean enabled) throws IOException {
        if (!code.matches("THPS4-[A-Za-z0-9_+/=-]{1,400}")) throw new IOException("Invalid control code");
        update(file(directory, "THPS3"), enabled, code);
    }

    private static void update(Path path, boolean enabled, String code) throws IOException {
        String[] lines = lines(path);
        int found = -1;
        boolean controlsFound = false;
        String controls = "controls = \"" + code + "\"";

        for (int i = 0; i < lines.length; i++) {
            if (TABLE.matcher(lines[i]).matches()) break;
            if (code != null && lines[i].matches("[ \\t]*controls[ \\t]*=.*\\r?")) {
                if (controlsFound) throw new IOException("Duplicate controls setting");
                controlsFound = true;
                lines[i] = controls + (lines[i].endsWith("\r") ? "\r" : "");
            }
            if (!KEY.matcher(lines[i]).matches()) continue;
            Matcher match = ENTRY.matcher(lines[i]);
            if (!match.matches() || found >= 0) throw new IOException("Invalid autosave setting");
            lines[i] = match.group(1) + enabled + match.group(3);
            found = i;
        }
        String text = String.join("\n", lines);
        if (found < 0) text = "autosave = " + enabled + "\n" + text;
        if (code != null && !controlsFound) text = controls + "\n" + text;
        Path temporary = Files.createTempFile(path.getParent(), ".autosave-", ".tmp");
        try {
            Files.write(temporary, text.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
