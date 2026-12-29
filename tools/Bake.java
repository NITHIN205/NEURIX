import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.*;
import java.nio.file.*;

/** Draws the fonts and icons into one binary file for the kernel. The result is kept in assets/, so a normal build does not run this. */
public class Bake {
    static final ByteArrayOutputStream out = new ByteArrayOutputStream();
    static final Color INK = new Color(0x141925), CREAM = new Color(0xfbf4e8), WHITE = new Color(0xe6e9f0);
    interface Draw { void on(Graphics2D g); }

    static void put(int v) { out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()); }
    static Graphics2D pen(BufferedImage i) {
        Graphics2D g = i.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }
    static void font(String file, float size) throws Exception {
        Font f = Font.createFont(Font.TRUETYPE_FONT, new File(file)).deriveFont(size);
        BufferedImage im = new BufferedImage(96, 96, BufferedImage.TYPE_BYTE_GRAY); Graphics2D g = pen(im); g.setFont(f);
        FontMetrics m = g.getFontMetrics(); int ascent = m.getAscent(); ByteArrayOutputStream px = new ByteArrayOutputStream();
        put(ascent + m.getDescent()); put(ascent);
        for (char c = 32; c < 127; c++) {
            g.setColor(Color.BLACK); g.fillRect(0, 0, 96, 96); g.setColor(Color.WHITE); g.drawString("" + c, 16, 16 + ascent);
            int x0 = 96, y0 = 96, x1 = -1, y1 = -1;
            for (int y = 0; y < 96; y++) for (int x = 0; x < 96; x++) if (im.getRaster().getSample(x, y, 0) > 0) { x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y); }
            boolean blank = x1 < 0; int w = blank ? 0 : x1 - x0 + 1, h = blank ? 0 : y1 - y0 + 1;
            put(w); put(h); put(blank ? 0 : x0 - 16); put(blank ? 0 : y0 - 16); put(m.charWidth(c)); put(px.size());
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px.write(im.getRaster().getSample(x0 + x, y0 + y, 0));
        }
        put(px.size()); while (px.size() % 4 != 0) px.write(0); out.writeBytes(px.toByteArray());
    }
    /** Draws on a square of the given design size and stores it at `size` pixels. */
    static void icon(double design, int size, Draw d) {
        int k = 8; BufferedImage big = new BufferedImage(size * k, size * k, BufferedImage.TYPE_INT_ARGB); Graphics2D g = pen(big);
        g.scale(size * k / design, size * k / design); d.on(g);
        put(size); put(size);
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {      // average 8x8 blocks, weighted by alpha
            int a = 0, r = 0, gr = 0, b = 0;
            for (int j = 0; j < k; j++) for (int i = 0; i < k; i++) { int c = big.getRGB(x * k + i, y * k + j), t = c >>> 24; a += t; r += (c >> 16 & 255) * t; gr += (c >> 8 & 255) * t; b += (c & 255) * t; }
            put(a == 0 ? 0 : a / (k * k) << 24 | r / a << 16 | gr / a << 8 | b / a);
        }
    }
    static void both(int big, int small, Draw d) { icon(48, big, d); icon(48, small, d); }
    static Shape star(double c, double r, double waist, double turn) {       // four points with curved-in sides
        Path2D p = new Path2D.Double();
        for (int k = 0; k <= 4; k++) {
            double a = turn - Math.PI / 2 + k * Math.PI / 2, m = a - Math.PI / 4;
            if (k == 0) p.moveTo(c + r * Math.cos(a), c + r * Math.sin(a)); else p.quadTo(c + waist * Math.cos(m), c + waist * Math.sin(m), c + r * Math.cos(a), c + r * Math.sin(a));
        }
        return p;
    }
    static void line(Graphics2D g, Color c, double w, double... p) {
        Path2D s = new Path2D.Double(); s.moveTo(p[0], p[1]); for (int i = 2; i < p.length; i += 2) s.lineTo(p[i], p[i + 1]);
        g.setColor(c); g.setStroke(new BasicStroke((float) w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)); g.draw(s);
    }
    static void tile(Graphics2D g, int c) { g.setColor(new Color(c)); g.fill(new RoundRectangle2D.Double(2, 2, 44, 44, 22, 22)); }
    static void pointer(double... p) {
        icon(24, 24, g -> {
            Path2D s = new Path2D.Double(); s.moveTo(p[0], p[1]); for (int i = 2; i < p.length; i += 2) s.lineTo(p[i], p[i + 1]); s.closePath();
            g.setColor(new Color(0x10131c)); g.setStroke(new BasicStroke(2.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)); g.draw(s); g.setColor(Color.WHITE); g.fill(s);
        });
    }
    static void arrows(double turn) {
        double[] b = { -9, 0, -4.5, -4.5, -4.5, -1.3, 4.5, -1.3, 4.5, -4.5, 9, 0, 4.5, 4.5, 4.5, 1.3, -4.5, 1.3, -4.5, 4.5 }, p = new double[b.length];
        for (int i = 0; i < b.length; i += 2) { p[i] = 12 + b[i] * Math.cos(turn) - b[i + 1] * Math.sin(turn); p[i + 1] = 12 + b[i] * Math.sin(turn) + b[i + 1] * Math.cos(turn); }
        pointer(p);
    }
    public static void main(String[] a) throws Exception {                   // output, UI font, bold font, monospace font
        font(a[1], 13); font(a[2], 13); font(a[1], 11); font(a[2], 24); font(a[3], 14);
        both(96, 26, g -> { g.setColor(new Color(0xd9694f)); g.fill(star(24, 15, 5, Math.PI / 4)); g.setColor(new Color(0xf6c177)); g.fill(star(24, 23, 3.4, 0)); });
        both(48, 22, g -> { tile(g, 0x2a3348); line(g, new Color(0xf2a65a), 3.4, 14, 16, 22, 24, 14, 32); line(g, CREAM, 3.4, 25, 33, 34, 33); });
        both(48, 22, g -> { tile(g, 0x2f8f83); line(g, CREAM, 3.2, 10, 27, 17, 27, 21, 15, 27, 34, 31, 23, 38, 23); });
        both(48, 22, g -> { tile(g, 0xd9694f); double[] k = { 16, 30, 24, 18, 32, 26 };
            for (int i = 0; i < 6; i += 2) { line(g, new Color(0xf7cdbf), 2.6, 12, k[i], 36, k[i]); g.setColor(CREAM); g.fill(new Ellipse2D.Double(k[i + 1] - 3.8, k[i] - 3.8, 7.6, 7.6)); } });
        both(48, 22, g -> { tile(g, 0xe9b44c); g.setColor(INK); g.fill(star(24, 16, 3.2, 0)); });
        pointer(2, 2, 2, 18.2, 6.2, 14.3, 9, 20.6, 11.8, 19.4, 9.1, 13.3, 14.6, 13);
        arrows(0); arrows(Math.PI / 2); arrows(Math.PI / 4); arrows(-Math.PI / 4);
        icon(16, 16, g -> { line(g, WHITE, 1.5, 4, 4, 12, 12); line(g, WHITE, 1.5, 12, 4, 4, 12); });
        icon(16, 16, g -> line(g, WHITE, 1.5, 4, 8, 12, 8));
        icon(16, 16, g -> { g.setColor(WHITE); g.setStroke(new BasicStroke(1.5f)); g.draw(new RoundRectangle2D.Double(4, 4, 8, 8, 3, 3)); });
        icon(16, 16, g -> { g.setStroke(new BasicStroke(1.4f)); g.setColor(WHITE); g.draw(new RoundRectangle2D.Double(6, 3, 7, 7, 3, 3)); g.setColor(new Color(0x232a3b)); g.fill(new RoundRectangle2D.Double(3, 6, 7, 7, 3, 3)); g.setColor(WHITE); g.draw(new RoundRectangle2D.Double(3, 6, 7, 7, 3, 3)); });
        icon(16, 16, g -> { g.setColor(WHITE); g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)); g.draw(new Arc2D.Double(3, 3.5, 10, 10, 130, 280, Arc2D.OPEN)); line(g, WHITE, 1.5, 8, 2, 8, 7.5); });
        icon(16, 16, g -> { g.setColor(WHITE); g.setStroke(new BasicStroke(1.5f)); g.draw(new Arc2D.Double(3, 3, 10, 10, 70, -290, Arc2D.OPEN)); Path2D t = new Path2D.Double(); t.moveTo(8.6, .4); t.lineTo(13, 3); t.lineTo(8.8, 6.4); t.closePath(); g.fill(t); });
        Files.write(Path.of(a[0]), out.toByteArray());
    }
}
