package org.dessert86.updater;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import org.dessert86.icons.Preview;
import org.dessert86.updater.ui.M3;
import org.dessert86.updater.ui.M3Theme;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Settings > General > Icon pack: pick an installed icon pack; the root service (sysupdate.sh "icons", usb/icons.sh) puts its icons on the apps. */
final class IconPacks {
    private static final String[] MARKS = {"org.adw.launcher.THEMES", "com.gau.go.launcherex.theme", "com.novalauncher.THEME", "com.anddoes.launcher.THEME"};

    private static final int PREVIEW = 6;
    private static final String UNREADABLE = "This pack's pictures cannot be read.";

    /** Android redraws this screen while icons change (our own icon is one of them): what runs and what it said outlives the activity. */
    private static boolean running;
    private static String said;
    private static boolean saidOk;
    private static IconPacks shown;

    private final Activity a;
    final LinearLayout card;
    private final Spinner list;
    private final Button use;
    private final TextView msg;
    private final LinearLayout preview;
    private int previewNo;
    private final List<String> names = new ArrayList<>(), pkgs = new ArrayList<>();

    static View card(Activity a) { return new IconPacks(a, false).card; }

    /** The same as a card of the dashboard. */
    static IconPacks dashboard(Activity a) { return new IconPacks(a, true); }

    /** Whether p is the card that shows the results (the newest one). */
    static boolean isShown(IconPacks p) { return p == shown; }

