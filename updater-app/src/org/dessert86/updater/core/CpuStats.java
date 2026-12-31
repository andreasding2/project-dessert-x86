package org.dessert86.updater.core;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * The processor card's numbers, from files an app may open (DashboardTest checks this): the load of each thread between two looks, from
 * /proc/stat, or where SELinux closes that, from the time each thread spent idle (/sys/devices/system/cpu/cpuN/cpuidle). One object keeps the
 * last look of one of the two; nothing here is static state.
 */
public final class CpuStats {
    private long[][] last;      // /proc/stat: {busy, all} of each thread
    private long[] idle, since; // cpuidle: the idle time (µs) and when it last moved
    private float[] was;

    /** The load (0-1) of each thread since the last call with /proc/stat's text; null on the first call and when nothing can be said. */
    public float[] fromStat(String text) {
        long[][] now = new long[0][];
        if (text != null) for (String line : text.split("\n")) {
            if (!line.matches("cpu[0-9]+ .*")) continue;
            String[] v = line.trim().split("\\s+");
            if (v.length < 6) continue;
            try {
                long all = 0;
                for (int i = 1; i < v.length && i <= 8; i++) all += Long.parseLong(v[i]);   // (guest time is part of user time)
                now = Arrays.copyOf(now, now.length + 1);
                now[now.length - 1] = new long[] {all - Long.parseLong(v[4]) - Long.parseLong(v[5]), all};
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (now.length == 0) return null;
        long[][] old = last;
        last = now;
        if (old == null || old.length != now.length) return null;
        float[] r = new float[now.length];
        boolean moved = false;
        for (int i = 0; i < r.length; i++) {
            long all = now[i][1] - old[i][1];
            if (all <= 0) continue;
            moved = true;
            r[i] = clamp((now[i][0] - old[i][0]) / (float) all);
        }
        return moved ? r : null;
    }

    /**
     * The same from the idle times under base (/sys/devices/system/cpu), at the time nowUs. The kernel adds a sleep only when it ends: a
     * thread whose time did not move was asleep or busy all along, so it counts as what it was before, and the next change counts over the
     * whole time since the last one.
     */
    public float[] fromIdle(File base, int[] cpus, long nowUs) {
        long[] now = new long[cpus.length];
        boolean any = false;
        for (int i = 0; i < cpus.length; i++) {
            File[] states = new File(base, "cpu" + cpus[i] + "/cpuidle").listFiles((d, n) -> n.startsWith("state"));
            now[i] = -1;
            if (states == null) continue;
            for (File s : states) {
                long t = number(new File(s, "time"));
                if (t >= 0) now[i] = Math.max(0, now[i]) + t;
            }
            any |= now[i] >= 0;
        }
        if (!any) return null;
        if (idle == null || idle.length != now.length) {
            idle = now;
            since = new long[now.length];
            Arrays.fill(since, nowUs);
            was = new float[now.length];
            return null;
        }
        float[] r = new float[now.length];
        for (int i = 0; i < r.length; i++) {
            if (now[i] < 0) { idle[i] = -1; since[i] = nowUs; was[i] = 0f; continue; }   // switched off
            long d = now[i] - idle[i], t = nowUs - since[i];
            if (idle[i] < 0) { r[i] = 0f; idle[i] = now[i]; since[i] = nowUs; was[i] = 0f; continue; }
            if (d == 0 || t <= 0) { r[i] = was[i] >= 0.5f ? 1f : 0f; continue; }
            r[i] = clamp(1f - d / (float) t);
            idle[i] = now[i];
            since[i] = nowUs;
            was[i] = r[i];
        }
        return r;
    }

    /** The numbers of the threads under base, in order. */
    public static int[] cpus(File base) {
        String[] n = base.list((d, f) -> f.matches("cpu[0-9]{1,4}"));
        if (n == null) return new int[0];
        int[] r = new int[n.length];
        for (int i = 0; i < n.length; i++) r[i] = Integer.parseInt(n[i].substring(3));
        Arrays.sort(r);
        return r;
    }

    /** For each thread the core it belongs to, counted from 0; a thread that does not say is a core of its own. */
    public static int[] cores(File base, int[] cpus) {
        Map<String, Integer> seen = new HashMap<>();
        int[] r = new int[cpus.length];
        for (int i = 0; i < cpus.length; i++) {
            File t = new File(base, "cpu" + cpus[i] + "/topology");
            long core = number(new File(t, "core_id"));
            String k = core < 0 ? "cpu" + cpus[i] : number(new File(t, "physical_package_id")) + ":" + core;
            if (!seen.containsKey(k)) seen.put(k, seen.size());
            r[i] = seen.get(k);
        }
        return r;
    }

    /** The clock (kHz) of the fastest thread right now, 0 if no thread says. */
    public static long fastest(File base, int[] cpus) {
        long m = 0;
        for (int c : cpus) m = Math.max(m, number(new File(base, "cpu" + c + "/cpufreq/scaling_cur_freq")));
        return m;
    }

    /** The load of each core: the average of its threads. */
    public static float[] byCore(float[] load, int[] cores) {
        int n = 0;
        for (int c : cores) n = Math.max(n, c + 1);
        float[] sum = new float[n];
        int[] k = new int[n];
        for (int i = 0; i < load.length && i < cores.length; i++) { sum[cores[i]] += load[i]; k[cores[i]]++; }
        for (int i = 0; i < n; i++) if (k[i] > 0) sum[i] /= k[i];
        return sum;
    }

    public static float average(float[] v) {
        float s = 0;
        for (float f : v) s += f;
        return v.length == 0 ? 0f : s / v.length;
    }

    private static float clamp(float f) { return Math.max(0f, Math.min(1f, f)); }

    /** The number in a small file, -1 if there is none. */
    public static long number(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[32];
            int n = in.read(b);
            return n <= 0 ? -1 : Long.parseLong(new String(b, 0, n, StandardCharsets.US_ASCII).trim());
        } catch (Exception e) {
            return -1;
        }
    }
}
