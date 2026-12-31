package org.dessert86.updater.core;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Plain-Java parsing behind the main page's PC info, memory and storage cards (the app reads the files; CoreTest checks this).
 * Nothing here reads serial numbers or other identifiers.
 */
public final class SysInfo {
    private SysInfo() {}

    /** /proc/meminfo as name to bytes ("MemTotal:  16314916 kB" gives MemTotal = 16314916 * 1024). */
    public static Map<String, Long> meminfo(String text) {
        Map<String, Long> m = new LinkedHashMap<>();
        if (text == null) return m;
        for (String line : text.split("\n")) {
            int c = line.indexOf(':');
            if (c <= 0) continue;
            String[] v = line.substring(c + 1).trim().split("\\s+");
            if (v.length == 0 || v[0].isEmpty()) continue;
            try {
                long n = Long.parseLong(v[0]);
                if (v.length > 1 && v[1].equalsIgnoreCase("kB")) n *= 1024;
                m.put(line.substring(0, c).trim(), n);
            } catch (NumberFormatException ignored) {
                // not a number: skip
            }
        }
        return m;
    }

    /** Memory in bytes: total, available (MemAvailable, or free + cached on old kernels), swap total and free (zram). */
    public static final class Memory {
        public long total, available, swapTotal, swapFree;
        public long used() { return Math.max(0, total - available); }
        public long swapUsed() { return Math.max(0, swapTotal - swapFree); }
        /** Share of RAM in use, 0-1. */
        public float usedFraction() { return total > 0 ? Math.min(1f, used() / (float) total) : 0f; }
    }

    public static Memory memory(String meminfo) {
        Map<String, Long> m = meminfo(meminfo);
        Memory r = new Memory();
        r.total = m.getOrDefault("MemTotal", 0L);
        Long avail = m.get("MemAvailable");
        r.available = avail != null ? avail
                : m.getOrDefault("MemFree", 0L) + m.getOrDefault("Cached", 0L) + m.getOrDefault("Buffers", 0L);
        r.available = Math.min(r.available, r.total);
        r.swapTotal = m.getOrDefault("SwapTotal", 0L);
        r.swapFree = Math.min(m.getOrDefault("SwapFree", 0L), r.swapTotal);
        return r;
    }

    /**
     * The processor's name from /proc/cpuinfo ("model name"; on ARM "Hardware", else "Processor"), with the trademark marks and
     * repeated spaces removed; null if none.
     */
    public static String cpuName(String cpuinfo) {
        if (cpuinfo == null) return null;
        String model = null, hw = null, proc = null;
        for (String line : cpuinfo.split("\n")) {
            int c = line.indexOf(':');
            if (c <= 0) continue;
            String k = line.substring(0, c).trim(), v = line.substring(c + 1).trim();
            if (v.isEmpty()) continue;
            if (k.equals("model name") && model == null) model = v;
            else if (k.equals("Hardware") && hw == null) hw = v;
            else if (k.equals("Processor") && proc == null) proc = v;
        }
        String found = model != null ? model : hw != null ? hw : proc;
        if (found == null) return null;
        return found.replace("(R)", "").replace("(TM)", "").replace("(tm)", "").replaceAll("\\s+", " ").trim();
    }

    /**
     * The graphics chip from OpenGL's renderer name: without the driver's words around it ("ANGLE (...)", "Mesa", the list of versions AMD's
     * driver adds). null if there is none.
     */
    public static String gpuName(String renderer) {
        if (renderer == null || renderer.trim().isEmpty()) return null;
        String s = renderer.trim();
        java.util.regex.Matcher v = java.util.regex.Pattern.compile("Vulkan [0-9.]+ \\((.+) \\(0x[0-9A-Fa-f]+\\)\\)").matcher(s);
        if (v.find()) s = v.group(1);
        else if (s.startsWith("ANGLE (")) {
            String[] p = s.substring(7).split(", ");
            if (p.length > 1) s = p[1];
        }
        s = s.replace("(R)", "").replace("(TM)", "").replaceAll("^Mesa ", "").replaceAll(" \\([^()]*,[^()]*\\)", "");
        return s.replaceAll("\\s+", " ").trim();
    }

    /** The first line of a small file's text. */
    public static String firstLine(String s) {
        int nl = s.indexOf('\n');
        return (nl >= 0 ? s.substring(0, nl) : s).trim();
    }

    /** Uptime as "3 d 4 h", "4 h 12 min" or "12 min". */
    public static String duration(long millis) {
        long min = Math.max(0, millis / 60000), h = min / 60, d = h / 24;
        if (d > 0) return d + " d " + (h % 24) + " h";
        if (h > 0) return h + " h " + (min % 60) + " min";
        return min + " min";
    }

    /** A clock in kHz (cpufreq) as "4.2 GHz" / "800 MHz". */
    public static String clock(long khz) {
        if (khz >= 1_000_000) return String.format(Locale.ROOT, "%.1f GHz", khz / 1_000_000.0);
        return (khz / 1000) + " MHz";
    }

    /** Whole percent of part in total, 0-100 (0 when total is 0). */
    public static int percent(long part, long total) {
        if (total <= 0) return 0;
        return (int) Math.max(0, Math.min(100, Math.round(part * 100.0 / total)));
    }

    /** Secure Boot from the kernel's boot data (/sys/kernel/boot_params/data, "secure_boot" at 0x1ec: 2 off, 3 on), or null. */
    public static Boolean secureBoot(byte[] params, int size) {
        int v = size > 0x1ec ? params[0x1ec] : 0;
        return v == 3 ? Boolean.TRUE : v == 2 ? Boolean.FALSE : null;
    }

    /** The power that goes in or out of the battery (µA, mV), "" when the numbers make no sense for a laptop. */
    public static String watts(int microAmps, int milliVolts) {
        double w = microAmps == Integer.MIN_VALUE ? 0 : Math.abs((double) microAmps) * milliVolts / 1e9;
        return w < 0.5 || w > 250 || milliVolts <= 0 ? "" : String.format(java.util.Locale.ROOT, w < 10 ? "%.1f W" : "%.0f W", w);
    }
}
