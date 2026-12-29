package java.lang;

public class Object {
    public Object() {}
    public String toString() { return neurix.vm.VM.className(this); }
    public boolean equals(Object o) { return this == o; }
    public int hashCode() { return neurix.hw.Native.addressOf(this) >>> 4; }
}
