package org.dessert86.updater.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a speaker preset (SPEAKER_PROFILE) does to the sound, for the Sound card's graph: the filters of usb/audio/dsp/*.ini and their
 * response in dB. The compressor that follows them is not drawn. DashboardTest compares the table with the files.
 */
public final class SoundCurve {
    private SoundCurve() {}

    /** The frequencies the graph has a bar for. */
    public static final int[] BANDS = {32, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    private static final double RATE = 48000;

    /** File name to filters of four numbers: type (2 high-pass, 4 low shelf, 5 high shelf, 6 peak), Hz, Q, dB. */
    private static final Map<String, double[]> T = new LinkedHashMap<>();
    static {
        T.put("dsp_balanced", new double[] {2, 65, 0.707, 0,  4, 165, 0.707, 4.5,  6, 240, 0.9, 2.5,  6, 3200, 1.1, -3.5,  6, 5200, 1.2, -3,  5, 7500, 0.707, -2.5});
        T.put("dsp_bass", new double[] {2, 60, 0.707, 0,  4, 170, 0.707, 6.5,  6, 240, 0.85, 3.5,  6, 3100, 1, -4.5,  6, 5200, 1.1, -4,  5, 7000, 0.707, -4});
        T.put("dsp_vocal", new double[] {2, 75, 0.707, 0,  4, 160, 0.707, 2.5,  6, 250, 1, 1.5,  6, 1600, 1, 1.5,  6, 3400, 1.1, -3,  5, 7500, 0.707, -2.5});
        T.put("laptop_balanced", new double[] {2, 90, 0, 0,  4, 220, 0, 3.5,  6, 320, 0.8, 2,  6, 3000, 0.9, -2.5,  5, 9000, 0.707, 1});
        T.put("laptop_bass", new double[] {2, 80, 0, 0,  4, 220, 0, 5.5,  6, 320, 0.8, 2,  6, 3000, 0.9, -3,  5, 9000, 0.707, 0.5});
        T.put("laptop_movie", new double[] {2, 95, 0, 0,  4, 220, 0, 3.5,  6, 500, 1.2, -1.5,  6, 2400, 0.9, 2,  5, 9000, 0.707, 1});
        T.put("laptop_music", new double[] {2, 85, 0, 0,  4, 200, 0, 5,  6, 500, 1, -1.5,  6, 3000, 0.9, -1,  5, 8000, 0.707, 3});
        T.put("laptop_vocal", new double[] {2, 150, 0, 0,  6, 300, 0.8, 1.5,  6, 700, 1.4, -1.5,  6, 2200, 1, 2.5,  5, 8000, 0.707, 0.5});
        T.put("latitude_7320_balanced", new double[] {2, 140, 0, 0,  6, 220, 1, 3.5,  6, 600, 1.4, -2,  6, 3000, 1, 1.5,  5, 9000, 0.707, 2});
        T.put("latitude_7320_bass", new double[] {2, 120, 0, 0,  6, 190, 0.9, 4.5,  6, 600, 1.4, -2,  6, 3000, 1, 1,  5, 9000, 0.707, 1.5});
        T.put("latitude_7320_movie", new double[] {2, 140, 0, 0,  6, 220, 1, 3,  6, 600, 1.4, -2,  6, 2500, 0.9, 2.5,  5, 9000, 0.707, 1.5});
        T.put("latitude_7320_music", new double[] {2, 125, 0, 0,  6, 200, 0.9, 4.5,  6, 600, 1, -2,  6, 3000, 1, 1,  5, 8000, 0.707, 3});
        T.put("latitude_7320_vocal", new double[] {2, 170, 0, 0,  6, 250, 1, 1,  6, 600, 1.4, -2.5,  6, 2500, 1, 3,  5, 8000, 0.707, 1});
    }

    public static double[] filters(String file) { return file == null ? null : T.get(file); }

    static int count() { return T.size(); }

    /** The file a choice means on this laptop (hook.sh dessert_speaker_dsp decides the same), or null: no tuning. */
    public static String file(String profile, String product) {
        String d = product == null ? "" : product, own = "laptop_", auto = null;
        if (d.equals("Latitude 7320 Detachable")) { own = "latitude_7320_"; auto = "balanced"; }
        else if (d.matches(".*Surface Laptop.*7th Edition.*")) own = "dsp_";
        else if (d.equals("Surface Laptop 3")) auto = "balanced";
        String p = "auto".equals(profile) ? auto : profile;
        if (p == null) return null;
        return T.containsKey(own + p) ? own + p : T.containsKey("laptop_" + p) ? "laptop_" + p : null;
    }

    /** The preset's dB at each of BANDS (zeros without a file). */
    public static float[] bands(String file) {
        float[] r = new float[BANDS.length];
        for (int i = 0; i < r.length; i++) r[i] = (float) db(filters(file), BANDS[i]);
        return r;
    }

    /** The filters' response at hz, in dB. */
    public static double db(double[] f, double hz) {
        double sum = 0;
        if (f != null) for (int i = 0; i + 3 < f.length; i += 4) sum += one((int) f[i], f[i + 1], f[i + 2], f[i + 3], hz);
        return sum;
    }

    private static double one(int type, double f0, double q, double gain, double hz) {
        double w = 2 * Math.PI * f0 / RATE, c = Math.cos(w), s = Math.sin(w), a = Math.pow(10, gain / 40), r = 2 * Math.sqrt(a);
        double b0, b1, b2, a0, a1, a2, al;
        switch (type) {
            case 2:   // Q is the resonance in dB
                al = s / 2 * Math.sqrt(2) / Math.pow(10, Math.max(0, q) / 20);
                b0 = (1 + c) / 2; b1 = -(1 + c); b2 = b0;
                a0 = 1 + al; a1 = -2 * c; a2 = 1 - al;
                break;
            case 4:   // the shelves have a fixed slope, whatever Q says
                al = s / 2 * Math.sqrt(2);
                b0 = a * (a + 1 - (a - 1) * c + r * al); b1 = 2 * a * (a - 1 - (a + 1) * c); b2 = a * (a + 1 - (a - 1) * c - r * al);
                a0 = a + 1 + (a - 1) * c + r * al; a1 = -2 * (a - 1 + (a + 1) * c); a2 = a + 1 + (a - 1) * c - r * al;
                break;
            case 5:
                al = s / 2 * Math.sqrt(2);
                b0 = a * (a + 1 + (a - 1) * c + r * al); b1 = -2 * a * (a - 1 + (a + 1) * c); b2 = a * (a + 1 + (a - 1) * c - r * al);
                a0 = a + 1 - (a - 1) * c + r * al; a1 = 2 * (a - 1 - (a + 1) * c); a2 = a + 1 - (a - 1) * c - r * al;
                break;
            case 6:
                al = s / (2 * Math.max(0.01, q));
                b0 = 1 + al * a; b1 = -2 * c; b2 = 1 - al * a;
                a0 = 1 + al / a; a1 = b1; a2 = 1 - al / a;
                break;
            default:
                return 0;
        }
        double x = 2 * Math.PI * hz / RATE;
        return 10 * Math.log10(power(b0, b1, b2, x) / power(a0, a1, a2, x));
    }

    private static double power(double p0, double p1, double p2, double x) {
        double re = p0 + p1 * Math.cos(x) + p2 * Math.cos(2 * x), im = p1 * Math.sin(x) + p2 * Math.sin(2 * x);
        return Math.max(1e-12, re * re + im * im);
    }
}
