package org.dessert86.updater.core;

/** Spreads cards over columns so that the columns end at about the same height; in each column the cards keep their order. */
public final class Spread {
    private Spread() {}

    /** The column (0 ..< n) of each card. The highest cards are placed first, each in the lowest column, then cards
     *  move or change places while that makes the columns more even. Card 0 is always in column 0. */
    public static int[] columns(int[] height, int n) {
        int count = height.length;
        int[] column = new int[count], sum = new int[n];
        boolean[] placed = new boolean[count];
        for (int k = 0; k < count; k++) {
            int next = -1;
            for (int i = 0; i < count; i++) if (!placed[i] && (next < 0 || height[i] > height[next])) next = i;
            int low = 0;
            for (int c = 1; c < n; c++) if (sum[c] < sum[low]) low = c;
            placed[next] = true;
            column[next] = low;
            sum[low] += height[next];
        }
        while (better(height, column, sum)) { }
        // the columns from left to right in the order of their first cards
        int[] name = new int[n];
        java.util.Arrays.fill(name, -1);
        int used = 0;
        for (int i = 0; i < count; i++) {
            if (name[column[i]] < 0) name[column[i]] = used++;
            column[i] = name[column[i]];
        }
        return column;
    }

    /** The one move of a card, or change of two cards, that makes the columns most even (the least sum of squares); false: none does. */
    private static boolean better(int[] height, int[] column, int[] sum) {
        long best = 0;
        int from = -1, with = -1, to = -1;
        for (int i = 0; i < height.length; i++) {
            for (int j = -1; j < height.length; j++) {
                for (int c = 0; c < sum.length; c++) {
                    if (c == column[i] || (j >= 0 && column[j] != c)) continue;
                    long d = height[i] - (j < 0 ? 0 : height[j]), a = sum[column[i]], b = sum[c];
                    long gain = a * a + b * b - (a - d) * (a - d) - (b + d) * (b + d);
                    if (gain > best) { best = gain; from = i; with = j; to = c; }
                }
            }
        }
        if (from < 0) return false;
        int old = column[from], d = height[from] - (with < 0 ? 0 : height[with]);
        sum[old] -= d;
        sum[to] += d;
        column[from] = to;
        if (with >= 0) column[with] = old;
        return true;
    }
}
