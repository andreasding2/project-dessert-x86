package org.dessert86.updater.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.TextView;

/**
 * The bar with the names of the pages that floats over the bottom of a Pager, like frosted glass: the page behind it shows through, blurred
 * (Android 12 and newer; before that the bar is almost solid). The highlight follows the finger while a page is dragged.
 */
public final class FloatingBar extends ViewGroup {
    static final int HEIGHT = 64, MARGIN = 16;   // dp
    private static final int INSET = 5, WIDTH = 380;

    private final Pager pager;
    private final Item[] items;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RenderNode glass;
    private final int blur, tint, highlight, rim;
    private View under;
    private Drawable back;

    public FloatingBar(Context c, Pager p, String[] names, int[] icons) {
        super(c);
        pager = p;
        boolean dark = M3Theme.isDark(c);
        blur = M3.dp(c, 20);
        tint = M3Theme.surfaceContainerHigh(c) & 0xffffff;
        highlight = M3Theme.onSurface(c) & 0xffffff | (dark ? 0x2e000000 : 0x1f000000);
        rim = dark ? 0x38ffffff : 0xb3ffffff;
        if (Build.VERSION.SDK_INT >= 31) {
            glass = new RenderNode("glass");
            glass.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP));
        } else glass = null;
        setWillNotDraw(false);
        setClickable(true);   // nothing behind the bar is pressed through it
        setFocusable(false);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);   // as the pages
        setElevation(M3.dp(c, 6));
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius()); }
        });
        items = new Item[names.length];
        for (int i = 0; i < names.length; i++) {
            final int n = i;
            items[i] = new Item(c, names[i], icons[i]);
            items[i].setOnClickListener(v -> pager.go(n));
            addView(items[i]);
        }
        select(p.page());
    }

    private float radius() { return M3.dp(getContext(), 24); }

    public void select(int page) {
        for (int i = 0; i < items.length; i++) items[i].setSelected(i == page);
        invalidate();
    }

    /** A red dot on a page's icon (what: said by TalkBack), or none when what is null. */
    public void dot(int page, String what) { items[page].dot(what); }

    /** What is drawn behind the pages, and the view that has it. */
    void behind(View v, Drawable d) {
        under = v;
        back = d;
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = Math.min(M3.dp(getContext(), WIDTH), MeasureSpec.getSize(w)), height = M3.dp(getContext(), HEIGHT), in = M3.dp(getContext(), INSET);
        setMeasuredDimension(width, height);
        for (Item i : items) i.measure(MeasureSpec.makeMeasureSpec((width - 2 * in) / items.length, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height - 2 * in, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int in = M3.dp(getContext(), INSET);
        for (int i = 0; i < items.length; i++) {
            int x = in + i * items[i].getMeasuredWidth();
            items[i].layout(x, in, x + items[i].getMeasuredWidth(), in + items[i].getMeasuredHeight());
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        boolean see = Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated();
        if (see) {
            glass.setPosition(-blur, -blur, w + blur, h + blur);
            RecordingCanvas r = glass.beginRecording();
            try {
                r.translate(blur, blur);
                if (back != null) {
                    int[] me = new int[2], it = new int[2];
                    getLocationInWindow(me);
                    under.getLocationInWindow(it);
                    r.translate(it[0] - me[0], it[1] - me[1]);
                    back.draw(r);
                    r.translate(me[0] - it[0], me[1] - it[1]);
                }
                r.translate(pager.getLeft() - getLeft() - pager.getScrollX(), pager.getTop() - getTop());
                pager.draw(r);
            } finally {
                glass.endRecording();
            }
            canvas.drawRenderNode(glass);
        }
        canvas.drawColor(tint | (see ? 0x99000000 : 0xf5000000));
        float at = pager.getWidth() == 0 ? pager.page() : pager.getScrollX() / (float) pager.getWidth();
        int in = M3.dp(getContext(), INSET);
        float x = in + at * items[0].getWidth();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(highlight);
        canvas.drawRoundRect(x, in, x + items[0].getWidth(), h - in, radius() - in, radius() - in, paint);
        float line = Math.max(1, M3.dp(getContext(), 1));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(line);
        paint.setColor(rim);
        canvas.drawRoundRect(line / 2, line / 2, w - line / 2, h - line / 2, radius(), radius(), paint);
    }

    /** An icon over its name. */
    private final class Item extends TextView {
        private final String name;
        private boolean dot;

        Item(Context c, String name, int icon) {
            super(c);
            this.name = name;
            int ink = M3Theme.onSurface(c), size = M3.dp(c, 24);
            Drawable d = c.getDrawable(icon).mutate();
            d.setTint(ink);
            d.setBounds(0, 0, size, size);
            setCompoundDrawables(null, d, null, null);
            setText(name);
            setTextColor(ink);
            setTextSize(12);
            setSingleLine(true);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setIncludeFontPadding(false);
            setCompoundDrawablePadding(M3.dp(c, 3));
            setPadding(0, M3.dp(c, 6), 0, 0);
            GradientDrawable mask = new GradientDrawable();
            mask.setCornerRadius(radius() - M3.dp(c, INSET));
            mask.setColor(0xff000000);
            setBackground(new LayerDrawable(new Drawable[] {new RippleDrawable(ColorStateList.valueOf(ink & 0xffffff | 0x1f000000), null, mask), M3.focusRing(c, radius() - M3.dp(c, INSET))}));
            setFocusable(true);
            setClickable(true);
        }

        void dot(String what) {
            setContentDescription(what == null ? null : name + ", " + what);
            if (dot == (what != null)) return;
            dot = what != null;
            invalidate();
        }

        @Override
        public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!dot) return;
            Context c = getContext();
            float x = getScrollX() + getWidth() / 2f + M3.dp(c, 11), y = getScrollY() + getPaddingTop() + M3.dp(c, 3);   // (Android scrolls a single line to centre it)
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffffffff);
            canvas.drawCircle(x, y, M3.dp(c, 6), paint);
            paint.setColor(0xffff0033);
            canvas.drawCircle(x, y, M3.dp(c, 6) * 0.75f, paint);
        }
    }
}
