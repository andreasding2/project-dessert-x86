package org.dessert86.pccast;

/** The phone's opening message: protocol version and the 6-digit session code. */
public final class Hello {
    public final int version;
    public final int code;
    public Hello(int version, int code) { this.version = version; this.code = code; }
}
