package com.snesrecomp.supermetroid;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * On-screen SNES pad drawn over the game.
 *
 * The pressed buttons go to the native host as one SNES pad word through
 * snesrecomp_android_input() (runner/src/desktop/android_host.c), which the
 * host ORs with keyboard and controller input. Multi-touch: every pointer
 * presses what it is over and can slide between buttons. A touch between two
 * face buttons presses both (B+Y to run and shoot, B+A to jump and dash).
 */
public class TouchControlsView extends View {
    // SNES pad bits as the host lays them out (SetPadButtonOrFallthrough).
    static final int BTN_B = 1 << 0;
    static final int BTN_Y = 1 << 1;
    static final int BTN_SELECT = 1 << 2;
    static final int BTN_START = 1 << 3;
    static final int BTN_UP = 1 << 4;
    static final int BTN_DOWN = 1 << 5;
    static final int BTN_LEFT = 1 << 6;
    static final int BTN_RIGHT = 1 << 7;
    static final int BTN_A = 1 << 8;
    static final int BTN_X = 1 << 9;
    static final int BTN_L = 1 << 10;
    static final int BTN_R = 1 << 11;

    private static final int MAX_POINTERS = 10;

    /** Implemented in src/platform/android/sm_android_jni.c. */
    private static native void nativeSetButtons(int buttons);

    private static final class Button {
        final int bit;
        final String label;
        final boolean round;
        final RectF bounds = new RectF();
        float cx, cy, radius;

        Button(int bit, String label, boolean round) {
            this.bit = bit;
            this.label = label;
            this.round = round;
        }
    }

    private final Button[] face = {
        new Button(BTN_A, "A", true), new Button(BTN_B, "B", true),
        new Button(BTN_X, "X", true), new Button(BTN_Y, "Y", true),
    };
    private final Button[] pills = {
        new Button(BTN_L, "L", false), new Button(BTN_R, "R", false),
        new Button(BTN_SELECT, "SELECT", false), new Button(BTN_START, "START", false),
    };

    private float dpadCx, dpadCy, dpadRadius;
    private final int[] pointerMask = new int[MAX_POINTERS];
    private final int[] pointerId = new int[MAX_POINTERS];
    private int sentMask = -1;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressedFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TouchControlsView(Context context) {
        super(context);
        float density = getResources().getDisplayMetrics().density;
        fill.setColor(Color.argb(60, 255, 255, 255));
        pressedFill.setColor(Color.argb(140, 255, 255, 255));
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.5f * density);
        stroke.setColor(Color.argb(130, 255, 255, 255));
        text.setColor(Color.argb(190, 255, 255, 255));
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        for (int i = 0; i < MAX_POINTERS; i++) {
            pointerId[i] = -1;
        }
        setHapticFeedbackEnabled(true);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        float unit = Math.min(w, h) / 12f;      // ~ a thumb's width on a phone
        float margin = unit * 0.6f;

        dpadRadius = unit * 2.3f;
        dpadCx = margin + dpadRadius;
        dpadCy = h - margin - dpadRadius;

        float faceR = unit * 0.95f;
        float spread = unit * 1.55f;
        float fcx = w - margin - spread - faceR;
        float fcy = h - margin - spread - faceR;
        place(face[0], fcx + spread, fcy, faceR);   // A right
        place(face[1], fcx, fcy + spread, faceR);   // B bottom
        place(face[2], fcx, fcy - spread, faceR);   // X top
        place(face[3], fcx - spread, fcy, faceR);   // Y left

