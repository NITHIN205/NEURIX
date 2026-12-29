package java.lang;

public final class System {
    /** Copies between two arrays of the same type. */
    public static void arraycopy(Object from, int at, Object to, int dest, int n) { neurix.vm.VM.copyArray(from, at, to, dest, n); }
}
