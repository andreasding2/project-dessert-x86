package org.dessert86.updater.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/**
 * Pages side by side, one at a time (the app has no libraries, so no ViewPager). A finger or two fingers on the touchpad drag them; a mouse
 * wheel that tilts turns one page. Dragging with a pressed button is left alone: that selects text. A page that is not shown is
 * invisible, so Tab and TalkBack do not go there.
 */
public final class Pager extends ViewGroup {
    public interface OnPage { void onPage(int page); }

    private final int slop, fling;
    private final OnPage listener;
    private Runnable settled;
    private int page;
    private float downX, downY, lastX;
    private boolean drag, refused;
    private VelocityTracker speed;
    private ValueAnimator an;
    private long wheelAt;

    public Pager(Context c, int first, OnPage l) {
        super(c);
        page = first;
        listener = l;
        ViewConfiguration v = ViewConfiguration.get(c);
        slop = v.getScaledPagingTouchSlop();
        fling = v.getScaledMinimumFlingVelocity() * 4;
    }

    void onSettled(Runnable r) { settled = r; }

    public int page() { return page; }

    /** Turns to page p. */
    public void go(int p) {
        p = Math.max(0, Math.min(getChildCount() - 1, p));
        boolean news = p != page;
        page = p;
        if (getWidth() == 0) show(); else slide();   // (not on the screen yet: onSizeChanged goes to the page)
        if (news) listener.onPage(p);
    }

    private void slide() {
        if (an != null) an.cancel();
        final int to = page * getWidth(), from = getScrollX();
        if (from == to) { show(); return; }
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setVisibility(VISIBLE);
        an = ValueAnimator.ofInt(from, to);
        an.setDuration(300);
        an.setInterpolator(M3.EMPHASIZED);
        an.addUpdateListener(v -> scrollTo((int) v.getAnimatedValue(), 0));
        an.addListener(new AnimatorListenerAdapter() {
            private boolean stopped;
            @Override public void onAnimationCancel(Animator a) { stopped = true; }
            @Override public void onAnimationEnd(Animator a) { if (!stopped) show(); }
        });
        an.start();
    }

    private void show() {
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setVisibility(i == page ? VISIBLE : INVISIBLE);
        if (settled != null) settled.run();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
        int cw = MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY), ch = MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(cw, ch);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).layout(i * w, 0, (i + 1) * w, b - t);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (an != null) an.cancel();
        drag = false;
        scrollTo(page * w, 0);
        show();
    }

    @Override
    public boolean shouldDelayChildPressedState() { return true; }

    private void begin(MotionEvent e) {
        if (speed != null) speed.recycle();
        speed = VelocityTracker.obtain();
        downX = lastX = e.getX();
        downY = e.getY();
        drag = false;
        refused = e.isFromSource(InputDevice.SOURCE_MOUSE) && e.getButtonState() != 0;
    }

    /** True once the finger has clearly moved sideways. */
    private boolean sideways(MotionEvent e) {
        if (drag) return true;
        float dx = Math.abs(e.getX() - downX), dy = Math.abs(e.getY() - downY);
        if (refused || e.getPointerCount() > 1) return false;
        if (dy > slop && dy > dx) { refused = true; return false; }
        if (dx < slop || dx < 1.5f * dy) return false;
        drag = true;
        lastX = downX + Math.signum(e.getX() - downX) * slop;   // all of the way counts: a busy screen gets one single event for a whole swipe
        if (an != null) an.cancel();
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setVisibility(VISIBLE);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) begin(e);
        if (speed != null) speed.addMovement(e);
        return a == MotionEvent.ACTION_MOVE && sideways(e);
    }

    @Override
    public void requestDisallowInterceptTouchEvent(boolean no) {
        if (no) refused = true;   // a page scrolls up or down already
        super.requestDisallowInterceptTouchEvent(no);
    }

    private void follow(MotionEvent e) {
        int max = (getChildCount() - 1) * getWidth();
        scrollTo(Math.max(0, Math.min(max, getScrollX() + Math.round(lastX - e.getX()))), 0);
        lastX = e.getX();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (speed != null) speed.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return true;
            case MotionEvent.ACTION_MOVE:
                if (sideways(e)) follow(e);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (drag) {
                    boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
                    if (up) follow(e);
                    float v = 0, way = e.getX() - downX;
                    if (speed != null) { speed.computeCurrentVelocity(1000); v = speed.getXVelocity(); }
                    boolean flung = Math.abs(v) > fling, turn = up && (flung ? Math.signum(v) == Math.signum(way) : Math.abs(way) > getWidth() / 4f);
                    drag = false;
                    go(turn ? page + (way < 0 ? 1 : -1) : page);
                }
                if (speed != null) { speed.recycle(); speed = null; }
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        float x = e.getActionMasked() == MotionEvent.ACTION_SCROLL ? e.getAxisValue(MotionEvent.AXIS_HSCROLL) : 0f;
        if (Math.abs(x) < 0.1f || Math.abs(x) < Math.abs(e.getAxisValue(MotionEvent.AXIS_VSCROLL))) return super.onGenericMotionEvent(e);
        if (e.getEventTime() - wheelAt > 400) {
            wheelAt = e.getEventTime();
            go(page + (x > 0 ? 1 : -1));
        }
        return true;
    }

    /** Focus or TalkBack must not scroll a neighbour half into view. */
    @Override
    public boolean requestChildRectangleOnScreen(View child, android.graphics.Rect r, boolean now) { return false; }
}
