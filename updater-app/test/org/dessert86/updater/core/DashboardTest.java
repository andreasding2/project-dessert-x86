package org.dessert86.updater.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Tests of the dashboard's numbers (CpuStats, SoundCurve). args: an empty folder, usb/audio/dsp. Prints DASHBOARD_JAVA_PASS. */
public class DashboardTest {
    static int fails = 0;

    static void check(String m, boolean c) {
        System.out.println((c ? "ok - " : "FAIL: ") + m);
        if (!c) fails++;
    }

    static boolean near(double a, double b, double by) { return Math.abs(a - b) <= by; }

    static void put(File f, String s) throws Exception {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), (s + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** The first channel's stages of a dsp.ini's [eq], four numbers per stage: type, Hz, Q, dB. */
    static double[] eq(File ini, boolean second) throws Exception {
        List<Double> v = new ArrayList<>();
        boolean in = false;
        for (String l : Files.readAllLines(ini.toPath())) {
            if (l.startsWith("[")) in = l.equals("[eq]");
            else if (in && l.startsWith("input_") && !l.contains("{")) v.add(Double.parseDouble(l.substring(l.indexOf('=') + 1)));
        }
        double[] r = new double[v.size() / 2];
        for (int s = 0, n = 0; s < v.size(); s += 8) for (int k = 0; k < 4; k++) r[n++] = v.get(s + k + (second ? 4 : 0));
        return r;
    }

    public static void main(String[] a) throws Exception {
        // ---- the Settings page's cards in columns that end at about the same height
        int[] high = {360, 1030, 1300, 820, 420, 260, 430, 430, 300, 170, 225, 230, 560, 160, 190, 215};
        for (int n = 1; n <= 3; n++) {
            int[] col = Spread.columns(high, n), end = new int[n];
            int all = 0, low = Integer.MAX_VALUE, top = 0;
            for (int i = 0; i < high.length; i++) { end[col[i]] += high[i]; all += high[i]; }
            for (int e : end) { low = Math.min(low, e); top = Math.max(top, e); }
            check("spread over " + n + ": the columns differ by " + (top - low) + " of " + all / n, top - low <= all / n / 20);
            check("spread over " + n + ": the first card is at the top left", col[0] == 0);
        }
        check("fewer cards than columns", java.util.Arrays.equals(Spread.columns(new int[] {10, 30}, 3), new int[] {0, 1}));
        check("no cards", Spread.columns(new int[0], 3).length == 0);

        // ---- processor load from /proc/stat
        String s1 = "cpu  300 0 100 1600 0 0 0 0 0 0\ncpu0 100 0 100 800 0 0 0 0 0 0\ncpu1 200 0 0 700 100 0 0 0 0 0\nintr 5\n";
        String s2 = "cpu  450 0 150 1800 0 0 0 0 0 0\ncpu0 150 0 150 900 0 0 0 0 0 0\ncpu1 300 0 0 700 200 0 0 0 0 0\nintr 6\n";
        CpuStats st = new CpuStats();
        check("cpu: the first look at /proc/stat has no load yet", st.fromStat(s1) == null);
        float[] l = st.fromStat(s2);
        check("cpu: load of each thread, waiting for the disk is idle", l != null && l.length == 2 && near(l[0], 0.5, 1e-6) && near(l[1], 0.5, 1e-6));
        check("cpu: the same counters again give no new load", st.fromStat(s2) == null);
        l = st.fromStat("cpu0 160 0 150 990 0 0 0 0\n");
        check("cpu: a thread that goes away starts again", l == null);
        check("cpu: an empty or odd file gives nothing", st.fromStat("") == null && st.fromStat("cpu0 x\n") == null && st.fromStat(null) == null);

        // ---- the PC card
        byte[] bp = new byte[4096];
        check("pc: Secure Boot not told", SysInfo.secureBoot(bp, 4096) == null && SysInfo.secureBoot(bp, 100) == null);
        bp[0x1ec] = 3;
        check("pc: Secure Boot on", Boolean.TRUE.equals(SysInfo.secureBoot(bp, 4096)));
        bp[0x1ec] = 2;
        check("pc: Secure Boot off", Boolean.FALSE.equals(SysInfo.secureBoot(bp, 4096)));
        check("pc: watts in and out", SysInfo.watts(3900000, 11500).equals("45 W") && SysInfo.watts(-700000, 11500).equals("8.1 W"));
        check("pc: no watts from odd numbers", SysInfo.watts(Integer.MIN_VALUE, 11500).isEmpty() && SysInfo.watts(0, 11500).isEmpty() && SysInfo.watts(900000, 0).isEmpty());

        // ---- what the disk does
        String d1 = " 259 0 nvme0n1 10 0 1000 5 20 0 2000 9 0 1 1\n 259 1 nvme0n1p1 10 0 900 5 20 0 1900 9 0 1 1\n 8 0 sda 1 0 7 5 2 0 7 9 0 1 1\n";
        java.util.Set<String> own = java.util.Collections.singleton("nvme0n1");
        DiskStats ds = new DiskStats();
        check("disk: the first look has no speed yet", ds.rate(d1, own, 1000000000L) == null);
        long[] sp = ds.rate(d1.replace(" 1000 ", " 5000 ").replace(" 2000 ", " 3000 ").replace("0 7 5", "0 999 5"), own, 3000000000L);
        check("disk: bytes a second of the whole disk, no partition, no stick", sp != null && sp[0] == 1024000 && sp[1] == 256000);
        check("disk: counters that start again give nothing", ds.rate(d1, own, 4000000000L) == null);
        check("disk: no such disk, no file", ds.rate(d1, java.util.Collections.<String>emptySet(), 5000000000L) == null && ds.rate(null, own, 6000000000L) == null);
        check("disk: speeds", DiskStats.speed(0).equals("0 KB/s") && DiskStats.speed(2516582).equals("2.4 MB/s") && DiskStats.speed(300 << 20).equals("300 MB/s"));
        File blocks = new File(a[0], "block");
        for (String n : new String[] {"nvme0n1", "loop0", "dm-1"}) new File(blocks, n).mkdirs();
        File stick = new File(a[0], "usb1/block/sda");
        stick.mkdirs();
        Files.createSymbolicLink(new File(blocks, "sda").toPath(), stick.toPath().toAbsolutePath());
        check("disk: the laptop's own disks only", DiskStats.internal(blocks).equals(own) && DiskStats.internal(new File(a[0], "no")).isEmpty());

        // ---- processor load from the idle time of each core (µs), where /proc/stat is closed to apps
        File base = new File(a[0], "cpu");
        for (int c : new int[] {0, 1, 2, 10}) {
            put(new File(base, "cpu" + c + "/cpuidle/state0/time"), "0");
            put(new File(base, "cpu" + c + "/cpuidle/state1/time"), "1000");
            put(new File(base, "cpu" + c + "/cpufreq/scaling_cur_freq"), c == 2 ? "3400000" : "800000");
            put(new File(base, "cpu" + c + "/topology/core_id"), c == 10 ? "1" : c == 1 ? "0" : "" + c);
            put(new File(base, "cpu" + c + "/topology/physical_package_id"), "0");
        }
        put(new File(base, "cpufreq/x"), "");
        put(new File(base, "cpuidle/x"), "");
        int[] ids = CpuStats.cpus(base);
        check("cpu: threads in number order, other folders ignored", ids.length == 4 && ids[2] == 2 && ids[3] == 10);
        CpuStats id = new CpuStats();
        check("cpu: idle time, first look", id.fromIdle(base, ids, 0) == null);
        put(new File(base, "cpu0/cpuidle/state1/time"), "1501000");
        put(new File(base, "cpu1/cpuidle/state1/time"), "2001000");
        put(new File(base, "cpu10/cpuidle/state0/time"), "500000");
        l = id.fromIdle(base, ids, 2000000);
        check("cpu: idle time gives the load", l != null && near(l[0], 0.25, 1e-3) && near(l[1], 0, 1e-3) && near(l[3], 0.75, 1e-3));
        check("cpu: a core that did not move counts as asleep until it was busy", l != null && l[2] == 0f);
        put(new File(base, "cpu2/cpuidle/state1/time"), "3001000");
        l = id.fromIdle(base, ids, 4000000);
        check("cpu: a long sleep counts over its whole time (25% busy, not less than nothing)", l != null && near(l[2], 0.25, 1e-3));
        check("cpu: a busy core that did not move stays busy", l != null && l[3] == 1f && l[1] == 0f);
        check("cpu: no idle time at all gives nothing", new CpuStats().fromIdle(new File(a[0], "none"), new int[] {0}, 5) == null);
        check("cpu: fastest thread", CpuStats.fastest(base, ids) == 3400000 && CpuStats.fastest(new File(a[0], "none"), ids) == 0);
        int[] cores = CpuStats.cores(base, ids);
        check("cpu: two threads of one core share its number", cores[0] == cores[1] && cores[2] != cores[0] && cores[3] != cores[0] && cores[3] != cores[2]);
        float[] pc = CpuStats.byCore(new float[] {0.2f, 0.4f, 1f, 0f}, cores);
        check("cpu: load of a core is its threads' average", pc.length == 3 && near(pc[0], 0.3, 1e-6) && pc[1] == 1f && pc[2] == 0f);
        check("cpu: average", near(CpuStats.average(new float[] {0f, 1f, 0.5f, 0.5f}), 0.5, 1e-6) && CpuStats.average(new float[0]) == 0f);

        // ---- the graphics chip's name
        check("gpu: Intel, Mesa", "Intel Iris Xe Graphics (TGL GT2)".equals(SysInfo.gpuName("Mesa Intel(R) Iris(R) Xe Graphics (TGL GT2)")));
        check("gpu: AMD, Mesa", "AMD Radeon Graphics".equals(SysInfo.gpuName("AMD Radeon Graphics (radeonsi, raven, ACO, DRM 3.64, 6.18.70)")));
        check("gpu: through ANGLE", "Intel UHD Graphics 620 (KBL GT2)".equals(SysInfo.gpuName(
                "ANGLE (Intel, Vulkan 1.4.305 (Intel(R) UHD Graphics 620 (KBL GT2) (0x00005917)), Mesa 26.3.3)")));
        check("gpu: none", SysInfo.gpuName(null) == null && SysInfo.gpuName(" ") == null);

        // ---- the speaker presets: the app's numbers are the files' numbers
        File[] inis = new File(a[1]).listFiles((d, n) -> n.endsWith(".ini"));
        int same = 0;
        for (File f : inis) {
            String n = f.getName().replace(".ini", "");
            double[] want = eq(f, false), got = SoundCurve.filters(n);
            boolean ok = got != null && got.length == want.length && java.util.Arrays.equals(want, eq(f, true));
            for (int i = 0; ok && i < want.length; i++) ok = got[i] == want[i];
            check("sound: " + n + " has the numbers of its file", ok);
            if (ok) same++;
        }
        check("sound: every preset file is known, and no other", inis.length == same && SoundCurve.count() == inis.length);

        // ---- which file a choice means (hook.sh dessert_speaker_dsp)
        check("sound: Automatic is Balanced on the 7320 and the Surface Laptop 3", "latitude_7320_balanced".equals(SoundCurve.file("auto", "Latitude 7320 Detachable"))
                && "laptop_balanced".equals(SoundCurve.file("auto", "Surface Laptop 3")));
        check("sound: Automatic is no tuning elsewhere", SoundCurve.file("auto", "Inspiron 15 3520") == null && SoundCurve.file("auto", null) == null);
        check("sound: Flat, and a value set by hand that does not exist, draw nothing", SoundCurve.file("flat", "") == null && SoundCurve.file("loud", "") == null);
        check("sound: each laptop's own file, else the one for all laptops", "latitude_7320_movie".equals(SoundCurve.file("movie", "Latitude 7320 Detachable"))
                && "laptop_movie".equals(SoundCurve.file("movie", "XPS 13 9350"))
                && "dsp_bass".equals(SoundCurve.file("bass", "Microsoft Surface Laptop, 7th Edition"))
                && "laptop_movie".equals(SoundCurve.file("movie", "Microsoft Surface Laptop, 7th Edition")));

        // ---- the response
        check("sound: a peak filter gives its dB at its own frequency", near(SoundCurve.db(new double[] {6, 1000, 1, 4}, 1000), 4, 0.01)
                && near(SoundCurve.db(new double[] {6, 1000, 1, 4}, 30), 0, 0.1));
        check("sound: shelves", near(SoundCurve.db(new double[] {4, 200, 0, 5}, 20), 5, 0.1) && near(SoundCurve.db(new double[] {4, 200, 0, 5}, 8000), 0, 0.1)
                && near(SoundCurve.db(new double[] {5, 8000, 0.7, 3}, 23000), 3, 0.2) && near(SoundCurve.db(new double[] {5, 8000, 0.7, 3}, 100), 0, 0.1));
        check("sound: the high-pass is 3 dB down at its frequency", near(SoundCurve.db(new double[] {2, 100, 0, 0}, 100), -3.01, 0.05)
                && SoundCurve.db(new double[] {2, 100, 0, 0}, 25) < -20);
        check("sound: no filters is a flat line", SoundCurve.db(null, 1000) == 0);
        float[] bass = SoundCurve.bands("laptop_bass"), voc = SoundCurve.bands("laptop_vocal"), flat = SoundCurve.bands(null);
        boolean zero = true;
        for (float f : flat) zero &= f == 0f;
        check("sound: the bands differ from preset to preset", bass.length == SoundCurve.BANDS.length && bass[3] > 3 && voc[2] < -2 && voc[6] > 2 && zero);

        System.out.println(fails == 0 ? "DASHBOARD_JAVA_PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
