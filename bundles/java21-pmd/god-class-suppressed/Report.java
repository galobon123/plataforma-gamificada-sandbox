package app;

import java.awt.Rectangle;

/** Deliberately oversized class: many methods, high complexity, low cohesion, foreign data access. */
@SuppressWarnings("PMD")
public class Report {

    private int total;
    private int count;
    private int other;

    public int compute0(Rectangle d, int v) {
        int r = 0;
        if (d.x > v && d.y < v) { r += d.width; }
        if (d.width == v || d.height != v) { r -= d.y; }
        if (v > 0 && r > 0) { r++; } else if (v < 0 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.x > k) { r += k; } }
        total += r;
        return r;
    }

    public int compute1(Rectangle d, int v) {
        int r = 0;
        if (d.y > v && d.width < v) { r += d.height; }
        if (d.height == v || d.x != v) { r -= d.width; }
        if (v > 1 && r > 0) { r++; } else if (v < 1 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.y > k) { r += k; } }
        count += r;
        return r;
    }

    public int compute2(Rectangle d, int v) {
        int r = 0;
        if (d.width > v && d.height < v) { r += d.x; }
        if (d.x == v || d.y != v) { r -= d.height; }
        if (v > 2 && r > 0) { r++; } else if (v < 2 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.width > k) { r += k; } }
        other += r;
        return r;
    }

    public int compute3(Rectangle d, int v) {
        int r = 0;
        if (d.height > v && d.x < v) { r += d.y; }
        if (d.y == v || d.width != v) { r -= d.x; }
        if (v > 3 && r > 0) { r++; } else if (v < 3 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.height > k) { r += k; } }
        total += r;
        return r;
    }

    public int compute4(Rectangle d, int v) {
        int r = 0;
        if (d.x > v && d.y < v) { r += d.width; }
        if (d.width == v || d.height != v) { r -= d.y; }
        if (v > 4 && r > 0) { r++; } else if (v < 4 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.x > k) { r += k; } }
        count += r;
        return r;
    }

    public int compute5(Rectangle d, int v) {
        int r = 0;
        if (d.y > v && d.width < v) { r += d.height; }
        if (d.height == v || d.x != v) { r -= d.width; }
        if (v > 5 && r > 0) { r++; } else if (v < 5 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.y > k) { r += k; } }
        other += r;
        return r;
    }

    public int compute6(Rectangle d, int v) {
        int r = 0;
        if (d.width > v && d.height < v) { r += d.x; }
        if (d.x == v || d.y != v) { r -= d.height; }
        if (v > 6 && r > 0) { r++; } else if (v < 6 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.width > k) { r += k; } }
        total += r;
        return r;
    }

    public int compute7(Rectangle d, int v) {
        int r = 0;
        if (d.height > v && d.x < v) { r += d.y; }
        if (d.y == v || d.width != v) { r -= d.x; }
        if (v > 7 && r > 0) { r++; } else if (v < 7 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.height > k) { r += k; } }
        count += r;
        return r;
    }

    public int compute8(Rectangle d, int v) {
        int r = 0;
        if (d.x > v && d.y < v) { r += d.width; }
        if (d.width == v || d.height != v) { r -= d.y; }
        if (v > 8 && r > 0) { r++; } else if (v < 8 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.x > k) { r += k; } }
        other += r;
        return r;
    }

    public int compute9(Rectangle d, int v) {
        int r = 0;
        if (d.y > v && d.width < v) { r += d.height; }
        if (d.height == v || d.x != v) { r -= d.width; }
        if (v > 9 && r > 0) { r++; } else if (v < 9 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.y > k) { r += k; } }
        total += r;
        return r;
    }

    public int compute10(Rectangle d, int v) {
        int r = 0;
        if (d.width > v && d.height < v) { r += d.x; }
        if (d.x == v || d.y != v) { r -= d.height; }
        if (v > 10 && r > 0) { r++; } else if (v < 10 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.width > k) { r += k; } }
        count += r;
        return r;
    }

    public int compute11(Rectangle d, int v) {
        int r = 0;
        if (d.height > v && d.x < v) { r += d.y; }
        if (d.y == v || d.width != v) { r -= d.x; }
        if (v > 11 && r > 0) { r++; } else if (v < 11 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.height > k) { r += k; } }
        other += r;
        return r;
    }

    public int compute12(Rectangle d, int v) {
        int r = 0;
        if (d.x > v && d.y < v) { r += d.width; }
        if (d.width == v || d.height != v) { r -= d.y; }
        if (v > 12 && r > 0) { r++; } else if (v < 12 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.x > k) { r += k; } }
        total += r;
        return r;
    }

    public int compute13(Rectangle d, int v) {
        int r = 0;
        if (d.y > v && d.width < v) { r += d.height; }
        if (d.height == v || d.x != v) { r -= d.width; }
        if (v > 13 && r > 0) { r++; } else if (v < 13 || r < 0) { r--; }
        for (int k = 0; k < v; k++) { if (k % 2 == 0 && d.y > k) { r += k; } }
        count += r;
        return r;
    }

}
