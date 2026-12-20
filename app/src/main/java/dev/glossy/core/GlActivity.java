package dev.glossy.core;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Stage 2: renders desktop-style OpenGL (via gl4es) on a SurfaceView. */
public class GlActivity extends Activity implements SurfaceHolder.Callback {
    private TextView info;
    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean running;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        SurfaceView sv = new SurfaceView(this);
        sv.getHolder().addCallback(this);
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        info = new TextView(this);
        info.setTextColor(0xFFFFFFFF);
        info.setTypeface(Typeface.MONOSPACE);
        info.setTextSize(11);
        info.setBackgroundColor(0x99000000);
        info.setPadding(16, 16, 16, 16);
        info.setTextIsSelectable(true);
        root.addView(info, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        setContentView(root);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        Native.glStart(holder.getSurface(), getApplicationInfo().nativeLibraryDir + "/libgl4es.so");
        running = true;
        poll();
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int hgt) { }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        running = false;
        Native.glStop();
    }

    private void poll() {
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (!running) return;
                info.setText(Native.glInfo());
                poll();
            }
        }, 400);
    }
}
