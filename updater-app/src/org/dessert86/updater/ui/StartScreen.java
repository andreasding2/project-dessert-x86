package org.dessert86.updater.ui;

import android.annotation.TargetApi;
import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.window.SplashScreenView;

import java.util.ArrayList;
import java.util.List;

/**
 * How the app opens (owner, 2026-12-31: like the Play Store): Android shows the big icon on a plain window, the icon fades, then the bar at
 * the lower end comes, then the top, and the cards rise into place last. Before Android 12, or when Android shows no start screen, the
 * app is simply there: nothing is hidden before Android hands over its start screen.
 */
public final class StartScreen {
    private static final int ICON = 160, PAPER = 120, PART = 200, STEP = 45, RISE = 24;   // ms, and dp

    private StartScreen() { }

    /** Call in onCreate; the parts as they come: the bar, the top bar, and the page, whose cards rise from the top one to the lowest. */
    public static void play(Activity a, View bar, View top, ViewGroup page) {
        if (Build.VERSION.SDK_INT >= 31) Handover.on(a, bar, top, page);
    }

    @TargetApi(31)
    private static final class Handover {
        static void on(Activity a, View bar, View top, ViewGroup page) {
            a.getSplashScreen().setOnExitAnimationListener(s -> {
                a.getSplashScreen().clearOnExitAnimationListener();
                List<View> cards = new ArrayList<>();
                collect(page, cards);
                bar.setAlpha(0f);
                top.setAlpha(0f);
                for (View c : cards) {
                    c.setAlpha(0f);
                    c.setTranslationY(M3.dp(a, RISE));
                }
                Runnable open = () -> open(s, bar, top, cards);
                View icon = s.getIconView();
                if (icon == null) open.run();
                else icon.animate().alpha(0f).setDuration(ICON).withEndAction(open).start();
            });
        }

        private static void open(SplashScreenView s, View bar, View top, List<View> cards) {
            s.animate().alpha(0f).setDuration(PAPER).withEndAction(s::remove).start();
            bar.animate().alpha(1f).setDuration(PART).start();
            top.animate().alpha(1f).setStartDelay(STEP).setDuration(PART).start();
            int[] at = new int[2];
            for (View c : cards) {
                c.getLocationInWindow(at);
                int row = Math.max(0, Math.min(6, at[1] / M3.dp(c.getContext(), 120)));
                c.animate().alpha(1f).translationY(0f).setStartDelay((2 + row) * STEP).setDuration(PART + 100).setInterpolator(M3.EMPHASIZED).start();
            }
        }

        /** The cards and pills of a page: what has a background; columns and rows only hold them. */
        private static void collect(ViewGroup g, List<View> found) {
            for (int i = 0; i < g.getChildCount(); i++) {
                View v = g.getChildAt(i);
                if (v instanceof ViewGroup && v.getBackground() == null) collect((ViewGroup) v, found);
                else found.add(v);
            }
        }
    }
}
