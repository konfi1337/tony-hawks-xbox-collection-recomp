package com.thxc.recomp;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.opengl.GLSurfaceView;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.Toast;
import java.io.*;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

// Android surface and storage adapter. The collection's menu.cpp and touch.cpp
// own the complete overlay, editor, input state and control profile.
final class Thps3Controls extends GLSurfaceView implements GLSurfaceView.Renderer {
    private native void init(String payload,int preset,int options,int render,boolean autosave);
    private native void padConnected(boolean connected);
    private native void sprite(String name,int width,int height,int[] pixels);
    private native boolean draw(int width,int height,float fps,int battery,int ram,float temp);
    private native void finger(int action,int id,float x,float y);
    private native void back();
    private native void releasePad();
    private native void keyEvent(int src,boolean down);
    private native void sticks(float x,float y,float z,float r,float left,float right);

    private final Thps3Activity host;
    private volatile boolean panel;
    private volatile float rate;
    private int frames,hat,width,height,battery=-1,ram=-1;
    private float temperature=-1;
    private long epoch,lastStats;
    private boolean saved;
    private final boolean russian;

    Thps3Controls(Thps3Activity activity,boolean ru) {
        super(activity);
        host=activity;
        russian=ru;
        setZOrderOnTop(true);
        setEGLContextClientVersion(3);
        setEGLConfigChooser(8,8,8,8,0,0);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    private final android.hardware.input.InputManager.InputDeviceListener pads =
            new android.hardware.input.InputManager.InputDeviceListener() {
        public void onInputDeviceAdded(int id) { refreshPads(); }
        public void onInputDeviceRemoved(int id) { refreshPads(); }
        public void onInputDeviceChanged(int id) { refreshPads(); }
    };

    private void refreshPads() {
        boolean any = false;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && !device.isVirtual() && (device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                    || device.supportsSource(InputDevice.SOURCE_JOYSTICK))) {
                any = true;
                break;
            }
        }
        final boolean connected = any;
        queueEvent(() -> padConnected(connected));
        requestRender();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        host.getSystemService(android.hardware.input.InputManager.class).registerInputDeviceListener(pads, null);
        refreshPads();
    }

    @Override protected void onDetachedFromWindow() {
        host.getSystemService(android.hardware.input.InputManager.class).unregisterInputDeviceListener(pads);
        super.onDetachedFromWindow();
    }

    @Override public void onSurfaceCreated(GL10 unused,EGLConfig config) {
        int opts=host.getSharedPreferences(host.gameId.toLowerCase(java.util.Locale.ROOT)+"-ui",0).getInt("meter",158);
        boolean autosave=false;
        try {
            autosave=GameAutosaveSettings.read(host.getExternalFilesDir(null),host.gameId);
        } catch(IOException | SecurityException ex) {
            android.util.Log.w("THXC","Could not read THPS3 autosave setting",ex);
        }
        init(ControlTransfers.source(host,host.gameId),host.getIntent().getIntExtra(LauncherActivity.EXTRA_PRESET,0),opts,
                host.getIntent().getIntExtra(LauncherActivity.EXTRA_RENDER,0),autosave);
        try {
            for(String file:host.getAssets().list("touch")) {
                if(!file.endsWith(".png")) continue;
                try(InputStream stream=host.getAssets().open("touch/"+file)) {
                    Bitmap bmp=BitmapFactory.decodeStream(stream);
                    if(bmp==null) continue;
                    int w=bmp.getWidth(),h=bmp.getHeight();
                    int[] data=new int[w*h];
                    bmp.getPixels(data,0,w,0,0,w,h);
                    sprite(file.substring(0,file.length()-4),w,h,data);
                    bmp.recycle();
                }
            }
        } catch(IOException ex) { android.util.Log.w(host.gameId,"Touch artwork",ex); }
    }

    @Override public void onSurfaceChanged(GL10 unused,int w,int h) { width=w;height=h; }

    @Override public void onDrawFrame(GL10 unused) {
        long now=SystemClock.uptimeMillis();
        if(now-lastStats>2000) {
            lastStats=now;
            battery=host.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            Intent bat=host.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if(bat!=null) temperature=bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-10)*.1f;
            ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();
            host.getSystemService(ActivityManager.class).getMemoryInfo(info);
            if(info.totalMem>0) ram=(int)(100-100*info.availMem/info.totalMem);
        }
        boolean next=draw(width,height,rate,battery,ram,temperature);
        if(next!=panel) {
            panel=next;
            post(()->{
                epoch=0;frames=0;
                if(host.hasWindowFocus()) Thps3Activity.setPaused(panel);
            });
        }
    }

    // Keep input delivery immediate. Static controls need no full-screen redraw at 120 Hz.
    private long activeUntil, lastDraw;
    void tick() {
        long now=SystemClock.uptimeMillis();
        if(panel || now<activeUntil || now-lastDraw>=200) {
            lastDraw=now;
            requestRender();
        }
    }
    void frame() {
        long now=SystemClock.uptimeMillis();
        if(epoch==0) epoch=now;
        frames++;
        if(now-epoch>=1000) {rate=frames*1000f/(now-epoch);epoch=now;frames=0;}
    }
    boolean blocked(){return panel;}
    void goBack(){queueEvent(this::back);}
    void release(){hat=0;queueEvent(this::releasePad);onPause();}

    @Override public boolean onTouchEvent(MotionEvent event) {
        activeUntil=SystemClock.uptimeMillis()+120;
        int action=event.getActionMasked();
        for(int i=0;i<event.getPointerCount();i++) {
            if(action!=MotionEvent.ACTION_MOVE && action!=MotionEvent.ACTION_CANCEL && i!=event.getActionIndex()) continue;
            int id=event.getPointerId(i);
            float x=event.getX(i)/Math.max(1,getWidth()),y=event.getY(i)/Math.max(1,getHeight());
            int a=action==MotionEvent.ACTION_POINTER_DOWN?0:action==MotionEvent.ACTION_POINTER_UP?1:action;
            queueEvent(()->finger(a,id,x,y));
        }
        return true;
    }

    boolean key(KeyEvent e) {
        int src=switch(e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP -> 11;
            case KeyEvent.KEYCODE_DPAD_DOWN -> 12;
            case KeyEvent.KEYCODE_DPAD_LEFT -> 13;
            case KeyEvent.KEYCODE_DPAD_RIGHT -> 14;
            case KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER -> 0;
            case KeyEvent.KEYCODE_BUTTON_B,KeyEvent.KEYCODE_ESCAPE -> 1;
            case KeyEvent.KEYCODE_BUTTON_X -> 2;
            case KeyEvent.KEYCODE_BUTTON_Y -> 3;
            case KeyEvent.KEYCODE_BUTTON_START -> 6;
            case KeyEvent.KEYCODE_BUTTON_SELECT -> 4;
            case KeyEvent.KEYCODE_BUTTON_L1 -> 9;
            case KeyEvent.KEYCODE_BUTTON_R1 -> 10;
            case KeyEvent.KEYCODE_BUTTON_THUMBL -> 7;
            case KeyEvent.KEYCODE_BUTTON_THUMBR -> 8;
            case KeyEvent.KEYCODE_BUTTON_L2 -> 90;
            case KeyEvent.KEYCODE_BUTTON_R2 -> 91;
            default -> -1;
        };
        if(src<0) return false;
        boolean down=e.getAction()==KeyEvent.ACTION_DOWN;
        if(e.getRepeatCount()==0) queueEvent(()->keyEvent(src,down));
        return true;
    }
    boolean motion(MotionEvent e) {
        if(!e.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false;
        float hx=e.getAxisValue(MotionEvent.AXIS_HAT_X),hy=e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        int next=(hx<-.5?4:hx>.5?8:0)|(hy<-.5?1:hy>.5?2:0);
        for(int i=0;i<4;i++) if(((next^hat)&(1<<i))!=0) {
            int src=11+i;boolean down=(next&(1<<i))!=0;
            queueEvent(()->keyEvent(src,down));
        }
        hat=next;
        float x=e.getAxisValue(MotionEvent.AXIS_X),y=e.getAxisValue(MotionEvent.AXIS_Y);
        float z=e.getAxisValue(MotionEvent.AXIS_Z),r=e.getAxisValue(MotionEvent.AXIS_RZ);
        float l=Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER),e.getAxisValue(MotionEvent.AXIS_BRAKE));
        float t=Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER),e.getAxisValue(MotionEvent.AXIS_GAS));
        queueEvent(()->sticks(x,y,z,r,l,t));
        return true;
    }

    // JNI callbacks on the overlay thread.
    public String readControlTransfer(String source) {
        return source.isEmpty()?ControlTransfers.queued(host,host.gameId):ControlTransfers.source(host,source);
    }
    public boolean queueControlTransfer(String destination,String payload) {
        return ControlTransfers.queue(host,destination.isEmpty()?host.gameId:destination,payload);
    }
    public void completeControlTransfer(String payload,String code) {
        if(saved) ControlTransfers.complete(host,host.gameId,payload,code);
    }
    public void save(String code,int theme,int options,boolean autosave) {
        saved=false;
        host.getSharedPreferences(host.gameId.toLowerCase(java.util.Locale.ROOT)+"-ui",0).edit().putInt("meter",options).apply();
        File dir=host.getExternalFilesDir(null);
        if(dir!=null) {
            try {
                GameAutosaveSettings.saveThps3(dir,code,autosave);
                saved=GameTouchTheme.write(host,host.gameId,theme);
            } catch(IOException | SecurityException ex) {
                android.util.Log.w("THXC","Could not save THPS3 settings",ex);
            }
        }
        if(!saved) post(()->Toast.makeText(host,russian?"Ошибка сохранения":"Save failed",Toast.LENGTH_SHORT).show());
    }
    public void exit() {post(() -> LauncherActivity.returnFromGame(host));}
    public void copy(String code) {
        post(()->host.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(host.gameId,code)));
    }
    public String paste() {
        ClipData data=host.getSystemService(ClipboardManager.class).getPrimaryClip();
        if(data==null || data.getItemCount()==0) return "";
        String code=String.valueOf(data.getItemAt(0).getText()).trim();
        return code.matches("THPS4-[A-Za-z0-9_+/=-]{1,400}")?code:"";
    }
}
