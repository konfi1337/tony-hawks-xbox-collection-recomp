package com.thxc.recomp;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class Thps4Files {
    record Source(File directory, File executable, File image) {}

    private Thps4Files() {}

    static List<Source> findInPrimaryFolder(File root) {
        List<Source> candidates = new ArrayList<>();
        addSources(root, candidates);
        addSources(new File(root, "assets"), candidates);
        return candidates;
    }

    private static void addSources(File folder, List<Source> candidates) {
        File[] entries = folder.listFiles();
        if (entries == null) return;
        Arrays.sort(entries, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        File executable = null;
        boolean data = false;
        for (File entry : entries) {
            if (entry.getName().equalsIgnoreCase("default.xbe") && entry.isFile()) executable = entry;
            if (entry.getName().equalsIgnoreCase("data") && entry.isDirectory()) data = true;
        }
        if (executable != null && data) candidates.add(new Source(folder, executable, null));
        for (File entry : entries) {
            if (entry.isFile() && ImageTransfer.hasImageExtension(entry.getName())) {
                candidates.add(new Source(folder, null, entry));
            }
        }
    }
}
