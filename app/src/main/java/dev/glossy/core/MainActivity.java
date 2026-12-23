package dev.glossy.core;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.Arrays;

public class MainActivity extends Activity {
    private TextView logView;
    private ScrollView scroll;
    private JavaRuntime rt;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean busy;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private void log(final String s) {
        ui.post(new Runnable() {
            @Override public void run() {
                logView.append(s + "\n");
                scroll.post(new Runnable() { @Override public void run() { scroll.fullScroll(View.FOCUS_DOWN); } });
            }
        });
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFFFFF);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x33FFFFFF);
        g.setCornerRadius(dp(18));
        g.setStroke(dp(1), 0x88FFFFFF);
        b.setBackground(g);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void work(final String name, final Task t) {
        if (busy) { log("Busy – wait for the current step."); return; }
        busy = true;
        new Thread(null, new Runnable() {
            @Override public void run() {
                try { log("\n== " + name + " =="); t.run(); }
                catch (Throwable e) { log("ERROR: " + e); }
                busy = false;
            }
        }, "glossy-work", 16L * 1024 * 1024).start();
    }

    interface Task { void run() throws Exception; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        rt = new JavaRuntime(this);
        Native.setCrashFile(new java.io.File(getFilesDir(), "native_crash.txt").getPath());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(36), dp(16), dp(16));
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF0B1A2B, 0xFF1B3550}));

        TextView title = new TextView(this);
        title.setText("Glossy Core · Stage 1");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText("Boot a Java runtime inside our own app");
        sub.setTextColor(0xCCFFFFFF);
        root.addView(sub);

        root.addView(button("1. Install runtime", new View.OnClickListener() {
            @Override public void onClick(View v) { work("Install runtime", new Task() { public void run() throws Exception { rt.install(new JavaRuntime.Log() { public void log(String s) { MainActivity.this.log(s); } }); } }); }
        }));
        root.addView(button("2. Test A – run Java as a separate process", new View.OnClickListener() {
            @Override public void onClick(View v) { work("Test A", new Task() { public void run() throws Exception {
                if (!rt.installed()) { log("Install the runtime first."); return; }
                log(rt.runProcess(Arrays.asList("-version")));
                log(rt.runProcess(Arrays.asList("-Xshare:off", "-XX:+UseSerialGC", "-Xmx256m",
                        "-Djava.io.tmpdir=" + rt.tmp, "-cp", new File(rt.home, "hello.jar").getPath(), "HelloGlossy")));
            } }); }
        }));
        root.addView(button("3. Test B – boot the JVM inside this app", new View.OnClickListener() {
            @Override public void onClick(View v) { work("Test B (in-process JVM)", new Task() { public void run() throws Exception {
                if (!rt.installed()) { log("Install the runtime first."); return; }
                log("If the app closes here, reopen it – the crash report is shown on start.");
                log(rt.runInProcess());
                log("--- Java output ---");
                log(JavaRuntime.tail(new File(rt.home, "inproc.out"), 30));
            } }); }
        }));
        root.addView(button("Show last in-app logs", new View.OnClickListener() {
            @Override public void onClick(View v) { work("Last logs", new Task() { public void run() {
                log("inproc.log:\n" + JavaRuntime.tail(new File(rt.home, "inproc.log"), 40));
                log("hs_err.log:\n" + JavaRuntime.tail(new File(rt.tmp, "hs_err.log"), 40));
            } }); }
        }));

        root.addView(button("4. Test C - graphics bridge (gl4es)", new View.OnClickListener() { @Override public void onClick(View v) { startActivity(new android.content.Intent(MainActivity.this, GlActivity.class)); } }));
        root.addView(button("5. Test D - Java draws through our own bridge", new View.OnClickListener() { @Override public void onClick(View v) { startActivity(new android.content.Intent(MainActivity.this, JvmGlActivity.class)); } }));
        root.addView(button("6. Test E - LWJGL2-compatible layer", new View.OnClickListener() { @Override public void onClick(View v) { startActivity(new android.content.Intent(MainActivity.this, JvmGlActivity.class).putExtra("main", "Lwjgl2Test")); } }));
        root.addView(button("7. Download Minecraft 1.12.2", new View.OnClickListener() { @Override public void onClick(View v) { work("Download Minecraft", new Task() { public void run() throws Exception { if (!rt.installed()) { log("Install the runtime first (button 1)."); return; } new McInstaller(rt.home).install(new McInstaller.Log() { public void log(String s) { MainActivity.this.log(s); } }); } }); } }));
        root.addView(button("8. Test F - Play Minecraft 1.12.2", new View.OnClickListener() { @Override public void onClick(View v) { if (!new McInstaller(rt.home).ready()) { log("Press button 7 first."); return; } startActivity(new android.content.Intent(MainActivity.this, JvmGlActivity.class).putExtra("main", "mc")); } }));
        scroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTextColor(0xFFE8F4FF);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(12);
        logView.setTextIsSelectable(true);
        logView.setPadding(dp(8), dp(8), dp(8), dp(8));
        scroll.addView(logView);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        slp.topMargin = dp(12);
        root.addView(scroll, slp);
        setContentView(root);

        log("Device: " + Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ") · ABIs " + Arrays.toString(Build.SUPPORTED_ABIS));
        log("Runtime installed: " + rt.installed());
        { java.io.File cf = new java.io.File(getFilesDir(), "native_crash.txt"); if (cf.exists() && cf.length() > 0) { log("NATIVE FAULT from the last run:"); log(JavaRuntime.tail(cf, 40)); } cf.delete(); }

        File marker = new File(rt.home, "inproc.marker");
        if (marker.exists()) {
            marker.delete();
            log("\nWARNING: the last in-app JVM run did not finish (the app was killed).");
            log("inproc.log:\n" + JavaRuntime.tail(new File(rt.home, "inproc.log"), 30));
            log("hs_err.log:\n" + JavaRuntime.tail(new File(rt.tmp, "hs_err.log"), 30));
        }
    }
}
