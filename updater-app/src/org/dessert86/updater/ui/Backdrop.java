package org.dessert86.updater.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import org.dessert86.updater.R;

/** What is behind the pages: the theme's colour with the desserts on it, faintly. Made by tools/ToolboxBackground.java; stays where it is while a page scrolls. */
final class Backdrop extends Drawable {
    private static final float SCALE = 1.5f;   // the picture's pixels to the dp
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private int color;

    Backdrop(Context c, int color) {
        this.color = color;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        Bitmap b = BitmapFactory.decodeResource(c.getResources(), R.drawable.dessert_pattern, o);
        if (b == null) return;
        BitmapShader s = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        Matrix m = new Matrix();
        float k = c.getResources().getDisplayMetrics().density / SCALE;
        m.setScale(k, k);
        s.setLocalMatrix(m);
        paint.setShader(s);
        paint.setAlpha(M3Theme.isDark(c) ? 128 : 140);
    }

    void color(int c) {
        color = c;
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        canvas.drawColor(color);
        if (paint.getShader() != null) canvas.drawRect(getBounds(), paint);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter f) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
