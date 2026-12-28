package com.thxc.recomp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Locale;
import java.util.zip.ZipInputStream;

final class ModArchive {
    private static final long FILE_LIMIT = 96L << 20;
    private static final long ARCHIVE_LIMIT = 384L << 20;
    private static final int ENTRY_LIMIT = 8192;

    static final class BadLayout extends IOException {}
    static final class TooLarge extends IOException {}

    private ModArchive() {}

    static String install(InputStream input, Path mods, String archiveName) throws IOException {
        Files.createDirectories(mods);
        Path staging = Files.createTempDirectory(mods.getParent(), ".mod-import-");
        try {
            extract(input, staging);
            String base = archiveName.replaceFirst("(?i)\\.zip$", "")
                    .replaceAll("[^\\p{L}\\p{N} _-]", " ").trim();
            if (base.isEmpty()) base = "Mod";
            if (base.length() > 56) base = base.substring(0, 56).trim();
            Path target = mods.resolve(base);
            for (int suffix = 2; Files.exists(target); ++suffix)
                target = mods.resolve(base + " " + suffix);
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            return target.getFileName().toString();
        } finally {
            if (Files.exists(staging)) {
                try (var paths = Files.walk(staging)) {
                    for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator)
                        Files.deleteIfExists(path);
                }
            }
        }
    }

    private static void extract(InputStream input, Path staging) throws IOException {
        long total = 0;
        int entries = 0;
        int extracted = 0;
        String packRoot = null;
        byte[] buffer = new byte[32768];
        try (ZipInputStream zip = new ZipInputStream(input)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++entries > ENTRY_LIMIT || entry.getSize() > FILE_LIMIT) throw new TooLarge();
                String raw = entry.getName().replace('\\', '/');
                while (raw.startsWith("./")) raw = raw.substring(2);
                if (raw.isEmpty() && entry.isDirectory()) continue;
                if (raw.startsWith("/") || raw.indexOf(':') >= 0 || raw.indexOf(0) >= 0) throw new BadLayout();
                String[] parts = raw.split("/");
                for (String part : parts) {
                    if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new BadLayout();
                }

                Path path = null;
                if (!entry.isDirectory()) {
                    int root = parts.length >= 2 && isContent(parts[0]) ? 0 :
                            parts.length >= 3 && isContent(parts[1]) ? 1 : -1;
                    if (root >= 0 && !parts[0].equalsIgnoreCase("__MACOSX")) {
                        String folder = parts[root];
                        if (folder.equalsIgnoreCase("Textures")) {
                            String name = parts[parts.length - 1].toLowerCase(Locale.ROOT);
                            if (parts.length == root + 2 && name.matches("[0-9a-f]{16}\\.png"))
                                path = staging.resolve("Textures").resolve(name);
                        } else if (parts.length != root + 3 || !parts[root + 1].equalsIgnoreCase("pre") ||
                                !parts[root + 2].equalsIgnoreCase("qb.prx")) {
                            path = staging.resolve("data");
                            for (int i = root + 1; i < parts.length; ++i) path = path.resolve(parts[i]);
                        }
                        if (path != null) {
                            String prefix = root == 1 ? parts[0] : "";
                            if (packRoot != null && !packRoot.equals(prefix)) throw new BadLayout();
                            packRoot = prefix;
                            if (!path.normalize().startsWith(staging) || Files.exists(path)) throw new BadLayout();
                            Files.createDirectories(path.getParent());
                        }
                    }
                }

                long size = 0;
                try (OutputStream out = path == null ? null : Files.newOutputStream(path)) {
                    for (int n = zip.read(buffer); n != -1; n = zip.read(buffer)) {
                        size += n;
                        total += n;
                        if (size > FILE_LIMIT || total > ARCHIVE_LIMIT) throw new TooLarge();
                        if (out != null) out.write(buffer, 0, n);
                    }
                }
                if (path != null && size > 0) ++extracted;
                else if (path != null) Files.delete(path);
            }
        }
        if (extracted == 0) throw new BadLayout();
    }

    private static boolean isContent(String name) {
        return name.equalsIgnoreCase("data") || name.equalsIgnoreCase("Textures");
    }
}
