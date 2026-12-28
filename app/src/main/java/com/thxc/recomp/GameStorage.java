package com.thxc.recomp;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class GameStorage {
    private static final String COLLECTION = "THXC";
    private static final String[] GAME_FOLDERS = {"THUG", "THUG2", "THPS3", "THPS4", "THAW"};

    private GameStorage() {}

    static File folder(File shared, String game) {
        return new File(new File(shared, COLLECTION), game);
    }

    static File modsFolder(File shared, String game) {
        File root = folder(shared, game);
        File[] dirs = root.listFiles(file -> file.isDirectory() && file.getName().equalsIgnoreCase("Mods"));
        return dirs != null && dirs.length > 0 ? dirs[0] : new File(root, "Mods");
    }

    static synchronized void prepare(File shared) throws IOException {
        Path collection = new File(shared, COLLECTION).toPath();
        Files.createDirectories(collection);
        migrateIfPossible(shared, "THUG2");
        migrateIfPossible(shared, "THPS4");
        for (String game : GAME_FOLDERS) {
            File directory = folder(shared, game);
            directory.mkdir();
        }
    }

    static boolean hasLegacyData(File shared, String game) {
        File legacy = new File(shared, game);
        if (!legacy.isDirectory()) return false;
        String[] entries = legacy.list();
        return entries == null || entries.length > 0;
    }

    private static void migrateIfPossible(File shared, String game) {
        try {
            migrate(shared, game);
        } catch (IOException | SecurityException ignored) {
            // The old folder remains visible to the launcher so the player can recover its contents.
        }
    }

    private static void migrate(File shared, String game) throws IOException {
        if (!hasLegacyData(shared, game)) return;
        File previous = new File(shared, game);
        if (Files.isSymbolicLink(previous.toPath())) return;
        File next = folder(shared, game);
        if (next.exists()) {
            String[] entries = next.list();
            if (entries == null || entries.length > 0) return;
            Files.delete(next.toPath());
        }
        // Move the entire tree on the same storage volume. Mixed game revisions
        // and saves from an existing destination are left for the player to choose.
        Files.move(previous.toPath(), next.toPath());
    }
}
