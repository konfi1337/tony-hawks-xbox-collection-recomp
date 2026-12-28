package com.thxc.recomp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Per-title Xbox save archives. Each top-level save directory is installed as one unit. */
final class SaveArchive {
    private static final long FILE_LIMIT = 64L << 20;
    private static final long TOTAL_LIMIT = 512L << 20;
    private static final int ENTRY_LIMIT = 16384;
    private static final String MANIFEST = "thxc-save-v1.txt";
    private static final String MARKER = "slot-marker.txt";
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;

    static String titleId(String game) throws IOException {
        return switch (game) {
            case "THUG2" -> "4156003C";
            case "THUG" -> "4156002D";
            case "THPS3" -> "41560004";
            case "THPS4" -> "41560017";
            case "THAW" -> "41560049";
            default -> throw new IOException("Unknown game");
        };
    }

    private SaveArchive() {}

    private static void directory(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) throw new IOException("Symbolic link");
        if (Files.exists(path, NOFOLLOW)) {
            if (!Files.isDirectory(path, NOFOLLOW)) throw new IOException("Expected directory");
        } else {
            Path parent = path.getParent();
            if (parent != null) directory(parent);
            Files.createDirectory(path);
        }
    }

    private static long copy(InputStream in, OutputStream out, long limit, CRC32 crc) throws IOException {
        byte[] buffer = new byte[32768];
        long count = 0;
        for (int n; (n = in.read(buffer)) != -1;) {
            count += n;
            if (count > limit) throw new IOException("Archive exceeds size limit");
            out.write(buffer, 0, n);
            if (crc != null) crc.update(buffer, 0, n);
        }
        return count;
    }

    static int exportSaves(Path hdd, Path marker, String game, OutputStream output) throws IOException {
        return exportSaves(hdd, marker, game, output, null);
    }

    static int exportSaves(Path hdd, Path marker, String game, OutputStream output, String selected) throws IOException {
        String id = titleId(game);
        int files = 0;
        long total = 0;
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry(MANIFEST));
            zip.write((game + "\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (String area : new String[]{"UDATA"}) {
                Path root = hdd.resolve("E").resolve(area).resolve(id);
                checkExistingDirectoryChain(hdd, root);
                if (!Files.exists(root, NOFOLLOW)) continue;
                Path source = selected == null ? root : slotPath(hdd, game, selected);
                try (var paths = Files.walk(source)) {
                    for (Path path : (Iterable<Path>) paths::iterator) {
                        if (Files.isSymbolicLink(path)) throw new IOException("Symbolic link in save");
                        if (Files.isDirectory(path, NOFOLLOW)) continue;
                        if (isTitleMetadata(path.getFileName().toString())) {
                            if (selected != null) throw new IOException("Unexpected metadata within slot");
                            continue;
                        }
                        if (!Files.isRegularFile(path, NOFOLLOW)) throw new IOException("Invalid save file");
                        String relative = area + "/" + id + "/" + root.relativize(path).toString().replace('\\', '/');
                        validatePath(relative, id);
                        if (++files > ENTRY_LIMIT - 2) throw new IOException("Too many files");
                        zip.putNextEntry(new ZipEntry(relative));
                        try (InputStream in = Files.newInputStream(path)) {
                            total += copy(in, zip, Math.min(FILE_LIMIT, TOTAL_LIMIT - total), null);
                        }
                        zip.closeEntry();
                    }
                }
            }
            if (files == 0) throw new IOException("No saves");
            if (selected == null && marker != null && Files.isRegularFile(marker, NOFOLLOW) && Files.size(marker) <= 8) {
                String value = new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim();
                if (value.equals("A") || value.equals("B") || value.equals("0") || value.equals("1")) {
                    zip.putNextEntry(new ZipEntry(MARKER));
                    zip.write(value.getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
        }
        return files;
    }

    private static void checkExistingDirectoryChain(Path base, Path target) throws IOException {
        if (Files.isSymbolicLink(base)) throw new IOException("Symbolic link");
        Path current = base;
        for (Path part : base.relativize(target)) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) throw new IOException("Symbolic link");
            if (Files.exists(current, NOFOLLOW) && !Files.isDirectory(current, NOFOLLOW))
                throw new IOException("Expected directory");
        }
    }

    private static String[] validatePath(String name, String id) throws IOException {
        if (name.length() > 512 || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0 || name.indexOf('\0') >= 0)
            throw new IOException("Invalid archive path");
        String[] parts = name.split("/", -1);
        if (parts.length < 3 || parts.length > 12 ||
                !parts[0].equals("UDATA") || !parts[1].equals(id) || isTitleMetadata(parts[parts.length - 1]))
            throw new IOException("Wrong game or path");
        for (String part : parts)
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.length() > 128 ||
                    part.chars().anyMatch(c -> c < 32))
                throw new IOException("Invalid archive path");
        return parts;
    }

    private static boolean isTitleMetadata(String name) {
        return name.equalsIgnoreCase("TitleMeta.xbx") || name.equalsIgnoreCase("TitleImage.xbx");
    }

    private static boolean existsIgnoringCase(Path path) throws IOException {
        if (Files.exists(path, NOFOLLOW)) return true;
        if (!Files.isDirectory(path.getParent(), NOFOLLOW)) return false;
        try (var siblings = Files.list(path.getParent())) {
            return siblings.anyMatch(p -> p.getFileName().toString().equalsIgnoreCase(path.getFileName().toString()));
        }
    }

    record Slot(String id, String name, long size, long modified) {}

    private static Path slotPath(Path hdd, String game, String slot) throws IOException {
        if (!slot.matches("(?i)[0-9a-f]{12}")) throw new IOException("Invalid slot");
        Path path = hdd.resolve("E/UDATA").resolve(titleId(game)).resolve(slot);
        checkExistingDirectoryChain(hdd, path);
        return path;
    }

    static java.util.List<Slot> slots(Path hdd, String game) throws IOException {
        Path root = hdd.resolve("E/UDATA").resolve(titleId(game));
        checkExistingDirectoryChain(hdd, root);
        ArrayList<Slot> result = new ArrayList<>();
        if (!Files.isDirectory(root, NOFOLLOW)) return result;
        try (var children = Files.newDirectoryStream(root)) {
            for (Path child : children) {
                String id = child.getFileName().toString();
                if (!id.matches("(?i)[0-9a-f]{12}") || !Files.isDirectory(child, NOFOLLOW)) continue;
                long size = 0, modified = 0;
                String name = id;
                try (var tree = Files.walk(child)) {
                    for (Path file : (Iterable<Path>) tree::iterator) {
                        if (!Files.isRegularFile(file, NOFOLLOW)) continue;
                        long bytes = Files.size(file);
                        size += bytes;
                        modified = Math.max(modified, Files.getLastModifiedTime(file, NOFOLLOW).toMillis());
                        if (bytes <= 16384 && file.getFileName().toString().equalsIgnoreCase("SaveMeta.xbx")) {
                            String meta = new String(Files.readAllBytes(file), StandardCharsets.UTF_16LE);
                            for (String line : meta.replace("\uFEFF", "").split("[\r\n\0]")) {
                                if (line.startsWith("Name=") && line.length() > 5)
                                    name = line.substring(5, Math.min(line.length(), 105));
                            }
                        }
                    }
                }
                result.add(new Slot(id, name, size, modified));
            }
        }
        result.sort(Comparator.comparingLong(Slot::modified).reversed());
        return result;
    }

    record Backup(Path path, String id, long modified) {}

    static java.util.List<Backup> backups(Path hdd, String game) throws IOException {
        Path dir = hdd.resolve("backups");
        checkExistingDirectoryChain(hdd, dir);
        ArrayList<Backup> list = new ArrayList<>();
        if (Files.isDirectory(dir, NOFOLLOW)) {
            try (var entries = Files.newDirectoryStream(dir)) {
                for (Path path : entries) {
                    String name = path.getFileName().toString();
                    if (name.matches(game + "-[0-9a-fA-F]{12}-[0-9]+[.]zip") && Files.isRegularFile(path, NOFOLLOW))
                        list.add(new Backup(path, name.split("-")[1], Files.getLastModifiedTime(path, NOFOLLOW).toMillis()));
                }
            }
        }
        list.sort(Comparator.comparingLong(Backup::modified).reversed());
        return list;
    }

    static Result restore(Path hdd, Path cache, String game, Backup backup) throws IOException {
        if (!backups(hdd, game).contains(backup)) throw new IOException("Backup changed");
        try (InputStream input = Files.newInputStream(backup.path())) {
            return importSaves(input, cache, hdd, null, game, backup.id());
        }
    }

    static void backupAndRemove(Path hdd, String game, Slot slot) throws IOException {
        Path source = slotPath(hdd, game, slot.id());
        if (!slots(hdd, game).contains(slot)) throw new IOException("Slot changed");
        Path backups = hdd.resolve("backups");
        directory(backups);
        Path backup = Files.createTempFile(backups, game + "-" + slot.id() + "-", ".zip");
        try (OutputStream out = Files.newOutputStream(backup)) {
            exportSaves(hdd, null, game, out, slot.id());
        } catch (IOException e) {
            Files.deleteIfExists(backup);
            throw e;
        }
        if (!slots(hdd, game).contains(slot)) throw new IOException("Slot changed");
        // Exercise the same parser and CRC checks as a future restore before removing anything.
        Path verify = Files.createTempDirectory(backups, ".verify-");
        try (InputStream input = Files.newInputStream(backup)) {
            if (importSaves(input, verify, verify, null, game, slot.id()).installed() != 1)
                throw new IOException("Backup verification failed");
        } finally { removeTree(verify); }
        if (!slots(hdd, game).contains(slot)) throw new IOException("Slot changed");
        Path removed = Files.createTempDirectory(backups, ".removed-");
        Files.move(source, removed.resolve(slot.id()));
        removeTree(removed);
    }

    record Result(int installed, int skipped) {}

    /** Validate the complete ZIP before touching the destination. Existing slots are always skipped. */
    static Result importSaves(InputStream input, Path cache, Path hdd, Path marker, String game) throws IOException {
        return importSaves(input, cache, hdd, marker, game, null);
    }

    static Result importSaves(InputStream input, Path cache, Path hdd, Path marker, String game,
                              String selected) throws IOException {
        String id = titleId(game);
        Files.createDirectories(cache);
        Path work = Files.createTempDirectory(cache, "thxc-save-");
        try {
            Path zipPath = work.resolve("input.zip");
            try (OutputStream out = Files.newOutputStream(zipPath)) { copy(input, out, TOTAL_LIMIT, null); }
            Path stage = work.resolve("stage");
            Files.createDirectory(stage);
            Set<String> names = new HashSet<>();
            Set<String> units = new java.util.LinkedHashSet<>();
            Set<String> plainMetadata = new HashSet<>(), plainPayload = new HashSet<>();
            String slotMarker = null;
            boolean manifest = false;
            long total = 0;
            int entries = 0;
            try (ZipFile zip = new ZipFile(zipPath.toFile())) {
                var it = zip.entries();
                while (it.hasMoreElements()) {
                    ZipEntry entry = it.nextElement();
                    String name = entry.getName();
                    if (++entries > ENTRY_LIMIT || !names.add(name.toLowerCase(Locale.ROOT)))
                        throw new IOException("Invalid or duplicate archive entry");
                    if (entry.isDirectory()) {
                        String dir = name.substring(0, name.length() - 1);
                        if (entry.getSize() != 0) throw new IOException("Invalid directory");
                        if (!dir.equals("UDATA") && !dir.equals("UDATA/" + id)) validatePath(dir, id);
                        continue;
                    }
                    if (entry.getSize() < 0 || entry.getSize() > FILE_LIMIT || entry.getSize() > TOTAL_LIMIT - total)
                        throw new IOException("Archive exceeds size limit");
                    boolean meta = name.equals(MANIFEST) || name.equals(MARKER);
                    if (meta && entry.getSize() > 32) throw new IOException("Invalid metadata");
                    boolean titleMeta = name.startsWith("UDATA/" + id + "/") &&
                            name.split("/", -1).length == 3 && isTitleMetadata(name.substring(name.lastIndexOf('/') + 1));
                    String[] parts = meta || titleMeta ? null : validatePath(name, id);
                    Path dest = stage.resolve(name);
                    if (meta) dest = work.resolve(name);
                    if (titleMeta) dest = work.resolve("ignored-" + entries);
                    Files.createDirectories(dest.getParent());
                    CRC32 crc = new CRC32();
                    try (InputStream in = zip.getInputStream(entry);
                         OutputStream out = Files.newOutputStream(dest, StandardOpenOption.CREATE_NEW)) {
                        long n = copy(in, out, Math.min(FILE_LIMIT, TOTAL_LIMIT - total), crc);
                        if (n != entry.getSize() || crc.getValue() != entry.getCrc())
                            throw new IOException("Invalid ZIP checksum");
                        total += n;
                    }
                    if (name.equals(MANIFEST)) {
                        manifest = new String(Files.readAllBytes(dest), StandardCharsets.UTF_8).equals(game + "\n");
                        if (!manifest) throw new IOException("Archive belongs to another game");
                    } else if (name.equals(MARKER)) {
                        slotMarker = new String(Files.readAllBytes(dest), StandardCharsets.UTF_8);
                        if (!(slotMarker.equals("A") || slotMarker.equals("B") || slotMarker.equals("0") || slotMarker.equals("1")))
                            throw new IOException("Invalid slot marker");
                    } else if (!titleMeta) {
                        String unit = parts[0] + "/" + id + "/" + parts[2];
                        units.add(unit);
                        if (parts.length >= 4 && parts[2].matches("(?i)[0-9a-f]{12}")) {
                            if (parts.length == 4 && parts[3].equalsIgnoreCase("SaveMeta.xbx") && entry.getSize() > 0)
                                plainMetadata.add(unit);
                            else if (entry.getSize() > 0) plainPayload.add(unit);
                        }
                    }
                }
            }
            if (units.isEmpty() || (!manifest && (!plainMetadata.containsAll(units) || !plainPayload.containsAll(units)
                    || slotMarker != null))) throw new IOException("Missing or invalid save slots");
            if (selected != null) {
                slotPath(hdd, game, selected);
                if (!units.contains("UDATA/" + id + "/" + selected)) throw new IOException("Missing slot");
                units.retainAll(java.util.Collections.singleton("UDATA/" + id + "/" + selected));
                slotMarker = null;
            }
            int installed = 0, skipped = 0;
            boolean hadSaves = false;
            for (String area : new String[]{"UDATA"}) {
                Path root = hdd.resolve("E").resolve(area).resolve(id);
                checkExistingDirectoryChain(hdd, root);
                if (Files.isDirectory(root, NOFOLLOW)) {
                    try (var contents = Files.list(root)) {
                        if (contents.anyMatch(p -> !isTitleMetadata(p.getFileName().toString()))) hadSaves = true;
                    }
                }
            }
            for (String unit : units) {
                Path target = hdd.resolve("E").resolve(unit);
                checkExistingDirectoryChain(hdd, target.getParent());
                directory(target.getParent());
                if (existsIgnoringCase(target)) { ++skipped; continue; }
                Path source = stage.resolve(unit);
                Path temp = Files.createTempDirectory(target.getParent(), ".thxc-import-");
                try {
                    Path item = temp.resolve("item");
                    copyTree(source, item);
                    // No REPLACE_EXISTING. A slot created while importing is preserved.
                    try {
                        Files.move(item, target);
                        ++installed;
                    } catch (java.nio.file.FileAlreadyExistsException exists) { ++skipped; }
                } finally { removeTree(temp); }
            }
            if (!hadSaves && skipped == 0 && installed > 0 && marker != null && slotMarker != null) {
                directory(marker.getParent());
                try { Files.write(marker, slotMarker.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW); }
                catch (java.nio.file.FileAlreadyExistsException ignored) {}
            }
            return new Result(installed, skipped);
        } finally { removeTree(work); }
    }

    private static void copyTree(Path source, Path target) throws IOException {
        if (Files.isDirectory(source, NOFOLLOW)) {
            Files.createDirectory(target);
            try (var children = Files.list(source)) {
                for (Path child : (Iterable<Path>) children::iterator) copyTree(child, target.resolve(child.getFileName()));
            }
        } else Files.copy(source, target);
    }

    static void removeTree(Path root) throws IOException {
        if (!Files.exists(root, NOFOLLOW)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
        }
    }
}
