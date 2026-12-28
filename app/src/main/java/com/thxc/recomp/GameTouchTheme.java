package com.thxc.recomp;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

final class GameTouchTheme {
    private static final int THEME_COUNT = 8;

    private GameTouchTheme() {}

    // The launcher and the game can read each other's choices across app processes.
    static AtomicFile storage(Context context, String game) {
        return new AtomicFile(new File(context.getFilesDir(), "touch-theme-" + game));
    }

    static int read(Context context, String game) {
        try {
            byte[] data = storage(context, game).readFully();
            return data.length == 1 && data[0] >= 0 && data[0] < THEME_COUNT ? data[0] : -1;
        } catch (IOException e) {
            return -1;
        }
    }

    static boolean write(Context context, String game, int theme) {
        if (theme < 0 || theme >= THEME_COUNT) return false;
        AtomicFile file = storage(context, game);
        FileOutputStream output = null;
        try {
            output = file.startWrite();
            output.write(theme);
            file.finishWrite(output);
            return true;
        } catch (IOException e) {
            if (output != null) file.failWrite(output);
            return false;
        }
    }
}
