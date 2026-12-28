package com.thxc.recomp;

import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import java.util.function.Consumer;

/** Reserve Guide and Start + Select without sending a pause to the game first. */
final class PadMenu {
    private static native void requestMenu();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Consumer<KeyEvent> forward;
    private KeyEvent pending, forwarded, release;
    private int device, held;
    private boolean chord;

    PadMenu(Consumer<KeyEvent> forward) { this.forward = forward; }

    private void flush() {
        handler.removeCallbacks(timeout);
        KeyEvent event = pending;
        pending = null;
        if (event != null) {
            forwarded = event;
            forward.accept(event);
        }
    }
    private final Runnable timeout = this::flush;

    private final Runnable finishTap = this::releaseTap;

    private void releaseTap() {
        if (release != null) forward.accept(release);
        release = null;
    }

    void reset() {
        handler.removeCallbacks(finishTap);
        finishTap.run();
        forwarded = null;
        handler.removeCallbacks(timeout);
        pending = null;
        held = 0;
        chord = false;
    }

    boolean handle(KeyEvent event) {
        int key = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (key == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (down && event.getRepeatCount() == 0) requestMenu();
            return true;
        }
        int bit = switch (key) {
            case KeyEvent.KEYCODE_BUTTON_START -> 1;
            case KeyEvent.KEYCODE_BUTTON_SELECT -> 2;
            case KeyEvent.KEYCODE_BACK -> event.isFromSource(InputDevice.SOURCE_GAMEPAD) ? 2 : 0;
            default -> 0;
        };
        if (bit == 0) return false;
        if (device != event.getDeviceId()) {
            flush();
            reset();
            device = event.getDeviceId();
        }
        if (!down) {
            held &= ~bit;
            if (chord) {
                if (held == 0) chord = false;
                return true;
            }
            // SDL polls button state. Keep a short solo press down long
            // enough to be sampled before forwarding its release.
            boolean tap = pending != null;
            flush();
            forwarded = null;
            if (!tap) return false;
            release = new KeyEvent(event);
            handler.postDelayed(finishTap, 50);
            return true;
        }
        if (event.getRepeatCount() != 0 || (held & bit) != 0) return chord || pending != null;
        handler.removeCallbacks(finishTap);
        finishTap.run();
        held |= bit;
        if (chord) return true;
        if (held == 3) {
            handler.removeCallbacks(timeout);
            if (forwarded != null) {
                forward.accept(KeyEvent.changeAction(forwarded, KeyEvent.ACTION_UP));
                forwarded = null;
            }
            pending = null;
            chord = true;
            requestMenu();
        } else {
            pending = new KeyEvent(event);
            handler.postDelayed(timeout, 160);
        }
        return true;
    }
}
