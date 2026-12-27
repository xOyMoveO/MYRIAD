package com.myriad.client.render;

import com.myriad.network.MinimapProjection;

/** The actual GUI pixels of the terrain or schematic, shared by drawing and pointing. */
public record MinimapViewport(int left, int top, int width, int height, int cut) {
    public static MinimapViewport fit(int x, int y, int w, int h, MinimapProjection projection, boolean textured) {
        if (projection == null || w < 2 || h < 2) return null;
        int width = w, height = h;
        if (textured) {
            double aspect = projection.aspect();
            width = (int) Math.min(w, Math.round(h * aspect));
            height = (int) Math.min(h, Math.round(w / aspect));
            if (width < 2 || height < 2) return null;
        }
        return new MinimapViewport(x + (w - width) / 2, y + (h - height) / 2, width, height,
                Math.min(5, Math.min(width, height) / 16));
    }

    public int right() { return left + width - 1; }
    public int bottom() { return top + height - 1; }

    public boolean contains(int x, int y) {
        return width >= 2 && height >= 2 && x >= left && x <= right() && y >= top && y <= bottom()
                && Math.min(x - left, right() - x) + Math.min(y - top, bottom() - y) >= cut;
    }

    public record Point(double u, double v) {
        public int x(MinimapViewport view) { return view.left + (int) Math.round(u * (view.width - 1)); }
        public int y(MinimapViewport view) { return view.top + (int) Math.round(v * (view.height - 1)); }
    }

    public Point point(int x, int y) {
        return contains(x, y) ? new Point((x - left) / (width - 1.0), (y - top) / (height - 1.0)) : null;
    }

    public Point project(MinimapProjection projection, double x, double z) {
        double[] uv = projection.project(x, z);
        // Round-off at an exact boundary can be a few ulps outside the square.
        if (!(uv[0] >= -1e-9 && uv[0] <= 1 + 1e-9 && uv[1] >= -1e-9 && uv[1] <= 1 + 1e-9)) return null;
        var point = new Point(Math.clamp(uv[0], 0, 1), Math.clamp(uv[1], 0, 1));
        return contains(point.x(this), point.y(this)) ? point : null;
    }
}
