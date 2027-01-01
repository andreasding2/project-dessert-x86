package org.dessert86.updater.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import org.dessert86.updater.core.Spread;

/**
 * Cards in columns that end at about the same height (core/Spread). A card keeps its column while only its own height changes (a message
 * appears), so nothing jumps under the pointer; new cards or another width spread them again.
 */
public final class Columns extends ViewGroup {
    private final int n, gapX, gapY;
    private int[] column = {};
    private int spreadWidth = -1;

    public Columns(Context c, int n) {
        super(c);
        this.n = Math.max(1, n);
        gapX = M3.dp(c, 24);
        gapY = M3.dp(c, 16);
    }

    @Override public void onViewAdded(View v) { super.onViewAdded(v); spreadWidth = -1; }

    @Override public void onViewRemoved(View v) { super.onViewRemoved(v); spreadWidth = -1; }

    private int cardWidth(int w) { return Math.max(0, (w - gapX * (n - 1)) / n); }

    @Override
    protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), count = getChildCount();
        int cw = MeasureSpec.makeMeasureSpec(cardWidth(w), MeasureSpec.EXACTLY), free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int[] high = new int[count];
        for (int i = 0; i < count; i++) {
            getChildAt(i).measure(cw, free);
            high[i] = getChildAt(i).getMeasuredHeight() + gapY;
        }
        if (spreadWidth != w || column.length != count) {
            column = Spread.columns(high, n);
            spreadWidth = w;
        }
        int[] sum = new int[n];
        int max = 0;
        for (int i = 0; i < count; i++) max = Math.max(max, sum[column[i]] += high[i]);
        setMeasuredDimension(w, max);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int cw = cardWidth(r - l);
        int[] y = new int[n];
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        for (int i = 0; i < getChildCount() && i < column.length; i++) {
            View v = getChildAt(i);
            int c = column[i], x = (rtl ? n - 1 - c : c) * (cw + gapX);
            v.layout(x, y[c], x + cw, y[c] + v.getMeasuredHeight());
            y[c] += v.getMeasuredHeight() + gapY;
        }
    }
}
