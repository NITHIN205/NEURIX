package neurix.apps;

/** A command failed; the message is shown to the user. */
class ShellException extends RuntimeException {
    ShellException(String message) { super(message); }
}
