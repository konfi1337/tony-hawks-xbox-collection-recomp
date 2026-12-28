package com.thxc.recomp;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.function.LongConsumer;

final class ImageTransfer {
    interface Source { InputStream open() throws IOException; }
    interface Validator { void check(Path image) throws IOException; }
    record Installed(Path image, boolean removeOriginal) {}
    static final class NoSpace extends IOException {
        final long required, available;
        NoSpace(long required, long available) {
            this.required = required;
            this.available = available;
        }
    }

    private ImageTransfer() {}

    static boolean hasImageExtension(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".iso") || lower.endsWith(".xiso");
    }

    static Installed place(Path folder, String name, Path local, long length,
                           Source source, Validator validator, LongConsumer progress) throws IOException {
        if (name.isBlank() || !hasImageExtension(name) || !Paths.get(name).getFileName().toString().equals(name))
            throw new IOException("Invalid image name");
        Files.createDirectories(folder);
        folder = folder.toRealPath();
        if (local != null) {
            // Validate before renaming: an invalid image should stay where the user picked it.
            validator.check(local);
            if (local.getParent().equals(folder)) return new Installed(local, false);
            try {
                return new Installed(publish(local, folder, name), false);
            } catch (IOException unavailable) {
                // A provider can let a user read a document but forbid renaming it.
                if (!Files.isRegularFile(local)) throw unavailable;
            }
        }

        long available = folder.toFile().getUsableSpace();
        if (length > available) throw new NoSpace(length, available);
        Path staged = Files.createTempFile(folder, ".iso-import-", ".part");
        try {
            long copied = 0;
            try (InputStream input = source.open();
                 FileOutputStream output = new FileOutputStream(staged.toFile())) {
                if (input == null) throw new IOException("Cannot open the selected image");
                byte[] buffer = new byte[1024 * 1024];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (length < 0 && copied + count > available)
                        throw new NoSpace(copied + count, available);
                    output.write(buffer, 0, count);
                    copied += count;
                    progress.accept(copied);
                }
                output.getFD().sync();
            }
            if (length >= 0 && length != copied) throw new IOException("The document size changed while copying");
            validator.check(staged);
            return new Installed(publish(staged, folder, name), true);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static Path publish(Path source, Path folder, String name) throws IOException {
        int dot = name.lastIndexOf('.');
        for (int suffix = 1; ; ++suffix) {
            String label = suffix == 1 ? name : name.substring(0, dot) + " (" + suffix + ")" + name.substring(dot);
            Path target = folder.resolve(label);
            try {
                return Files.move(source, target);
            } catch (FileAlreadyExistsException exists) {
                // Keep every existing image, even when two documents use the same name.
            }
        }
    }
}
