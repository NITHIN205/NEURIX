package neurix.ui;

public record Rect(int x, int y, int w, int h) {
    public boolean isEmpty() { return w <= 0 || h <= 0; }
    public boolean contains(int px, int py) { return px >= x && py >= y && px < x + w && py < y + h; }
    public boolean contains(Rect r) { return r.x >= x && r.y >= y && r.x + r.w <= x + w && r.y + r.h <= y + h; }
    public boolean overlaps(Rect r) { return x < r.x + r.w && r.x < x + w && y < r.y + r.h && r.y < y + h; }
    public Rect and(Rect r) {
        int ax = Math.max(x, r.x), ay = Math.max(y, r.y);
        return new Rect(ax, ay, Math.max(0, Math.min(x + w, r.x + r.w) - ax), Math.max(0, Math.min(y + h, r.y + r.h) - ay));
    }
    public Rect or(Rect r) {
        int ax = Math.min(x, r.x), ay = Math.min(y, r.y);
        return new Rect(ax, ay, Math.max(x + w, r.x + r.w) - ax, Math.max(y + h, r.y + r.h) - ay);
    }
    public Rect move(int dx, int dy) { return new Rect(x + dx, y + dy, w, h); }
    public Rect grow(int d) { return new Rect(x - d, y - d, w + 2 * d, h + 2 * d); }
}
