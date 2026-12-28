package com.thxc.recomp;

/** Breakpoints use the safe window width, excluding system bars and cutouts. */
final class LauncherGrid {
    static final int MAX_WIDTH = 1120;

    static int columns(int widthDp, float fontScale, int minimum, int maximum) {
        int content = Math.min(MAX_WIDTH, widthDp) - 32;
        return fit(content, fontScale, minimum, maximum);
    }

    static int themeColumns(int content, float fontScale) {
        return fit(content, fontScale, 132, 6);
    }

    private static int fit(int content, float fontScale, int minimum, int maximum) {
        int tile = (int)Math.ceil(minimum * Math.max(1f, fontScale));
        return Math.max(1, Math.min(maximum, (content + 8) / (tile + 8)));
    }
}
