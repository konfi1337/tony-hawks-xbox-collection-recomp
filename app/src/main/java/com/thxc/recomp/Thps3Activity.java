package com.thxc.recomp;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.util.Locale;

public final class Thps3Activity extends Activity {
    private static native boolean boot(String directory, String image);
    final String gameId = "THPS3";
    private static native boolean readFrame(int[] pixels, int[] rect, int[] scene, float aspect);
    static native void setPaused(boolean paused);
    private static native void setSurface(android.view.Surface surface);

    private Thps3Controls controls;
    private final PadMenu padMenu = new PadMenu(event -> controls.key(event));
    private PlayTime playTime;
    private boolean foreground;
    private boolean running;
    private MenuView menu;
    private TextView status;
    private boolean russian;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String id = gameId.toLowerCase(Locale.ROOT);
        russian = getIntent().getBooleanExtra("russian", "ru".equals(Locale.getDefault().getLanguage()));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setMotionEventSplittingEnabled(true);
        root.setBackgroundColor(Color.BLACK);
        menu = new MenuView();
        root.addView(menu);
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setText(russian ? gameId + " · Загрузка меню…" : gameId + " · Loading menu…");
        root.addView(status);
        setContentView(root);
        String image = getIntent().getStringExtra(LauncherActivity.EXTRA_GAME_IMAGE);
        new Thread(() -> {
            try {
                System.loadLibrary(id + "_host");
                File dir = new File(getFilesDir(), id);
                if (image == null || !boot(dir.getPath(), image)) {
                    runOnUiThread(this::showError);
                    return;
                }
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    android.view.SurfaceView output = new android.view.SurfaceView(this);
                    output.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
                        public void surfaceCreated(android.view.SurfaceHolder holder) {}
                        public void surfaceChanged(android.view.SurfaceHolder holder, int format, int w, int h) {
                            setSurface(holder.getSurface());
                        }
                        public void surfaceDestroyed(android.view.SurfaceHolder holder) {
                            setSurface(null);
                        }
                    });
                    root.addView(output, 0, new FrameLayout.LayoutParams(-1, -1));
                    running = true;
                    playTime = new PlayTime(this, gameId);
                    if (foreground) playTime.resume();
                    controls = new Thps3Controls(this, russian);
                    root.addView(controls);
                    if (hasWindowFocus()) menu.start();
                    else setPaused(true);
                });
            } catch (LinkageError | RuntimeException error) {
                android.util.Log.e(gameId, "Startup failed", error);
                runOnUiThread(this::showError);
            }
        }, gameId + " boot").start();
    }

    private void showError() {
        status.setText(russian ? "Не удалось открыть меню " + gameId : "Could not load " + gameId);
    }

    private final class MenuView extends View implements Runnable {
        private final Bitmap scene = Bitmap.createBitmap(864, 432, Bitmap.Config.ARGB_8888);
        private final int[] scenePixels = new int[scene.getWidth() * scene.getHeight()];
        private boolean receivedFrame, softwareFrame;
        private final Bitmap bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888);
        private final int[] pixels = new int[640 * 480];
        private final int[] bounds = new int[5];
        private final Rect source = new Rect();
        private final RectF target = new RectF();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private long startTime;

        MenuView() { super(Thps3Activity.this); }

        void start() {
            removeCallbacks(this);
            setPaused(controls.blocked());
            startTime = SystemClock.uptimeMillis();
            postOnAnimation(this);
        }

        @Override public void run() {
            controls.tick();
            if (readFrame(pixels, bounds, scenePixels, getWidth() / (float) Math.max(1, getHeight()))) {
                boolean redraw = !receivedFrame || softwareFrame || !source.isEmpty() || bounds[4] == 0;
                softwareFrame = bounds[4] == 0;
                receivedFrame = true;
                controls.frame();
                if (bounds[4] == 0) scene.setPixels(scenePixels, 0, scene.getWidth(), 0, 0, scene.getWidth(), scene.getHeight());
                source.set(bounds[0], bounds[1], bounds[2], bounds[3]);
                if (!source.isEmpty()) bitmap.setPixels(pixels, 0, 640, 0, 0, 640, 480);
                status.setVisibility(GONE);
                if (redraw || !source.isEmpty()) invalidate();
            } else if (!receivedFrame && SystemClock.uptimeMillis() - startTime > 45000) {
                showError();
            }
            postOnAnimation(this);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (!receivedFrame) return;
            float w = getWidth(), h = getHeight();
            target.set(0, 0, w, h);
            if (bounds[4] == 0) canvas.drawBitmap(scene, null, target, paint);
            if (source.isEmpty()) return;
            boolean hud = source.width() == 640 && source.height() == 480;
            if (!hud) canvas.drawColor(0x99000000);
            // Reserve the sides for controls and avoid magnifying short dialogs.
            float scale = hud
                    ? Math.min(w / 640f, h / 480f)
                    : Math.min(w * 0.51f / source.width(), h * 0.90f / Math.max(330, source.height()));
            float halfWidth = source.width() * scale / 2;
            float halfHeight = source.height() * scale / 2;
            target.set(w / 2 - halfWidth, h / 2 - halfHeight, w / 2 + halfWidth, h / 2 + halfHeight);
            canvas.drawBitmap(bitmap, source, target, paint);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return (running && (padMenu.handle(event) || controls.key(event))) || super.dispatchKeyEvent(event);
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        return (running && controls.motion(event)) || super.onGenericMotionEvent(event);
    }

    @Override public void onBackPressed() {
        if (running) controls.goBack();
        else super.onBackPressed();
    }

    @Override protected void onPause() {
        foreground = false;
        if (running) {
            playTime.pause();
            menu.removeCallbacks(menu);
            padMenu.reset();
            controls.release();
            setPaused(true);
        }
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        if (running) playTime.resume();
        if (running) controls.onResume();
        if (running) menu.start();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) return;
        if (running) menu.start();
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        // The Xbox runtime lives in its own process and boots once per process.
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
