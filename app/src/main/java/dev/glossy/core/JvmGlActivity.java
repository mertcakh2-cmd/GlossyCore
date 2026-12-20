package dev.glossy.core;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.io.RandomAccessFile;

/**
 * Runs a Java main class (extra "main") inside the embedded JVM with our window, GL and touch bridge.
 * main = "mc" launches Minecraft 1.12.2 with on-screen controls.
 */
public class JvmGlActivity extends Activity implements SurfaceHolder.Callback {
    private TextView info;
    private SurfaceView sv;
    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private volatile String jvmResult = "";
    private Thread worker;
    private JavaRuntime rt;
    private String mainClass = "HelloGL";
    private boolean mc;
    private boolean showLog = true;
    private int fixedW, fixedH;

    private float sx() { return (mc && sv.getWidth() > 0) ? (float) fixedW / sv.getWidth() : 1f; }
    private float sy() { return (mc && sv.getHeight() > 0) ? (float) fixedH / sv.getHeight() : 1f; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String m = getIntent().getStringExtra("main");
        if ("mc".equals(m)) { mc = true; mainClass = "net/minecraft/client/main/Main"; }
        else if (m != null) mainClass = m;
        if (mc) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);

        FrameLayout root = new FrameLayout(this);
        sv = new SurfaceView(this);
        if (mc) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            fixedW = Math.max(dm.widthPixels, dm.heightPixels) / 2;
            fixedH = Math.min(dm.widthPixels, dm.heightPixels) / 2;
            sv.getHolder().setFixedSize(fixedW, fixedH);
        }
        sv.getHolder().addCallback(this);
        sv.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                int idx = e.getActionIndex();
                float fx = sx(), fy = sy();
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                    case MotionEvent.ACTION_POINTER_DOWN:
                        Native.pushTouch(0, e.getPointerId(idx), (int) (e.getX(idx) * fx), (int) (e.getY(idx) * fy));
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_POINTER_UP:
                        Native.pushTouch(1, e.getPointerId(idx), (int) (e.getX(idx) * fx), (int) (e.getY(idx) * fy));
                        break;
                    case MotionEvent.ACTION_MOVE:
                        for (int i = 0; i < e.getPointerCount(); i++)
                            Native.pushTouch(2, e.getPointerId(i), (int) (e.getX(i) * fx), (int) (e.getY(i) * fy));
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
        if (mc) McControls.build(this, root);

        info = new TextView(this);
        info.setTextColor(0xFFFFFFFF);
        info.setTypeface(Typeface.MONOSPACE);
        info.setTextSize(mc ? 9 : 11);
        info.setBackgroundColor(0x77000000);
        info.setPadding(12, 8, 12, 8);
        info.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showLog = !showLog; }
        });
        root.addView(info, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        setContentView(root);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && mc) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override public void onBackPressed() {
        if (mc) {
            McControls.key(McControls.K_ESC, true, 0);
            McControls.key(McControls.K_ESC, false, 0);
        } else {
            super.onBackPressed();
        }
    }

    /** Returns {classpath, main class, args, jvm options, heap MB} or null after showing an error. */
    private String[] prepare() {
        try {
            String[] jars = Jars.refresh(this, rt.home);
            if (!mc) return new String[]{jars[0] + ":" + jars[1], mainClass, "", "", "256"};
            if (Native.jvmUsed) {
                info.setText("Restart the app first: the embedded JVM can only be created once per launch.");
                return null;
            }
            McInstaller mi = new McInstaller(rt.home);
            if (!mi.ready()) { info.setText("Minecraft isn't downloaded yet. Go back and press button 7."); return null; }
            String[] sp = mi.spec("Player", fixedW, fixedH);
            String opts = "-Djava.awt.headless=true\n-Dfile.encoding=UTF-8\n-Dminecraft.launcher.brand=glossy\n"
                    + "-Dminecraft.launcher.version=0.5\n-Xss2m";
            return new String[]{jars[0] + ":" + sp[0], sp[1], sp[2], opts, "2048"};
        } catch (Exception e) {
            info.setText("Could not prepare launch: " + e);
            return null;
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        rt = new JavaRuntime(this);
        if (!rt.installed() || rt.jdk() == null) {
            info.setText("Runtime not installed. Go back and press button 1 first.");
            return;
        }
        final String[] j = prepare();
        if (j == null) return;
        Native.glAttach(holder.getSurface(), getApplicationInfo().nativeLibraryDir + "/libgl4es.so");
        Native.jvmUsed = true;
        worker = new Thread(null, new Runnable() {
            @Override public void run() {
                File marker = new File(rt.home, "inproc.marker");
                try {
                    marker.createNewFile();
                    jvmResult = Native.run(rt.home.getPath(), new File(rt.home, "load_order.txt").getPath(),
                            rt.jdk().getPath(), j[0], j[1],
                            new File(rt.home, "inproc.log").getPath(), rt.tmp.getPath(),
                            new File(rt.home, "inproc.out").getPath(), Integer.parseInt(j[4]), j[2], j[3]);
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

    private static String tail(File f, int bytes) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            long start = Math.max(0, len - bytes);
            r.seek(start);
            byte[] b = new byte[(int) (len - start)];
            r.readFully(b);
            String s = new String(b, "UTF-8");
            int i = s.indexOf('\n');
            return (start > 0 && i >= 0) ? s.substring(i + 1) : s;
        } catch (Exception e) { return ""; }
    }

    private void poll() {
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (!running) return;
                String r = jvmResult;
                StringBuilder sb = new StringBuilder(Native.glInfo());
                if (!r.isEmpty()) sb.append("\n--- JVM ---\n").append(r);
                if (mc && showLog) sb.append("\n--- game log (tap here to hide) ---\n").append(tail(new File(rt.home, "inproc.log"), 1400));
                info.setText(sb.toString());
                poll();
            }
        }, 500);
    }
}
