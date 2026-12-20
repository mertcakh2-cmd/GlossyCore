package dev.glossy.core;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** On-screen controls: joystick (WASD + sprint), jump, sneak, hit, use, menu keys and a hotbar row. */
final class McControls {
    static final int K_ESC = 0x01, K_1 = 0x02, K_Q = 0x10, K_W = 0x11, K_E = 0x12, K_T = 0x14, K_LCTRL = 0x1D,
            K_A = 0x1E, K_S = 0x1F, K_D = 0x20, K_LSHIFT = 0x2A, K_SPACE = 0x39, K_F5 = 0x3F;

    interface Act { void on(boolean down); }

    private McControls() { }

    static void key(int code, boolean down, int ch) { Native.pushTouch(down ? 10 : 11, code, ch, 0); }
    static void mouse(int button, boolean down) { Native.pushTouch(down ? 12 : 13, button, 0, 0); }

    private static int dp(Context c, float v) { return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f); }

    private static Act keyAct(final int code, final int ch) {
        return new Act() { @Override public void on(boolean d) { key(code, d, ch); } };
    }

    private static Act mouseAct(final int b) {
        return new Act() { @Override public void on(boolean d) { mouse(b, d); } };
    }

    static final class Stick extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float kx, ky;
        private boolean f, b, l, r, sprint;

        Stick(Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(4f);
            ring.setColor(0x99FFFFFF);
            fill.setColor(0x33FFFFFF);
            knob.setColor(0xAAFFFFFF);
        }

        @Override protected void onDraw(Canvas cv) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, rad = Math.min(cx, cy) - 4f;
            cv.drawCircle(cx, cy, rad, fill);
            cv.drawCircle(cx, cy, rad, ring);
            cv.drawCircle(cx + kx, cy + ky, rad * 0.38f, knob);
        }

        private void set(boolean nf, boolean nb, boolean nl, boolean nr, boolean ns) {
            if (nf != f) key(K_W, nf, 0);
            if (nb != b) key(K_S, nb, 0);
            if (nl != l) key(K_A, nl, 0);
            if (nr != r) key(K_D, nr, 0);
            if (ns != sprint) key(K_LCTRL, ns, 0);
            f = nf; b = nb; l = nl; r = nr; sprint = ns;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, rad = Math.min(cx, cy) - 4f;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - cx, dy = e.getY() - cy;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                float cl = Math.min(len, rad);
                if (len > 0f) { kx = dx / len * cl; ky = dy / len * cl; }
                float dz = rad * 0.28f;
                set(dy < -dz, dy > dz, dx < -dz, dx > dz, dy < -rad * 0.9f);
                invalidate();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                kx = 0f; ky = 0f;
                set(false, false, false, false, false);
                invalidate();
            }
            return true;
        }
    }

    private static TextView hold(Context c, String label, final Act act) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(13);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x44FFFFFF);
        g.setCornerRadius(dp(c, 14));
        g.setStroke(dp(c, 1), 0x99FFFFFF);
        t.setBackground(g);
        t.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) { act.on(true); v.setAlpha(0.6f); }
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { act.on(false); v.setAlpha(1f); }
                return true;
            }
        });
        return t;
    }

    private static void place(FrameLayout box, View v, int w, int h, int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, gravity);
        lp.setMargins(l, t, r, b);
        box.addView(v, lp);
    }

    static void build(Activity a, FrameLayout root) {
        FrameLayout box = new FrameLayout(a);
        root.addView(box, new FrameLayout.LayoutParams(-1, -1));
        int g = Gravity.BOTTOM | Gravity.END;
        int top = Gravity.TOP | Gravity.END;
        place(box, new Stick(a), dp(a, 170), dp(a, 170), Gravity.BOTTOM | Gravity.START, dp(a, 20), 0, 0, dp(a, 70));
        place(box, hold(a, "JUMP", keyAct(K_SPACE, 32)), dp(a, 92), dp(a, 92), g, 0, 0, dp(a, 24), dp(a, 70));
        place(box, hold(a, "HIT", mouseAct(0)), dp(a, 84), dp(a, 84), g, 0, 0, dp(a, 130), dp(a, 96));
        place(box, hold(a, "USE", mouseAct(1)), dp(a, 84), dp(a, 84), g, 0, 0, dp(a, 34), dp(a, 170));
        place(box, hold(a, "SNEAK", keyAct(K_LSHIFT, 0)), dp(a, 76), dp(a, 60), g, 0, 0, dp(a, 130), dp(a, 190));
        place(box, hold(a, "ESC", keyAct(K_ESC, 0)), dp(a, 60), dp(a, 44), top, 0, dp(a, 12), dp(a, 12), 0);
        place(box, hold(a, "INV", keyAct(K_E, 'e')), dp(a, 60), dp(a, 44), top, 0, dp(a, 12), dp(a, 78), 0);
        place(box, hold(a, "DROP", keyAct(K_Q, 'q')), dp(a, 60), dp(a, 44), top, 0, dp(a, 12), dp(a, 144), 0);
        place(box, hold(a, "CHAT", keyAct(K_T, 't')), dp(a, 60), dp(a, 44), top, 0, dp(a, 12), dp(a, 210), 0);
        place(box, hold(a, "F5", keyAct(K_F5, 0)), dp(a, 60), dp(a, 44), top, 0, dp(a, 12), dp(a, 276), 0);
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 9; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 40));
            lp.setMargins(dp(a, 2), 0, dp(a, 2), 0);
            bar.addView(hold(a, String.valueOf(i + 1), keyAct(K_1 + i, '1' + i)), lp);
        }
        place(box, bar, -2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0, 0, dp(a, 6));
    }
}