        float pillW = unit * 2.6f, pillH = unit * 1.0f;
        pills[0].bounds.set(margin, margin, margin + pillW, margin + pillH);
        pills[1].bounds.set(w - margin - pillW, margin, w - margin, margin + pillH);
        float smallW = unit * 2.2f, smallH = unit * 0.75f, gap = unit * 0.4f;
        float by = h - margin - smallH;
        pills[2].bounds.set(w / 2f - gap / 2 - smallW, by, w / 2f - gap / 2, by + smallH);
        pills[3].bounds.set(w / 2f + gap / 2, by, w / 2f + gap / 2 + smallW, by + smallH);
        text.setTextSize(unit * 0.55f);
    }

    private static void place(Button b, float cx, float cy, float r) {
        b.cx = cx;
        b.cy = cy;
        b.radius = r;
        b.bounds.set(cx - r, cy - r, cx + r, cy + r);
    }

    /** Buttons under one touch point. */
    private int hit(float x, float y) {
        int mask = 0;
        float dx = x - dpadCx, dy = y - dpadCy;
        float dist = (float) Math.hypot(dx, dy);
        if (dist < dpadRadius * 1.35f && dist > dpadRadius * 0.18f) {
            // Eight sectors: a diagonal presses both of its directions.
            double angle = Math.toDegrees(Math.atan2(-dy, dx));
            if (angle < 0) angle += 360;
            int sector = (int) Math.floor((angle + 22.5) / 45) % 8;
            final int[] sectors = {
                BTN_RIGHT, BTN_RIGHT | BTN_UP, BTN_UP, BTN_UP | BTN_LEFT,
                BTN_LEFT, BTN_LEFT | BTN_DOWN, BTN_DOWN, BTN_DOWN | BTN_RIGHT,
            };
            return sectors[sector];
        }
        for (Button b : face) {
            // Generous circles overlap between neighbours: pressing both.
            if (Math.hypot(x - b.cx, y - b.cy) < b.radius * 1.45f) {
                mask |= b.bit;
            }
        }
        if (mask != 0) {
            return mask;
        }
        for (Button b : pills) {
            RectF r = b.bounds;
            float pad = r.height() * 0.35f;
            if (x >= r.left - pad && x <= r.right + pad && y >= r.top - pad && y <= r.bottom + pad) {
                return b.bit;
            }
        }
        return 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        int index = event.getActionIndex();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < event.getPointerCount(); i++) {
                    if (action == MotionEvent.ACTION_POINTER_DOWN && i != index) {
                        continue;
                    }
                    int slot = slotFor(event.getPointerId(i));
                    if (slot >= 0) {
                        pointerMask[slot] = hit(event.getX(i), event.getY(i));
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                release(event.getPointerId(index));
                break;
            case MotionEvent.ACTION_CANCEL:
                for (int i = 0; i < MAX_POINTERS; i++) {
                    pointerId[i] = -1;
                    pointerMask[i] = 0;
                }
                break;
            default:
                return true;
        }
        publish();
        return true;
    }

    private int slotFor(int id) {
        int free = -1;
        for (int i = 0; i < MAX_POINTERS; i++) {
            if (pointerId[i] == id) return i;
            if (free < 0 && pointerId[i] == -1) free = i;
        }
        if (free >= 0) pointerId[free] = id;
        return free;
    }

    private void release(int id) {
        for (int i = 0; i < MAX_POINTERS; i++) {
            if (pointerId[i] == id) {
                pointerId[i] = -1;
                pointerMask[i] = 0;
            }
        }
    }

    private int currentMask() {
        int mask = 0;
        for (int m : pointerMask) mask |= m;
        return mask;
    }

    private void publish() {
        int mask = currentMask();
        if (mask == sentMask) return;
        if ((mask & ~Math.max(sentMask, 0)) != 0) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        }
        sentMask = mask;
        nativeSetButtons(mask);
        invalidate();
    }

    /** Lifts every touch, e.g. when the view is hidden or the app pauses. */
    void releaseAll() {
        for (int i = 0; i < MAX_POINTERS; i++) {
            pointerId[i] = -1;
            pointerMask[i] = 0;
        }
        if (sentMask != 0) {
            sentMask = 0;
            nativeSetButtons(0);
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int mask = Math.max(sentMask, 0);
        // D-pad: a ring with the pressed direction(s) highlighted.
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius, fill);
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius, stroke);
        float arm = dpadRadius * 0.62f, dot = dpadRadius * 0.26f;
        drawDir(canvas, mask, BTN_UP, dpadCx, dpadCy - arm, dot, "▲");
        drawDir(canvas, mask, BTN_DOWN, dpadCx, dpadCy + arm, dot, "▼");
        drawDir(canvas, mask, BTN_LEFT, dpadCx - arm, dpadCy, dot, "◀");
        drawDir(canvas, mask, BTN_RIGHT, dpadCx + arm, dpadCy, dot, "▶");
        for (Button b : face) {
            canvas.drawCircle(b.cx, b.cy, b.radius, (mask & b.bit) != 0 ? pressedFill : fill);
            canvas.drawCircle(b.cx, b.cy, b.radius, stroke);
            canvas.drawText(b.label, b.cx, b.cy - (text.ascent() + text.descent()) / 2, text);
        }
        for (Button b : pills) {
            float r = b.bounds.height() / 2;
            canvas.drawRoundRect(b.bounds, r, r, (mask & b.bit) != 0 ? pressedFill : fill);
            canvas.drawRoundRect(b.bounds, r, r, stroke);
            canvas.drawText(b.label, b.bounds.centerX(),
                b.bounds.centerY() - (text.ascent() + text.descent()) / 2, text);
        }
    }

    private void drawDir(Canvas canvas, int mask, int bit, float x, float y, float r, String glyph) {
        if ((mask & bit) != 0) {
            canvas.drawCircle(x, y, r, pressedFill);
        }
        canvas.drawText(glyph, x, y - (text.ascent() + text.descent()) / 2, text);
    }
}
