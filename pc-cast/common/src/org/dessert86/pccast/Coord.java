package org.dessert86.pccast;

/**
 * Coordinate scaling. The phone sends touches in per-mille (0..1000) of its view, so the wire format is
 * resolution-independent; the laptop converts to the absolute 0..32767 range of the virtual uinput pointer, and the
 * kernel/input stack maps that onto the real display. Out-of-range input clamps to the edge.
 */
public final class Coord {
    private Coord() {}

    public static final int ABS_MAX = 32767;

    public static int toAbs(int perMille) {
        if (perMille <= 0) return 0;
        if (perMille >= 1000) return ABS_MAX;
        return (int) Math.round(perMille * (double) ABS_MAX / 1000.0);
    }
}
