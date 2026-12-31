package org.dessert86.updater;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import org.dessert86.updater.ui.M3;
import org.dessert86.updater.ui.M3Theme;

import java.util.ArrayList;
import java.util.List;

/** The third page of the home: the everyday settings, and at its lower end the way to the developer settings (DeveloperActivity). */
final class SettingsPage {
    private final Activity a;
    private final LinearLayout options;
    private BootOptions laptop;

    SettingsPage(Activity a, LinearLayout view, boolean wide) {
        this.a = a;
        options = column();
        List<View> left = new ArrayList<>();
        // Card 1: Automated Checks
        LinearLayout schedCard = card("Automatic checks", "Background updates");
        schedCard.addView(checkTile("Check for updates at boot", Prefs.CHECK_BOOT, true,
                "Checks the signed feed automatically when the laptop finishes starting."));
        schedCard.addView(checkTile("Check once a day", Prefs.CHECK_DAILY, true,
                "Schedules a low-power background check every 24 hours."));
        schedCard.addView(M3.divider(a));
        schedCard.addView(checkTile("Tell me when Google releases a new build", Prefs.GOOGLE_WATCH, true,
                "With the checks above, asks Google whether it released a newer Googlebook OS build than this laptop runs: Google's "
                        + "recovery image list (dl.google.com) and Google's update server, which tells this build about a new version "
                        + "first (usually a ~120 MB delta). The update server receives this build's name and date only (no serial "
                        + "number, address or account). One notification per new build; nothing is downloaded or installed."));
        left.add(schedCard);

        // Card: automatic error reports (AutoReport)
        LinearLayout errCard = card("Error reports", "Automatic error reports");
        final TextView sent = M3.bodySmall(a, AutoReport.historyText(a));
        sent.setTextIsSelectable(true);
        errCard.addView(M3.switchTile(a, "Send error reports", Boolean.TRUE.equals(Prefs.autoReports(a)),
                "Encrypted reports when Project Dessert x86 crashes", (sw, on) -> {
                    if (!on) { AutoReport.disable(a); return; }
                    new Thread(() -> {
                        try {
                            AutoReport.enable(a);
                        } catch (Exception e) {
                            a.runOnUiThread(() -> { sw.setChecked(false); sent.setText("Could not turn it on: " + e.getMessage()); });
                        }
                    }).start();
                }, null, null));
        errCard.addView(M3.divider(a));
        TextView sentTitle = M3.titleSmall(a, "Sent reports");
        sentTitle.setPadding(0, M3.dp(a, 8), 0, M3.dp(a, 4));
        errCard.addView(sentTitle);
        errCard.addView(sent);
        left.add(errCard);

        // Card 2: Storage Maintenance
        LinearLayout storageCard = card("Storage", "Disk maintenance");
        storageCard.addView(checkTile("Prune old boot logs when space is tight", Prefs.PRUNE_LOGS, false,
                "Deletes older boot logs from DESSERTSYS if needed before staging an update. The newest 3 boots' logs are always kept."));
        final TextView cacheMsg = M3.bodySmall(a, "Deletes what apps can make or download again. Your files, settings and logins stay. Apps may open "
                + "slower the first time after it.");
        cacheMsg.setPadding(0, M3.dp(a, 8), 0, 0);
        cacheMsg.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ViewGroup cacheRow = M3.buttonRow(a);
        cacheRow.setPadding(0, M3.dp(a, 12), 0, 0);
        cacheRow.addView(M3.outlinedButton(a, "Clear app caches", v -> clearCaches(v, cacheMsg)));
        storageCard.addView(cacheRow);
        storageCard.addView(cacheMsg);
        left.add(storageCard);

        // Card: Google builds (the Android system image, super.img), from Google's own download
        LinearLayout featCard = card("Google builds", "Google system image");
        featCard.addView(checkTile("Download new Google builds from Google", Prefs.EXP_GOOGLE, Prefs.GOOGLE_DIRECT_DEFAULT,
                "Some updates bring a new Google build (the Android system image, super.img). It is Google's, so it is not on GitHub: "
                        + "the app reads Google's official recovery image from dl.google.com, takes only the partitions it needs, and "
                        + "rebuilds super.img on this laptop. The update's own patches for that build come signed with the update.\n\n"
                        + "Before it starts, the app shows how much it will download and asks you.\n"
                        + "• Network: several GB (Google's file is about 7.7 GB; it is read up to the last partition needed). Use Wi-Fi "
                        + "without a data limit.\n"
                        + "• Storage: about 4 GB free on this laptop's data partition while it works, and about 3.8 GB on DESSERTSYS.\n"
                        + "• Time: often an hour or more. Keep the laptop plugged in and awake; if the app is closed, Google's part starts over.\n"
                        + "• Safety: every partition and the result must match the hashes in the signed update before anything is installed.\n\n"
                        + "Turned off, an update that needs a new Google build is installed with the USB stick (menu 1)."));
        left.add(featCard);

        // Card: Appearance (Project Dessert's colors, or the system's wallpaper colors)
        LinearLayout lookCard = card("Appearance", "Colors");
        lookCard.addView(checkTile("Use the system colors", M3Theme.SYSTEM_COLORS, false,
                "Follows your wallpaper's colors, like Google's own apps (Android 12 and later). Off: Project Dessert's own colors."));
        left.add(lookCard);

        // Card: where the app appears (launcher icon / Google's Settings entry)
        LinearLayout appCard = card("App access", "Where Dessert Toolbox appears");
        final boolean entry = Launcher.settingsEntry(a);
        final boolean[] quiet = {false};   // true while the switch is set to the real state (not a user's tap)
        final Switch[] hideSw = new Switch[1];
        final TextView[] hideMsg = new TextView[1];
        final LinearLayout hideTile = M3.switchTile(a, "Hide from the app list", Launcher.hidden(a), entry
                ? "Settings > System > Software update > Project Dessert x86 updates opens this app, so its icon can be hidden."
                : "Not available: Settings has no \"Project Dessert x86 updates\" entry on this system (it comes with Project Dessert x86's boot hook; "
                        + "SETTINGS_UPDATER=0 in dessert.cfg turns it off). The icon stays so the app remains reachable.",
                (sw, on) -> {
                    if (quiet[0]) return;
                    View tile = (View) sw.getParent();
                    M3.setTileEnabled(tile, false);
                    new Thread(() -> {
                        String m = Launcher.setHidden(a, on);
                        a.runOnUiThread(() -> {
                            hideMsg[0].setText(m);
                            quiet[0] = true;
                            hideSw[0].setChecked(Launcher.hidden(a));
                            quiet[0] = false;
                            M3.setTileEnabled(tile, Launcher.settingsEntry(a) || Launcher.hidden(a));
                        });
                    }).start();
                }, hideSw, hideMsg);
        M3.setTileEnabled(hideTile, entry || Launcher.hidden(a));
        appCard.addView(hideTile);
        left.add(appCard);

        LinearLayout first = column();
        for (View v : left) first.addView(v, below(16));
        LinearLayout dev = card("Development", "Developer settings");
        TextView about = M3.body(a, "Update source, system flags, diagnostics and unfinished features. Nothing in there is needed for everyday use.");
        about.setPadding(0, 0, 0, M3.dp(a, 12));
        dev.addView(about);
        ViewGroup row = M3.buttonRow(a);
        row.addView(M3.tonalButton(a, "Developer settings", v -> a.startActivity(new Intent(a, DeveloperActivity.class))));
        dev.addView(row);

        if (wide) {
            first.addView(dev, below(16));
            LinearLayout cols = new LinearLayout(a);
            cols.setBaselineAligned(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMarginEnd(M3.dp(a, 24));
            cols.addView(first, lp);
            cols.addView(options, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            view.addView(cols);
        } else {
            view.addView(first);
            view.addView(options);
            view.addView(dev, below(0));
        }

        TextView credit = M3.bodySmall(a, "Created by Stark619");
        credit.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        credit.setPadding(0, M3.dp(a, 24), 0, 0);
        view.addView(credit, below(0));
    }

    /** The page is on the screen (again): the laptop's options are read the first time, and again after the developer page may have changed them. */
    void shown() {
        if (laptop == null) {
            laptop = new BootOptions(a, false);
            options.addView(laptop.card, below(16));
        } else laptop.reload();
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams below(int dp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = M3.dp(a, dp);
        return lp;
    }

    private LinearLayout card(String label, String title) {
        LinearLayout card = M3.card(a, 24);
        card.addView(M3.eyebrow(a, label));
        TextView t = M3.titleLarge(a, title);
        t.setPadding(0, M3.dp(a, 4), 0, M3.dp(a, 8));
        card.addView(t);
        return card;
    }

    private void clearCaches(final View button, final TextView msg) {
        button.setEnabled(false);
        msg.setTextColor(M3Theme.onSurfaceVariant(a));
        msg.setText("Clearing…");
        new Thread(() -> {
            String text;
            boolean ok = false;
            try {
                Root.Result r = Root.call(a, "clear-cache", null, null);
                ok = r.ok;
                String mb = r.body.trim();
                text = !ok ? "Not cleared: " + mb : mb.matches("[1-9][0-9]*") ? mb + " MB freed." : "Done, there was next to nothing to clear.";
            } catch (Exception e) {
                text = "Not cleared: " + e.getMessage();
            }
            final String shown = text;
            final boolean good = ok;
            a.runOnUiThread(() -> {
                button.setEnabled(true);
                msg.setText(shown);
                msg.setTextColor(good ? M3Theme.success(a) : M3Theme.error(a));
            });
        }, "clear-cache").start();
    }

    private View checkTile(String label, final String key, boolean def, String help) {
        return M3.switchTile(a, label, Prefs.get(a).getBoolean(key, def), help, (sw, on) -> {
            Prefs.get(a).edit().putBoolean(key, on).apply();
            if (key.equals(Prefs.CHECK_BOOT) || key.equals(Prefs.CHECK_DAILY)) CheckJob.schedule(a, false);
            if (key.equals(M3Theme.SYSTEM_COLORS)) a.recreate();   // in the new colors
        }, null, null);
    }
}
