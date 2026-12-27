package com.myriad.client.render;

import com.myriad.client.state.MapKnowledge;
import com.myriad.network.payload.MapIntelPayload;
import java.util.Arrays;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Cached horizontal runs of public terrain shading. No image allocation, upload, or world queries. */
final class MapFogLayer {
    private static final int N = MapIntelPayload.SIZE;
    private static final int SHADE = 0x66162947, EDGE = 0x380B1B32;
    private final int[] masks = new int[N];
    private final int[][] bands = new int[N][];
    private final int[][] top = new int[N][], bottom = new int[N][];

    private static int[] runs(int bits) {
        int[] result = new int[2 * Integer.bitCount(bits & ~(bits << 1))];
        int i = 0;
        while (bits != 0) {
            int start = Integer.numberOfTrailingZeros(bits);
            int end = start + Integer.numberOfTrailingZeros(~(bits >>> start));
            result[i++] = start;
            result[i++] = end;
            bits = end == N ? 0 : bits & (-1 << end);
        }
        return result;
    }

    void draw(GuiGraphicsExtractor gui, MinimapViewport v, MapKnowledge intel, boolean low) {
        if (intel == null) {
            Arrays.fill(bands, null);
            Arrays.fill(masks, 0);
            Arrays.fill(top, null);
            Arrays.fill(bottom, null);
            gui.fill(v.left(), v.top(), v.right()+1, v.bottom()+1, SHADE);
            return;
        }
        int dirty = 0;
        for (int row = 0; row < N; row++) {
            int mask = intel.row(row);
            if (bands[row] != null && mask == masks[row]) continue;
            dirty |= 1 << row;
            masks[row] = mask;
            bands[row] = runs(~mask);
        }
        // A changed strip can alter the feather on either neighbour, always inside a granted cell.
        int edges = dirty | (dirty >>> 1) | (dirty << 1);
        for (int i = 0; i < N; i++) {
            if ((edges & (1 << i)) != 0) {
                top[i] = runs(i == 0 ? 0 : masks[i] & ~masks[i-1]);
                bottom[i] = runs(i == N-1 ? 0 : masks[i] & ~masks[i+1]);
            }
            if (!low) {
                int y = v.top() + v.height()*i/N;
                int last = v.top() + v.height()*(i+1)/N;
                paint(gui, v, top[i], y, y+1, EDGE, false);
                paint(gui, v, bottom[i], last-1, last, EDGE, false);
            }
        }
        for (int i = 0; i < N;) {
            int end = i+1;
            while (end < N && masks[i] == masks[end]) end++;
            paint(gui, v, bands[i], v.top()+v.height()*i/N, v.top()+v.height()*end/N, SHADE, !low);
            i = end;
        }
    }

    private static void paint(GuiGraphicsExtractor gui, MinimapViewport v, int[] runs,
            int y, int end, int color, boolean feather) {
        for (int i = 0; i < runs.length; i += 2) {
            int a = v.left() + v.width()*runs[i]/N, b = v.left() + v.width()*runs[i+1]/N;
            gui.fill(a, y, b, end, color);
            if (feather && a > v.left()) gui.fill(a-1, y, a, end, EDGE);
            if (feather && b <= v.right()) gui.fill(b, y, b+1, end, EDGE);
        }
    }
}
