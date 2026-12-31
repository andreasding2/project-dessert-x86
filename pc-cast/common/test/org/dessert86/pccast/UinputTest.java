package org.dessert86.pccast;

import java.util.Arrays;
import java.util.List;

/** Tests the ordered uinput event sequence produced for a single absolute pointer gesture. */
public class UinputTest {
    static int fails = 0;
    static void check(String m, boolean c) { if (c) System.out.println("ok - " + m); else { System.out.println("FAIL: " + m); fails++; } }

    static boolean eq(List<Ev> got, Ev... want) { return got.equals(Arrays.asList(want)); }

    public static void main(String[] a) {
        int ABS = UinputEvents.EV_ABS, KEY = UinputEvents.EV_KEY, SYN = UinputEvents.EV_SYN;
        int AX = UinputEvents.ABS_X, AY = UinputEvents.ABS_Y, BTN = UinputEvents.BTN_TOUCH, RPT = UinputEvents.SYN_REPORT;

        check("down sequence", eq(UinputEvents.gesture(Proto.ACTION_DOWN, 10, 20),
                new Ev(ABS, AX, 10), new Ev(ABS, AY, 20), new Ev(KEY, BTN, 1), new Ev(SYN, RPT, 0)));
        check("move sequence", eq(UinputEvents.gesture(Proto.ACTION_MOVE, 5, 6),
                new Ev(ABS, AX, 5), new Ev(ABS, AY, 6), new Ev(SYN, RPT, 0)));
        check("up sequence ignores coords, still ends in SYN", eq(UinputEvents.gesture(Proto.ACTION_UP, 999, 999),
                new Ev(KEY, BTN, 0), new Ev(SYN, RPT, 0)));

        System.out.println(fails == 0 ? "PCCAST_UINPUT_TEST_PASS" : ("PCCAST_UINPUT_TEST_FAIL " + fails));
        if (fails != 0) System.exit(1);
    }
}
