package org.dessert86.pccast;

/** One Linux input_event triple (type, code, value). The helper writes these to /dev/uinput. */
public final class Ev {
    public final int type;
    public final int code;
    public final int value;
    public Ev(int type, int code, int value) { this.type = type; this.code = code; this.value = value; }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Ev)) return false;
        Ev e = (Ev) o;
        return type == e.type && code == e.code && value == e.value;
    }
    @Override public int hashCode() { return (type * 31 + code) * 31 + value; }
    @Override public String toString() { return "Ev(" + type + "," + code + "," + value + ")"; }
}
