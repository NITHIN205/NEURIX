package neurix.fs;

import java.util.ArrayList;

/** A file or directory. */
public final class Node {
    public final String name; public final boolean directory; Node parent; boolean removed;
    final ArrayList<Node> children; private byte[] data = new byte[0]; private int size;

    Node(String name, boolean directory, Node parent) { this.name = name; this.directory = directory; this.parent = parent; children = directory ? new ArrayList<>() : null; }

    public int size() { return size; }
    public ArrayList<Node> children() { return children; }
    public String read() { return new String(data, 0, size); }
    public void write(String s, boolean append) {
        int at = append ? size : 0, n = at + s.length();
        if (n > data.length) { byte[] b = new byte[n * 2]; System.arraycopy(data, 0, b, 0, at); data = b; }
        for (int i = 0; i < s.length(); i++) data[at + i] = (byte) s.charAt(i);
        size = n;
    }
    public String path() {
        if (parent == this) return "/";
        String s = ""; for (Node n = this; n.parent != n; n = n.parent) s = "/" + n.name + s;
        return s;
    }
    /** If this directory, or one above it, was removed: the nearest one that still exists. */
    public Node surviving() { Node r = this; for (Node n = this; n.parent != n; n = n.parent) if (n.removed) r = n.parent; return r; }
}
