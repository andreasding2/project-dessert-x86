package org.dessert86.updater.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Small MD3-style charts for the dashboard: a circular gauge (RAM), a linear usage bar (storage), the last minute as a line, the cores, and a
 * sound preset. The gauge and the bar follow the M3 Expressive
 * progress indicators: rounded ends, a gap between the used part and the track, primary color (error from 90% up), and they move
 * to a new value with the emphasized easing. A legend row (dot, label, value) goes with them.
 */
public final class Charts {
    private Charts() {}

    /** At or above this share the used part turns to the error color. */
    public static final float HIGH = 0.9f;

    private static float sp(Context c, float v) {
        return android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, c.getResources().getDisplayMetrics());
    }

    private static int usedColor(Context c, float f, int accent) {
        return f >= HIGH ? M3Theme.error(c) : accent;
    }

    /** Animates from the shown value to the new one (600ms, emphasized), or jumps when nothing was shown yet. */
    private abstract static class Animated extends View {
        float shown = -1f;
        private ValueAnimator an;

        Animated(Context c) { super(c); }

        public void setValue(float f) {
            f = Math.max(0f, Math.min(1f, f));
            if (an != null) an.cancel();
            if (shown < 0f || !isAttachedToWindow()) { shown = f; invalidate(); return; }
            if (Math.abs(f - shown) < 0.002f) return;
            an = ValueAnimator.ofFloat(shown, f);
            an.setDuration(600);
            an.setInterpolator(M3.EMPHASIZED);
            an.addUpdateListener(v -> { shown = (float) v.getAnimatedValue(); invalidate(); });
            an.start();
        }
    }

    /** A circular gauge: a 12dp ring with the share in the middle (headlineSmall) and a label under it. */
    public static final class Ring extends Animated {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), used = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private final float stroke, gapPx;
        private final int accent;
        private String label = "";

        public Ring(Context c, String label, int accent, int container) {
            super(c);
            this.accent = accent;
            this.label = label;
            stroke = M3.dp(c, 12);
            gapPx = M3.dp(c, 4);
            for (Paint p : new Paint[] {track, used}) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(stroke);
                p.setStrokeCap(Paint.Cap.ROUND);
            }
            track.setColor(container);
            big.setColor(accent);
            big.setTextAlign(Paint.Align.CENTER);
            big.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
            big.setTextSize(sp(c, 24));
            small.setColor(M3Theme.onSurfaceVariant(c));
            small.setTextAlign(Paint.Align.CENTER);
            small.setTextSize(sp(c, 12));
            small.setLetterSpacing(0.4f / 12);
            setLayoutParams(new LinearLayout.LayoutParams(M3.dp(c, 112), M3.dp(c, 112)));
        }

        public void setLabel(String s) { if (!s.equals(label)) { label = s; invalidate(); } }

        @Override
        protected void onDraw(Canvas cv) {
            float f = Math.max(0f, shown);
            float s = Math.min(getWidth(), getHeight()), half = stroke / 2f;
            float left = (getWidth() - s) / 2f, top = (getHeight() - s) / 2f;
            oval.set(left + half, top + half, left + s - half, top + s - half);
            float sweep = 360f * f;
            used.setColor(usedColor(getContext(), f, accent));
            // round caps reach half the stroke past each arc end: offset the track by the 4dp gap plus both caps, on both sides
            float radius = oval.width() / 2f;
            float off = (float) Math.toDegrees((gapPx + stroke) / radius);
            if (f <= 0.001f) {
                cv.drawArc(oval, 0, 360, false, track);
            } else if (f >= 0.999f) {
                cv.drawArc(oval, 0, 360, false, used);
            } else {
                float trackSweep = 360f - sweep - 2 * off;
                if (trackSweep > 0) cv.drawArc(oval, -90f + sweep + off, trackSweep, false, track);
                cv.drawArc(oval, -90f, Math.max(0.1f, sweep), false, used);
            }
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            cv.drawText(Math.round(f * 100) + "%", cx, cy + big.getTextSize() * 0.2f, big);
            cv.drawText(label, cx, cy + big.getTextSize() * 0.2f + small.getTextSize() * 1.5f, small);
        }
    }

    /** A linear usage bar, 12dp tall: the used part, a 4dp gap, the track, and a stop dot at the end. */
    public static final class Bar extends Animated {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), used = new Paint(Paint.ANTI_ALIAS_FLAG),
                stop = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float h, gap, dot;
        private final int accent;

        public Bar(Context c, int accent, int container) {
            super(c);
            this.accent = accent;
            h = M3.dp(c, 12);
            gap = M3.dp(c, 4);
            dot = M3.dp(c, 4);
            track.setColor(container);
            setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) h));
        }

        @Override
        protected void onMeasure(int w, int hs) {
            setMeasuredDimension(MeasureSpec.getSize(w), (int) h);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float f = Math.max(0f, shown), w = getWidth(), rad = h / 2f;
            float end = f * w;
            int col = usedColor(getContext(), f, accent);
            used.setColor(col);
            stop.setColor(col);
            if (f >= 0.999f) {
                r.set(0, 0, w, h);
                cv.drawRoundRect(r, rad, rad, used);
                return;
            }
            float tStart = f <= 0.001f ? 0 : Math.max(end + gap, h + gap);
            r.set(tStart, 0, w, h);
            if (r.width() > 0) cv.drawRoundRect(r, rad, rad, track);
            if (f > 0.001f) {
                r.set(0, 0, Math.max(end, h), h);
                cv.drawRoundRect(r, rad, rad, used);
            }
            float sx = w - rad;
            if (sx - dot > tStart) cv.drawCircle(sx, h / 2f, dot / 2f, stop);
        }
    }

    /** The last minute of a share (0-1) as a filled line, newest at the right. The caller keeps the values; -1 = no value yet. */
    public static final class Line extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                end = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint();
        private final Path p = new Path(), area = new Path();
        private final int accent;
        private final boolean lines;
        private float[] v = new float[0];

        public Line(Context c, int accent, int heightDp) {
            super(c);
            lines = heightDp >= 40;
            this.accent = accent;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(M3.dp(c, 2));
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(accent);
            end.setColor(accent);
            grid.setColor(M3.alpha(M3Theme.outline(c), 0.25f));
            grid.setStrokeWidth(Math.max(1, M3.dp(c, 1)));
            setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(c, heightDp)));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);   // the number beside it says it
        }

        public void set(float[] values) { v = values; invalidate(); }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            fill.setShader(new LinearGradient(0, 0, 0, h, M3.alpha(accent, 0.35f), M3.alpha(accent, 0.03f), Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float in = M3.dp(getContext(), 4), w = getWidth() - 2 * in, h = getHeight() - 2 * in;
            if (lines) for (int i = 0; i <= 2; i++) cv.drawLine(in, in + h * i / 2f, in + w, in + h * i / 2f, grid);
            p.reset();
            float x0 = 0, px = 0, py = 0;
            boolean on = false;
            for (int i = 0; i < v.length; i++) {
                if (v[i] < 0) continue;
                float x = in + (v.length < 2 ? w : w * i / (v.length - 1)), y = in + h * (1 - Math.min(1f, v[i]));
                if (!on) { p.moveTo(x, y); x0 = x; on = true; }
                else p.cubicTo((px + x) / 2, py, (px + x) / 2, y, x, y);
                px = x;
                py = y;
            }
            if (!on) return;
            area.set(p);
            area.lineTo(px, in + h);
            area.lineTo(x0, in + h);
            area.close();
            cv.drawPath(area, fill);
            cv.drawPath(p, line);
            cv.drawCircle(px, py, in * 0.9f, end);
        }
    }

    /** One small upright bar for each core, in as many rows as they need. */
    public static final class Cores extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), used = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final int accent;
        private float[] v = new float[0];

        public Cores(Context c, int accent, int container) {
            super(c);
            this.accent = accent;
            track.setColor(container);
            text.setColor(M3Theme.onSurfaceVariant(c));
            text.setTextSize(sp(c, 11));
            text.setTextAlign(Paint.Align.CENTER);
            setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        public void set(float[] values) {
            boolean size = v.length != values.length;
            v = values;
            if (size) requestLayout();
            invalidate();
        }

        private int columns(float w) { return Math.max(1, Math.min(Math.max(1, v.length), (int) (w / M3.dp(getContext(), 28)))); }

        private float row() { return M3.dp(getContext(), 44) + text.getTextSize() * 1.6f; }

        @Override
        protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w), cols = columns(width);
            setMeasuredDimension(width, (int) Math.ceil(row() * ((v.length + cols - 1) / cols)));
        }

        @Override
        protected void onDraw(Canvas cv) {
            int cols = columns(getWidth());
            float cell = getWidth() / (float) cols, bar = M3.dp(getContext(), 40), bw = Math.min(cell * 0.55f, M3.dp(getContext(), 20)), rad = M3.dp(getContext(), 4);
            for (int i = 0; i < v.length; i++) {
                float cx = cell * (i % cols) + cell / 2, top = row() * (i / cols);
                r.set(cx - bw / 2, top, cx + bw / 2, top + bar);
                cv.drawRoundRect(r, rad, rad, track);
                float f = Math.max(0.04f, Math.min(1f, v[i]));
                r.top = top + bar * (1 - f);
                used.setColor(accent);   // (a busy core is no fault)
                cv.drawRoundRect(r, Math.min(rad, r.height() / 2), Math.min(rad, r.height() / 2), used);
                cv.drawText(String.valueOf(i + 1), cx, top + bar + text.getTextSize() * 1.2f, text);
            }
        }
    }

    /** A sound preset: a bar for each frequency (up = louder, down = softer, +-12 dB) and the line through them. Moves to a new preset. */
    public static final class Equalizer extends View {
        private static final float MAX = 12f;
        private static final String[] SCALE = {"+12 dB", "+6 dB", "0 dB", "−6 dB", "−12 dB"};
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), back = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
                text = new Paint(Paint.ANTI_ALIAS_FLAG), zero = new Paint();
        private final RectF r = new RectF();
        private final Path p = new Path();
        private final String[] labels;
        private float[] shown, from, to;
        private ValueAnimator an;

        public Equalizer(Context c, int[] hz, int accent, int container) {
            super(c);
            labels = new String[hz.length];
            for (int i = 0; i < hz.length; i++) labels[i] = hz[i] >= 1000 ? hz[i] / 1000 + "k" : String.valueOf(hz[i]);
            shown = new float[hz.length];
            to = shown.clone();
            back.setColor(M3.alpha(container, M3Theme.isDark(c) ? 0.55f : 0.75f));
            line.setColor(M3Theme.isDark(c) ? 0xFFFF8A7A : 0xFFD9483B);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeWidth(M3.dp(c, 2));
            zero.setColor(M3.alpha(accent, 0.22f));
            zero.setStrokeWidth(Math.max(1, M3.dp(c, 1)));
            text.setColor(M3Theme.onSurfaceVariant(c));
            text.setTextSize(sp(c, 11));
            setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(c, 172)));
        }

        public void set(float[] db, boolean animate) {
            if (an != null) an.cancel();
            to = db.clone();
            if (!animate || !isAttachedToWindow()) { shown = to; invalidate(); return; }
            from = shown.clone();
            an = ValueAnimator.ofFloat(0f, 1f);
            an.setDuration(500);
            an.setInterpolator(M3.EMPHASIZED);
            an.addUpdateListener(x -> {
                float f = (float) x.getAnimatedValue();
                float[] n = new float[to.length];
                for (int i = 0; i < n.length; i++) n[i] = from[i] + (to[i] - from[i]) * f;
                shown = n;
                invalidate();
            });
            an.start();
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            bar.setShader(new LinearGradient(0, 0, 0, h, 0xFFFFB650, 0xFFFF6B6B, Shader.TileMode.CLAMP));
        }

        /** Bars from the lower edge, as on a hi-fi: half full is 0 dB, the sound left as it is. */
        @Override
        protected void onDraw(Canvas cv) {
            float t = text.getTextSize(), left = text.measureText("+12 dB") + M3.dp(getContext(), 8), top = t * 0.6f, h = getHeight() - top - t * 1.9f;
            float cell = (getWidth() - left) / shown.length, bw = Math.min(cell * 0.62f, M3.dp(getContext(), 26)), rad = M3.dp(getContext(), 5);
            text.setTextAlign(Paint.Align.RIGHT);
            for (int i = 0; i < SCALE.length; i++) {
                float y = top + h * i / (SCALE.length - 1);
                cv.drawText(SCALE[i], left - M3.dp(getContext(), 8), y + t * 0.36f, text);
                cv.drawLine(left, y, getWidth(), y, zero);
            }
            text.setTextAlign(Paint.Align.CENTER);
            p.reset();
            float px = 0, py = 0;
            for (int i = 0; i < shown.length; i++) {
                float cx = left + cell * i + cell / 2, y = top + h / 2 - Math.max(-MAX, Math.min(MAX, shown[i])) / MAX * h / 2;
                r.set(cx - bw / 2, top, cx + bw / 2, top + h);
                cv.drawRoundRect(r, rad, rad, back);
                r.top = Math.min(y, top + h - rad);
                cv.drawRoundRect(r, rad, rad, bar);
                cv.drawText(labels[i], cx, getHeight() - t * 0.4f, text);
                if (i == 0) p.moveTo(cx, y); else p.cubicTo((px + cx) / 2, py, (px + cx) / 2, y, cx, y);
                px = cx;
                py = y;
            }
            cv.drawPath(p, line);
        }
    }

    /** The picture of the battery at the end of its panel: rings, and a battery that is as full as the real one. */
    public static final class Battery extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final int accent;
        private float f;

        public Battery(Context c, int accent) {
            super(c);
            this.accent = accent;
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(M3.dp(c, 2));
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(M3.dp(c, 3));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        public void set(float share) { if (share != f) { f = share; invalidate(); } }

        @Override
        protected void onDraw(Canvas cv) {
            int col = f <= 0.15f ? M3Theme.error(getContext()) : accent;
            float d = M3.dp(getContext(), 1), cx = getWidth() / 2f, cy = getHeight() / 2f, w = 27 * d, h = 15 * d;
            for (int i = 0; i < 3; i++) {
                ring.setColor(M3.alpha(col, 0.34f - 0.1f * i));
                cv.drawCircle(cx, cy, (35 + 8 * i) * d, ring);
            }
            edge.setColor(col);
            fill.setColor(col);
            r.set(cx - w, cy - h, cx + w, cy + h);
            cv.drawRoundRect(r, 6 * d, 6 * d, edge);
            r.set(cx + w + 3 * d, cy - 5 * d, cx + w + 6 * d, cy + 5 * d);
            cv.drawRoundRect(r, 1.5f * d, 1.5f * d, fill);
            float full = 2 * w - 8 * d;
            r.set(cx - w + 4 * d, cy - h + 4 * d, cx - w + 4 * d + Math.max(3 * d, full * f), cy + h - 4 * d);
            cv.drawRoundRect(r, 3 * d, 3 * d, fill);
        }
    }

    /** A legend line: an 8dp dot (none when dotColor is 0), the label in onSurfaceVariant, and the value (titleSmall) at the end. */
    public static final class Legend {
        public final LinearLayout view;
        public final TextView value;

        public Legend(Context c, int dotColor, String label) {
            view = new LinearLayout(c);
            view.setOrientation(LinearLayout.HORIZONTAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(0, M3.dp(c, 4), 0, M3.dp(c, 4));
            View d = new View(c);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(dotColor);
            d.setBackground(dotColor == 0 ? null : g);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(M3.dp(c, 8), M3.dp(c, 8));
            dlp.setMarginEnd(M3.dp(c, 8));
            view.addView(d, dlp);
            TextView l = M3.body(c, label);
            l.setTextColor(M3Theme.onSurfaceVariant(c));
            view.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            value = M3.titleSmall(c, "");
            view.addView(value);
        }
    }
}
