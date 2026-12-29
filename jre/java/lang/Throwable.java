package java.lang;

public class Throwable {
    private final String message;
    public Throwable() { this(null); }
    public Throwable(String message) { this.message = message; }
    public String getMessage() { return message; }
    public String toString() { return message == null ? neurix.vm.VM.className(this) : neurix.vm.VM.className(this) + ": " + message; }
}
