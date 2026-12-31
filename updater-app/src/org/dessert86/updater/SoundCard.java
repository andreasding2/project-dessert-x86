package org.dessert86.updater;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import org.dessert86.updater.core.CfgOptions;
import org.dessert86.updater.core.SoundCurve;
import org.dessert86.updater.ui.Charts;
import org.dessert86.updater.ui.M3;
import org.dessert86.updater.ui.M3Theme;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * The dashboard's Sound card: the speaker presets (SPEAKER_PROFILE in dessert.cfg) with a graph of what the shown one does. There are no bands
 * to move. The pill in the corner opens the list of presets. The choice is saved through the root service (cfg-write) and applies at the next start.
 */
final class SoundCard {
    private static final String KEY = "SPEAKER_PROFILE";
    private static final String[][] PRESETS = {
            {"auto", "Automatic", ""},
            {"balanced", "Balanced", "Fuller sound for small speakers, and less sharpness."},
            {"bass", "More bass", "The most bass of these presets."},
            {"vocal", "Voices and calls", "Speech in front, less rumble."},
            {"movie", "Movies", "Voices in front. Quiet scenes get louder and loud ones softer."},
            {"music", "Music", "More bass and treble."},
            {"flat", "Flat", "No tuning: the speakers as they are."}};

    private final Activity a;
    final LinearLayout card;
    private final Charts.Equalizer graph;
    private final Button pill, use, restart;
    private final TextView about, msg;
    private String saved, choice = "auto", product;
    private boolean busy = true;

    SoundCard(Activity a, String product) {
        this.a = a;
        this.product = product;
        card = M3.card(a, M3Theme.CORAL, R.drawable.ic_sound, "Sound equalizer", "Built-in speakers");
        pill = M3.chip(a, "", M3Theme.CORAL, v -> choose());
        M3.setChip(pill, true);
        pill.setSelected(false);
        pill.setSingleLine(true);
        Drawable arrow = M3.icon(a, R.drawable.ic_open_list, M3Theme.accent(a, M3Theme.CORAL), 18);
        arrow.setBounds(0, 0, M3.dp(a, 18), M3.dp(a, 18));
        pill.setCompoundDrawablesRelative(null, null, arrow, null);
        pill.setCompoundDrawablePadding(M3.dp(a, 6));
        pill.setPadding(M3.dp(a, 14), 0, M3.dp(a, 10), 0);
        ((LinearLayout) card.getChildAt(0)).addView(pill);
        graph = new Charts.Equalizer(a, SoundCurve.BANDS, M3Theme.accent(a, M3Theme.CORAL), M3Theme.accentContainer(a, M3Theme.CORAL));
        card.addView(graph);
        about = M3.bodySmall(a, "");
        about.setPadding(0, M3.dp(a, 12), 0, M3.dp(a, 4));
        card.addView(about);
        ViewGroup acts = M3.buttonRow(a);
        acts.setPadding(0, M3.dp(a, 8), 0, 0);
        use = M3.cardButton(a, M3Theme.CORAL, "Use this sound", true, v -> save());
        restart = M3.cardButton(a, M3Theme.CORAL, "Restart now", true, v -> confirmRestart());
        restart.setVisibility(View.GONE);
        acts.addView(use);
        acts.addView(restart);
        card.addView(acts);
        msg = M3.bodySmall(a, "");
        msg.setPadding(0, M3.dp(a, 4), 0, 0);
        msg.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(msg);
        show(false);
    }

    /** The preset in use, from the root service. */
    void load() {
        call("cfg-read", null);
    }

    private void choose() {
        PopupMenu m = new PopupMenu(a, pill, Gravity.END);
        for (int i = 0; i < PRESETS.length; i++) m.getMenu().add(1, i, i, PRESETS[i][1]).setChecked(PRESETS[i][0].equals(choice));
        m.getMenu().setGroupCheckable(1, true, true);
        m.setOnMenuItemClickListener(it -> { pick(PRESETS[it.getItemId()][0]); return true; });
        m.show();
    }

