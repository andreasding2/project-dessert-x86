package org.dessert86.pccast;

/** The downstream (laptop->phone) length-prefixed frame header: a type and the payload byte count. */
public final class FrameHeader {
    public final int type;
    public final int len;
    public FrameHeader(int type, int len) { this.type = type; this.len = len; }
}
