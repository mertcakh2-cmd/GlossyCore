package dev.glossy.core;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;

/** Runs a Java main class (extra "main", default HelloGL) inside the embedded JVM, with our window, GL and touch bridge. */
public class JvmGlActivity extends Activity implements SurfaceHolder.Callback {
    private TextView info;
    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private volatile String jvmResult = "";
    private Thread worker;
    private JavaRuntime rt;
    private String mainClass = "HelloGL";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String m = getIntent().getStringExtra("main");
        if (m != null) mainClass = m;
        FrameLayout root = new FrameLayout(this);
        SurfaceView sv = new SurfaceView(this);
        sv.getHolder().addCallback(this);
        sv.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                int idx = e.getActionIndex();
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                    case MotionEvent.ACTION_POINTER_DOWN:
                        Native.pushTouch(0, e.getPointerId(idx), (int) e.getX(idx), (int) e.getY(idx));
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_POINTER_UP:
                        Native.pushTouch(1, e.getPointerId(idx), (int) e.getX(idx), (int) e.getY(idx));
                        break;
                    case MotionEvent.ACTION_MOVE:
                        for (int i = 0; i < e.getPointerCount(); i++)
                            Native.pushTouch(2, e.getPointerId(i), (int) e.getX(i), (int) e.getY(i));
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        Native.pushTouch(3, 0, 0, 0);
                        break;
                    default:
                        break;
                }
                return true;
            }
        });
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        info = new TextView(this);
        info.setTextColor(0xFFFFFFFF);
        info.setTypeface(Typeface.MONOSPACE);
        info.setTextSize(11);
        info.setBackgroundColor(0x99000000);
        info.setPadding(16, 16, 16, 16);
        root.addView(info, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        setContentView(root);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        rt = new JavaRuntime(this);
        if (!rt.installed() || rt.jdk() == null) {
            info.setText("Runtime not installed. Go back and press button 1 first.");
            return;
        }
        final String cp;
        try { cp = Jars.refresh(this, rt.home); }
        catch (Exception e) { info.setText("Could not copy jars: " + e); return; }
        Native.glAttach(holder.getSurface(), getApplicationInfo().nativeLibraryDir + "/libgl4es.so");
        worker = new Thread(null, new Runnable() {
            @Override public void run() {
                File marker = new File(rt.home, "inproc.marker");
                try {
                    marker.createNewFile();
                    jvmResult = Native.run(rt.home.getPath(), new File(rt.home, "load_order.txt").getPath(),
                            rt.jdk().getPath(), cp, mainClass,
                            new File(rt.home, "inproc.log").getPath(), rt.tmp.getPath(),
                            new File(rt.home, "inproc.out").getPath(), 256);
                    marker.delete();
                } catch (Throwable t) { jvmResult = "ERROR: " + t; }
            }
        }, "glossy-jvm-launch", 16L * 1024 * 1024);
        worker.start();
        running = true;
        poll();
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int hgt) { }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        running = false;
        Native.glDetach();
        try { if (worker != null) worker.join(5000); } catch (InterruptedException ignored) { }
    }

    private void poll() {
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (!running) return;
                String r = jvmResult;
                info.setText(Native.glInfo() + (r.isEmpty() ? "" : "\n--- JVM ---\n" + r));
                poll();
            }
        }, 400);
    }
}
