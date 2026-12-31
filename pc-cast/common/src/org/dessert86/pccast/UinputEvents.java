package org.dessert86.pccast;

import java.util.ArrayList;
import java.util.List;

/**
 * The authoritative uinput event sequence for a single absolute-pointer gesture. The root C helper
 * (pc-cast/helper/uinput_helper.c) mirrors this ordering exactly; keep the two in step.
 *
 * Linux input constants (from <linux/input-event-codes.h>). The virtual device reports ABS_X/ABS_Y in the 0..32767
 * range (see Coord.ABS_MAX) plus BTN_TOUCH; every report ends with EV_SYN/SYN_REPORT.
 */
public final class UinputEvents {
    private UinputEvents() {}

    public static final int EV_SYN = 0x00;
    public static final int EV_KEY = 0x01;
    public static final int EV_ABS = 0x03;
    public static final int SYN_REPORT = 0x00;
    public static final int BTN_TOUCH = 0x14a;
    public static final int ABS_X = 0x00;
    public static final int ABS_Y = 0x01;

    /** The ordered events for one gesture step. UP ignores the coordinates. Always ends with a SYN_REPORT. */
    public static List<Ev> gesture(int action, int absX, int absY) {
        List<Ev> out = new ArrayList<>(4);
        switch (action) {
            case Proto.ACTION_DOWN:
                out.add(new Ev(EV_ABS, ABS_X, absX));
                out.add(new Ev(EV_ABS, ABS_Y, absY));
                out.add(new Ev(EV_KEY, BTN_TOUCH, 1));
                break;
            case Proto.ACTION_MOVE:
                out.add(new Ev(EV_ABS, ABS_X, absX));
                out.add(new Ev(EV_ABS, ABS_Y, absY));
                break;
            case Proto.ACTION_UP:
                out.add(new Ev(EV_KEY, BTN_TOUCH, 0));
                break;
            default:
                throw new IllegalArgumentException("bad action " + action);
        }
        out.add(new Ev(EV_SYN, SYN_REPORT, 0));
        return out;
    }
}