    private IconPacks(Activity a, boolean dash) {
        this.a = a;
        if (dash) {
            card = M3.card(a, M3Theme.AMBER, R.drawable.ic_palette, "Icons", "Icon pack");
        } else {
            card = M3.card(a, 24);
            card.addView(M3.eyebrow(a, "Icons"));
            TextView title = M3.titleLarge(a, "Icon pack");
            title.setPadding(0, M3.dp(a, 4), 0, M3.dp(a, 8));
            card.addView(title);
        }
        TextView intro = M3.body(a, "Install an icon pack from the Play Store, then choose it here. Apps the pack does not know keep their own icon.");
        intro.setPadding(0, 0, 0, M3.dp(a, 12));
        card.addView(intro);

        names.add("Each app's own icon");
        pkgs.add("none");
        PackageManager pm = a.getPackageManager();
        for (Map.Entry<String, String> e : installed(pm).entrySet()) { names.add(e.getKey()); pkgs.add(e.getValue()); }
        list = new Spinner(a);
        M3.styleSpinner(a, list);
        ArrayAdapter<String> ad = new ArrayAdapter<>(a, android.R.layout.simple_spinner_item, names);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        list.setAdapter(ad);
        list.setContentDescription("Icon pack");
        card.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(a, 56)));

        preview = new LinearLayout(a);
        preview.setPadding(0, M3.dp(a, 12), 0, 0);
        preview.setFocusable(true);   // one thing for TalkBack: "Preview of ..."
        for (int i = 0; i < PREVIEW; i++) {
            ImageView v = new ImageView(a);
            v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            preview.addView(v, new LinearLayout.LayoutParams(0, M3.dp(a, 44), 1f));
        }
        card.addView(preview);
        list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { showPreview(i); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });

        ViewGroup row = M3.buttonRow(a);
        row.setPadding(0, M3.dp(a, 12), 0, 0);
        use = M3.filledButton(a, "Use these icons", v -> apply());
        row.addView(use);
        row.addView(M3.outlinedButton(a, "Find icon packs", v -> store()));
        card.addView(row);
        msg = M3.bodySmall(a, "");
        msg.setPadding(0, M3.dp(a, 8), 0, 0);
        msg.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(msg);
        shown = this;
        refresh();
        if (!running) readCurrent();
    }

    /** Some of this laptop's apps with the icons that choice i gives them; nothing is changed yet. */
    private void showPreview(int i) {
        final int no = ++previewNo, size = M3.dp(a, 44);
        final String pkg = pkgs.get(i), name = names.get(i);
        new Thread(() -> {
            List<Bitmap> got = null;
            try {
                got = Preview.of(a, pkg.equals("none") ? null : pkg, PREVIEW, size);
            } catch (Exception | OutOfMemoryError e) {
                android.util.Log.w("IconPacks", "no preview of " + pkg, e);
            }
            final List<Bitmap> icons = got;
            a.runOnUiThread(() -> {
                if (no != previewNo) return;   // another one was chosen meanwhile
                preview.setVisibility(icons == null || icons.isEmpty() ? View.GONE : View.VISIBLE);
                if (icons == null) { say(UNREADABLE, false, false); return; }
                if (UNREADABLE.contentEquals(msg.getText())) msg.setText("");
                preview.setContentDescription("Preview of " + name);
                for (int k = 0; k < PREVIEW; k++) {
                    ImageView v = (ImageView) preview.getChildAt(k);
                    v.setImageBitmap(k < icons.size() ? icons.get(k) : null);
                    v.setAlpha(0f);
                    v.animate().alpha(1f).setStartDelay(k * 30L).setDuration(200);
                }
            });
        }, "icons-preview").start();
    }

    /** Label -> package. */
    private static Map<String, String> installed(PackageManager pm) {
        Map<String, String> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        List<Intent> ask = new ArrayList<>();
        for (String s : MARKS) ask.add(new Intent(s));
        ask.add(new Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME"));
        for (Intent i : ask) for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
            String p = r.activityInfo.packageName, l = String.valueOf(r.activityInfo.applicationInfo.loadLabel(pm));
            if (m.containsValue(p)) continue;
            m.put(m.containsKey(l) ? l + " (" + p + ")" : l, p);
        }
        return m;
    }

    private void refresh() {
        M3.setButtonEnabled(use, !running);
        list.setEnabled(!running);
        if (running) { say("Changing the icons …", true, false); return; }
        if (said != null) say(said, saidOk, true);
        else if (pkgs.size() == 1) say("No icon pack is installed yet.", true, false);
    }

    private void say(String s, boolean ok, boolean result) {
        msg.setText(s);
        msg.setTextColor(!ok ? M3Theme.error(a) : result ? M3Theme.success(a) : M3Theme.onSurfaceVariant(a));
    }

    private static void onScreen(Runnable r) {
        IconPacks s = shown;
        if (s != null) s.a.runOnUiThread(r);
    }

    private void readCurrent() {
        new Thread(() -> {
            try {
                Root.Result r = Root.call(a, "icons", null, null);
                String now = r.ok ? Root.keyValues(r.body).get("pack") : null;
                onScreen(() -> { if (now != null && pkgs.contains(now)) list.setSelection(pkgs.indexOf(now)); });
            } catch (Exception e) {
                onScreen(() -> {
                    M3.setButtonEnabled(use, false);
                    say(e instanceof Root.NoService ? "Icon packs need Project Dessert x86 on the internal disk." : "Could not read the setting: " + e.getMessage(), false, false);
                });
            }
        }, "icons-read").start();
    }

    private void apply() {
        final String pkg = pkgs.get(list.getSelectedItemPosition()), name = names.get(list.getSelectedItemPosition());
        running = true;
        said = null;
        refresh();
        final android.content.Context app = a.getApplicationContext();
        new Thread(() -> {
            String text;
            boolean ok = false;
            try {
                Root.Result r = Root.call(app, "icons", Root.extra("pack", pkg), null);
                ok = r.ok;
                Map<String, String> v = Root.keyValues(r.body);
                if (!ok) text = r.body.contains("not unlocked") ? r.body : "Not changed: " + (v.containsKey("error") ? v.get("error") : r.body);
                else if (pkg.equals("none")) text = "Every app has its own icon again.";
                else text = v.get("icons") + " apps have an icon from " + name + "."
                            + ("0".equals(v.get("kept")) ? "" : " " + v.get("kept") + " more are in the pack, but their icon cannot be changed.");
            } catch (Exception e) {
                text = "Not changed: " + e.getMessage();
            }
            said = text;
            saidOk = ok;
            running = false;
            onScreen(() -> { if (shown != null) shown.refresh(); });
        }, "icons").start();
    }

    private void store() {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=icon%20pack&c=apps")));
        } catch (ActivityNotFoundException e) {
            say("The Play Store is not available.", false, false);
        }
    }
}
