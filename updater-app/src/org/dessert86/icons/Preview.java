package org.dessert86.icons;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.List;

/**
 * What an icon pack makes of some apps on this laptop, before it is used. Pack is the root tool's own reader (icon-tool/, compiled into the
 * app by build.sh), so both find the same pictures.
 */
public final class Preview {
    /** Shown first when they are installed: apps that people know, and that most packs have. */
    private static final String[] FIRST = {"com.android.chrome", "com.google.android.gm", "com.google.android.youtube", "com.google.android.apps.photos",
            "com.google.android.calendar", "com.android.settings", "com.android.vending", "com.google.android.apps.messaging"};

    private Preview() { }

    /**
     * Pictures of size pixels for at most n apps. pack null: the apps' own icons. Else first the apps that the pack has a picture for, then others with
     * their own icon, as they keep it. Slow: not for the main thread.
     */
    public static List<Bitmap> of(Context c, String pack, int n, int size) throws Exception {
        PackageManager pm = c.getPackageManager();
        List<ActivityInfo> apps = new ArrayList<>(), rest = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) rest.add(r.activityInfo);
        for (String p : FIRST) for (int i = 0; i < rest.size(); i++) if (rest.get(i).packageName.equals(p)) { apps.add(rest.remove(i)); break; }
        apps.addAll(rest);
        List<Bitmap> out = new ArrayList<>();
        List<ActivityInfo> without = new ArrayList<>();
        Pack p = pack == null ? null : new Pack(c, pack);
        for (ActivityInfo ai : apps) {
            if (out.size() == n) return out;
            Drawable d = p == null ? null : p.icon(ai.packageName, ai.name);
            if (d != null) out.add(draw(d, size)); else without.add(ai);
        }
        for (ActivityInfo ai : without) {
            if (out.size() == n) break;
            out.add(draw(own(pm, ai), size));
        }
        return out;
    }

    /** The app's icon as its maker drew it, also while a pack is in use: read from the app's file without the overlays that hold the pack's pictures. */
    private static Drawable own(PackageManager pm, ActivityInfo ai) {
        try {
            ApplicationInfo from = ai.applicationInfo, bare = new ApplicationInfo();
            bare.packageName = from.packageName;
            bare.uid = from.uid;
            bare.targetSdkVersion = from.targetSdkVersion;
            bare.sourceDir = from.sourceDir;
            bare.publicSourceDir = from.publicSourceDir;
            bare.splitNames = from.splitNames;
            bare.splitSourceDirs = from.splitSourceDirs;
            bare.splitPublicSourceDirs = from.splitPublicSourceDirs;
            Drawable d = pm.getResourcesForApplication(bare).getDrawable(ai.getIconResource(), null);
            if (d != null) return d;
        } catch (Exception | OutOfMemoryError e) {
            // the icon as it is now, then
        }
        return ai.loadIcon(pm);
    }

    private static Bitmap draw(Drawable d, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();   // a picture that is not square keeps its shape
        int dw = w > 0 && h > w ? size * w / h : size, dh = h > 0 && w > h ? size * h / w : size;
        d.setBounds((size - dw) / 2, (size - dh) / 2, (size + dw) / 2, (size + dh) / 2);
        d.draw(new Canvas(b));
        return b;
    }
}
