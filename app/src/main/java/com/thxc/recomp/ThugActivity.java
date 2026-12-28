package com.thxc.recomp;

public final class ThugActivity extends MainActivity {
    @Override protected String controlGame() { return "THUG"; }
    @Override protected String[] getLibraries() {
        return new String[]{"SDL3", "thug_host"};
    }

    @Override public int resolveTouchTheme(int legacy) {
        int selected = GameTouchTheme.read(this, "THUG");
        return selected >= 0 ? selected : legacy;
    }

    @Override public void saveTouchTheme(int theme) {
        if (!GameTouchTheme.write(this, "THUG", theme))
            android.util.Log.w("THUG", "Could not persist the touch theme");
    }
}
