package com.thxc.recomp;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

final class GameLogs {
    private static final int LIMIT = 4 << 20;

    static int write(OutputStream output, Path logs, Path compiler, String game, String info) throws IOException {
        List<File> files = new ArrayList<>();
        if (Files.isDirectory(logs, LinkOption.NOFOLLOW_LINKS)) {
            try (var entries = Files.newDirectoryStream(logs)) {
                for (Path path : entries) {
                    if (path.getFileName().toString().matches(game.toLowerCase(Locale.ROOT) + "(_[0-9]+)?[.]log")
                            && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                        if (game.equals("THUG2")) {
                            // Older standalone ports also used thug2.log in this folder.
                            try (RandomAccessFile log = new RandomAccessFile(path.toFile(), "r")) {
                                byte[] head = new byte[(int)Math.min(8192, log.length())];
                                log.readFully(head);
                                if (!new String(head, StandardCharsets.UTF_8).contains("THXC Android")) continue;
                            }
                        }
                        files.add(path.toFile());
                    }
                }
            }
        }
        files.sort(Comparator.comparingLong(File::lastModified).reversed());
        if (Files.isRegularFile(compiler, LinkOption.NOFOLLOW_LINKS)) files.add(0, compiler.toFile());
        String gpu = "unknown";
        byte[] buffer = new byte[32768];
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (File file : files.subList(0, Math.min(8, files.size()))) {
                String prefix = file.toPath().equals(compiler) ? "compile/" : "logs/";
                try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                    if (gpu.equals("unknown")) {
                        int n = in.read(buffer);
                        String head = new String(buffer, 0, Math.max(0, n), StandardCharsets.UTF_8);
                        var match = java.util.regex.Pattern.compile("GPU: ([^,\\r\\n]{1,120})").matcher(head);
                        if (match.find()) gpu = match.group(1);
                    }
                    long length = in.length();
                    in.seek(Math.max(0, length - LIMIT));
                    zip.putNextEntry(new ZipEntry(prefix + file.getName()));
                    for (int left = LIMIT; left > 0;) {
                        int n = in.read(buffer, 0, Math.min(buffer.length, left));
                        if (n < 0) break;
                        zip.write(buffer, 0, n);
                        left -= n;
                    }
                    zip.closeEntry();
                }
            }
            zip.putNextEntry(new ZipEntry("device.txt"));
            zip.write((info + "GPU: " + gpu + "\nAvailable logs: " + files.size()
                    + "\nMaximum 8 files, last 4 MiB each.\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return Math.min(files.size(), 8);
    }
}
