package neurix.apps;

/** Works out expressions such as (2 + 3) * 4 on 64-bit whole numbers, by recursive descent. */
final class Calculator {
    private final String s; private int at, depth;
    private Calculator(String s) { this.s = s; }

    static long evaluate(String s) {
        Calculator c = new Calculator(s); long v = c.sum();
        if (c.peek() != 0) throw new ShellException("unexpected '" + c.peek() + "'");
        return v;
    }
    private char peek() { while (at < s.length() && s.charAt(at) == ' ') at++; return at < s.length() ? s.charAt(at) : 0; }
    private long sum() {
        long a = product();
        for (char o; (o = peek()) == '+' || o == '-';) {
            at++; long b = product(), r = o == '+' ? a + b : a - b;
            if (o == '+' ? ((a ^ r) & (b ^ r)) < 0 : ((a ^ b) & (a ^ r)) < 0) throw tooLarge();
            a = r;
        }
        return a;
    }
    private long product() {
        long a = value();
        for (char o; (o = peek()) == '*' || o == '/' || o == '%';) {
            at++; long b = value();
            if (o == '*') { long r = a * b; if (a != 0 && (r / a != b || a == -1 && b == Long.MIN_VALUE)) throw tooLarge(); a = r; }
            else a = o == '/' ? a / b : a % b;                           // dividing by zero throws ArithmeticException by itself
        }
        return a;
    }
    private long value() {
        if (++depth > 100) throw new ShellException("too deeply nested");
        long v; char c = peek();
        if (c == '-') { at++; v = -value(); }
        else if (c == '(') { at++; v = sum(); if (peek() != ')') throw new ShellException("missing )"); at++; }
        else {
            int from = at; while (at < s.length() && s.charAt(at) >= '0' && s.charAt(at) <= '9') at++;
            if (from == at) throw new ShellException("expected a number");
            v = Long.parseLong(s.substring(from, at));
        }
        depth--;
        return v;
    }
    private static ShellException tooLarge() { return new ShellException("result is too large"); }
}
