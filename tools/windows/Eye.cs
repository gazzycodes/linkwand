using System;
using System.Collections.Generic;
using System.Drawing;

/// Looks at a picture of the screen, inside of a frame in a colour that nothing else has.
public static class Eye {
    static bool Marked(Color c) { return c.R > 240 && c.G < 15 && c.B > 240; }

    /// The middle of the frame, or nothing.
    static Rectangle Frame(Bitmap b) {
        int l = b.Width, t = b.Height, r = -1, d = -1;
        for (int y = 0; y < b.Height; y++)
            for (int x = 0; x < b.Width; x++) {
                if (!Marked(b.GetPixel(x, y))) continue;
                l = Math.Min(l, x);
                r = Math.Max(r, x);
                t = Math.Min(t, y);
                d = Math.Max(d, y);
            }
        if (r < 0) return Rectangle.Empty;
        return Rectangle.FromLTRB(l + (r - l) * 3 / 10, t + (d - t) * 3 / 10, l + (r - l) * 7 / 10, t + (d - t) * 7 / 10);
    }

    /// How many colours are in the middle of the frame. Something black or hidden has one or two.
    public static int Colours(string path) {
        using (var b = new Bitmap(path)) {
            var f = Frame(b);
            var all = new HashSet<int>();
            for (int y = f.Top; y < f.Bottom; y++)
                for (int x = f.Left; x < f.Right; x++) {
                    var c = b.GetPixel(x, y);
                    all.Add((c.R >> 4) << 8 | (c.G >> 4) << 4 | c.B >> 4);
                }
            return all.Count;
        }
    }

    public static bool Finds(string path) {
        using (var b = new Bitmap(path)) return Frame(b) != Rectangle.Empty;
    }

    /// How much of it is different in a second picture, in percent.
    public static double Changed(string one, string two) {
        using (var a = new Bitmap(one))
        using (var b = new Bitmap(two)) {
            var f = Frame(a);
            int n = 0, all = 0;
            for (int y = f.Top; y < f.Bottom; y++)
                for (int x = f.Left; x < f.Right; x++) {
                    var p = a.GetPixel(x, y);
                    var q = b.GetPixel(x, y);
                    all++;
                    if (Math.Abs(p.R - q.R) + Math.Abs(p.G - q.G) + Math.Abs(p.B - q.B) > 12) n++;
                }
            return all == 0 ? 0 : 100.0 * n / all;
        }
    }
}
