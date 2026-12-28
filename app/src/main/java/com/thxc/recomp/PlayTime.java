package com.thxc.recomp;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AtomicFile;
import java.io.*;

final class PlayTime {
    record Stats(long total, long session, long launched) {}
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicFile file;
    private final long previous;
    private long session, launched, resumedAt;
    private boolean running;
    private final Runnable checkpoint = new Runnable() {
        public void run() {
            if (!running) return;
            save();
            handler.postDelayed(this, 30000);
        }
    };

    private static AtomicFile file(Context context, String game) {
        return new AtomicFile(new File(context.getFilesDir(), "playtime-" + game));
    }

    static Stats read(Context context, String game) {
        try (DataInputStream in = new DataInputStream(file(context, game).openRead())) {
            return new Stats(in.readLong(), in.readLong(), in.readLong());
        } catch (IOException missing) {
            return new Stats(0, 0, 0);
        }
    }

    PlayTime(Context context, String game) {
        file = file(context, game);
        previous = read(context, game).total();
    }

    void resume() {
        if (running) return;
        running = true;
        if (launched == 0) launched = System.currentTimeMillis();
        resumedAt = SystemClock.elapsedRealtime();
        checkpoint.run();
    }

    void pause() {
        if (!running) return;
        handler.removeCallbacks(checkpoint);
        save();
        running = false;
    }

    private void save() {
        long now = SystemClock.elapsedRealtime();
        session += now - resumedAt;
        resumedAt = now;
        FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            DataOutputStream out = new DataOutputStream(stream);
            out.writeLong(previous + session);
            out.writeLong(session);
            out.writeLong(launched);
            file.finishWrite(stream);
        } catch (IOException e) {
            if (stream != null) file.failWrite(stream);
            android.util.Log.w("THXC", "Could not save play time", e);
        }
    }
}
