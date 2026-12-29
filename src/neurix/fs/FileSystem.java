package neurix.fs;

import java.util.ArrayList;
import neurix.Config;

/** A tree of files kept in memory; it is empty again after a restart. */
public final class FileSystem {
    public static final int MAX_NAME = 31;
    private static final Node root = new Node("", true, null);

    public static void init() {
        root.parent = root;
        create(root, "home", true); create(root, "etc", true); create(root, "tmp", true);
        create(root, "etc/version", false).write(Config.NAME + " " + Config.VERSION + "\n", false);
        create(root, "home/welcome.txt", false).write("Welcome to " + Config.NAME + ".\n\nType 'help' to list the commands.\nFiles live in memory, so they are gone after a restart.\n", false);
    }
    private static Node step(Node at, String name) {
        if (name.isEmpty() || name.equals(".")) return at;
        if (name.equals("..")) return at.parent;
        for (Node c : at.children) if (c.name.equals(name)) return c;
        return null;
    }
    /** Returns null if nothing is there. */
    public static Node find(Node from, String path) {
        Node at = path.startsWith("/") ? root : from;
        while (at != null && !path.isEmpty()) {
            if (!at.directory) return null;
            int slash = path.indexOf('/');
            at = step(at, slash < 0 ? path : path.substring(0, slash));
            path = slash < 0 ? "" : path.substring(slash + 1);
        }
        return at;
    }
    public static Node get(Node from, String path) { Node n = find(from, path); if (n == null) throw new FileException(path + ": not found"); return n; }
    public static Node getFile(Node from, String path) { Node n = get(from, path); if (n.directory) throw new FileException(path + ": is a directory"); return n; }
    public static Node getDirectory(Node from, String path) { Node n = get(from, path); if (!n.directory) throw new FileException(path + ": is not a directory"); return n; }

    public static Node create(Node from, String path, boolean directory) {
        String full = path;
        while (path.length() > 1 && path.endsWith("/")) path = path.substring(0, path.length() - 1);
        int slash = path.lastIndexOf('/'); String name = path.substring(slash + 1);
        Node in = slash < 0 ? from : find(from, path.substring(0, slash + 1));
        if (in == null || !in.directory) throw new FileException(full + ": no such directory");
        if (name.isEmpty() || step(in, name) != null) throw new FileException(full + ": already exists");
        if (name.length() > MAX_NAME) throw new FileException("name is too long (" + MAX_NAME + " characters at most)");
        Node n = new Node(name, directory, in); ArrayList<Node> c = in.children; int at = 0;
        while (at < c.size() && c.get(at).name.compareTo(name) < 0) at++;                          // keep names sorted
        c.add(at, n);
        return n;
    }
    /** Opens a file for writing, creating it if needed. */
    public static Node open(Node from, String path) { return find(from, path) == null ? create(from, path, false) : getFile(from, path); }
    public static void remove(Node n, boolean recursive) {
        if (n == root) throw new FileException("cannot remove the root directory");
        if (n.directory && !n.children.isEmpty() && !recursive) throw new FileException(n.name + ": directory is not empty (use rm -r)");
        n.parent.children.remove(n); n.removed = true;
    }
    public static void copy(Node from, String source, String target, boolean move) {
        Node a = getFile(from, source), b = find(from, target);
        if (b != null && b.directory) b = open(b, a.name); else if (b == null) b = create(from, target, false);
        if (a == b) return;
        b.write(a.read(), false);
        if (move) remove(a, false);
    }
}
