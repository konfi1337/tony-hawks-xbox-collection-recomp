package com.thxc.recomp;

import java.nio.charset.StandardCharsets;

public final class Thps4Activity extends MainActivity {
    @Override protected String controlGame() { return "THPS4"; }
    static final String DIRECTORY = "com.thxc.recomp.THPS4_DIRECTORY";
    static final String EXECUTABLE = "com.thxc.recomp.THPS4_EXECUTABLE";

    @Override protected String[] getLibraries() {
        return new String[]{"SDL3", "thps4_host"};
    }

    public byte[] getGameDirectory() { return path(DIRECTORY); }

    public byte[] getGameExecutable() { return path(EXECUTABLE); }

    @Override public int resolveTouchTheme(int legacy) {
        int selected = GameTouchTheme.read(this, "THPS4");
        if (selected >= 0) return selected;
        GameTouchTheme.write(this, "THPS4", legacy);
        return legacy;
    }

    @Override public void saveTouchTheme(int theme) {
        if (!GameTouchTheme.write(this, "THPS4", theme))
            android.util.Log.w("THPS4", "Could not persist the touch theme");
    }

    private byte[] path(String key) {
        String value = getIntent().getStringExtra(key);
        return value == null ? null : value.getBytes(StandardCharsets.UTF_8);
    }
}
