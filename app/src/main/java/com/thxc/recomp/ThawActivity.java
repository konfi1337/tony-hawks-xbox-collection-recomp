package com.thxc.recomp;

public final class ThawActivity extends MainActivity {
    @Override protected String controlGame() { return "THAW"; }
    @Override protected String[] getLibraries() { return new String[]{"SDL3", "thaw_host"}; }
    @Override public int resolveTouchTheme(int legacy) {
        int selected = GameTouchTheme.read(this, "THAW");
        return selected >= 0 ? selected : legacy;
    }
    @Override public void saveTouchTheme(int theme) { GameTouchTheme.write(this, "THAW", theme); }
}
