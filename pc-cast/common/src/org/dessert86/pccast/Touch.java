package org.dessert86.pccast;

/** One touch event from the phone: action, pointer id, and position in per-mille (0..1000) of the view. */
public final class Touch {
    public final int action;
    public final int pointerId;
    public final int xPerMille;
    public final int yPerMille;
    public Touch(int action, int pointerId, int xPerMille, int yPerMille) {
        this.action = action; this.pointerId = pointerId;
        this.xPerMille = xPerMille; this.yPerMille = yPerMille;
    }
}