    private void pick(String id) {
        choice = id;
        msg.setText("");
        show(true);
    }

    private void show(boolean move) {
        String file = SoundCurve.file(choice, product), name = choice, text = "Set by hand: " + choice + ".";
        for (String[] p : PRESETS) if (p[0].equals(choice)) { name = p[1]; text = p[2]; }
        pill.setText("Preset: " + name);
        pill.setContentDescription("Preset: " + name + ". Choose another");
        if (choice.equals("auto")) text = file == null ? "Dessert has no tuning of its own for this laptop, so nothing is changed." : "On this laptop: Balanced.";
        about.setText(text);
        graph.set(SoundCurve.bands(file), move);
        graph.setContentDescription(file == null ? "Graph: a flat line" : "Graph: what the preset does to low, middle and high sounds");
        boolean news = saved != null && !choice.equals(saved);
        use.setVisibility(news ? View.VISIBLE : View.GONE);
        M3.setButtonEnabled(use, !busy);
    }

    private void save() {
        msg.setTextColor(M3Theme.onSurfaceVariant(a));
        msg.setText("Saving …");
        call("cfg-write", CfgOptions.changesText(Collections.singletonMap(KEY, choice)));
    }

    /** cfg-read, or cfg-write with its changes: both answer with the options as they are now. */
    private void call(final String action, final String changes) {
        busy = true;
        show(false);
        new Thread(() -> {
            String error = null, now = null, dmi = null;
            try {
                if (changes != null) {
                    File part = new File(a.getFilesDir(), "cfg-changes.txt.part"), f = new File(a.getFilesDir(), "cfg-changes.txt");
                    try (FileOutputStream o = new FileOutputStream(part)) {
                        o.write(changes.getBytes(StandardCharsets.US_ASCII));
                        o.getFD().sync();
                    }
                    if (!part.renameTo(f)) throw new Exception("cannot write the changes file");
                }
                Root.Result r = Root.call(a, action, null, null);
                if (!r.ok) error = r.body.contains("unknown action") ? null : r.body;
                else {
                    CfgOptions.Parsed p = CfgOptions.parse(r.body);
                    dmi = p.dmi;
                    for (CfgOptions.Option o : p.options) if (o.key.equals(KEY)) now = CfgOptions.value(p, o);
                }
                if (now == null && error == null) error = "Update Project Dessert x86 to change the sound here.";
            } catch (Root.NoService e) {
                error = "The sound can be changed only on Project Dessert x86 installed on the laptop's disk.";
            } catch (Exception e) {
                error = "Failed: " + e.getMessage();
            }
            final String err = error, value = now, model = dmi;
            a.runOnUiThread(() -> {
                busy = false;
                if (err != null) {
                    msg.setTextColor(changes == null ? M3Theme.onSurfaceVariant(a) : M3Theme.error(a));
                    msg.setText(err);
                } else {
                    boolean untouched = saved == null && choice.equals("auto");
                    saved = value;
                    if (model != null && !model.isEmpty()) product = model;
                    if (changes != null || untouched) choice = value;
                    if (changes != null) {
                        msg.setTextColor(M3Theme.success(a));
                        M3.symbols(msg, "✓ Saved. You hear it after the next start.");
                        restart.setVisibility(View.VISIBLE);
                    }
                }
                show(changes == null);
            });
        }, "sound").start();
    }

    private void confirmRestart() {
        M3.dialog(a, "Restart the laptop now?", "Save your work in other apps first.", "Restart", () -> new Thread(() -> {
            try {
                Root.call(a, "reboot", null, null);
            } catch (Exception e) {
                a.runOnUiThread(() -> { msg.setTextColor(M3Theme.error(a)); msg.setText("Restart failed: " + e.getMessage()); });
            }
        }).start(), "Cancel");
    }
}
