package org.dessert86.updater.core;

import java.io.File;
import java.util.Set;
import java.util.TreeSet;

/** What the laptop's own disks read and write, from /proc/diskstats (DashboardTest checks this). One object keeps the last look. */
public final class DiskStats {
    private long read, written, at;
    private String of = "";

    /** The disks inside the laptop (sysBlock: /sys/block): no partitions, no USB sticks, no loop devices. Empty when nothing can be read. */
    public static Set<String> internal(File sysBlock) {
        Set<String> r = new TreeSet<>();
        String[] all = sysBlock.list();
        if (all != null) for (String n : all) {
            if (!n.matches("nvme[0-9]+n[0-9]+|sd[a-z]+|mmcblk[0-9]+")) continue;
            try {
                if (!new File(sysBlock, n).getCanonicalPath().contains("/usb")) r.add(n);
            } catch (java.io.IOException e) {
                // not this one
            }
        }
        return r;
    }

    /** Bytes per second {read, written} since the last call with the file's text (nanos: a clock); null on the first call and when nothing can be said. */
    public long[] rate(String text, Set<String> disks, long nanos) {
        long r = 0, w = 0;
        StringBuilder found = new StringBuilder();
        if (text != null) for (String line : text.split("\n")) {
            String[] v = line.trim().split("\\s+");
            if (v.length < 10 || !disks.contains(v[2])) continue;
            try {
                r += Long.parseLong(v[5]) * 512;    // always sectors of 512 bytes, whatever the disk has
                w += Long.parseLong(v[9]) * 512;
            } catch (NumberFormatException e) {
                return null;
            }
            found.append(v[2]).append(' ');
        }
        if (found.length() == 0) return null;
        long dr = r - read, dw = w - written, dt = nanos - at;
        boolean same = found.toString().equals(of);
        read = r;
        written = w;
        at = nanos;
        of = found.toString();
        return !same || dt <= 0 || dr < 0 || dw < 0 ? null : new long[] {Math.round(dr * 1e9 / dt), Math.round(dw * 1e9 / dt)};
    }

    public static String speed(long bytes) { return bytes < 1024 ? "0 KB/s" : bytes < 10 << 20 && bytes >= 1 << 20
            ? String.format(java.util.Locale.ROOT, "%.1f MB/s", bytes / (double) (1 << 20)) : Util.size(bytes) + "/s"; }
}
