package dev.qp.zoom;

/** Centre crop, upscale and sharpen of a packed YUV 4:2:0 picture (full Y plane, then interleaved chroma). */
final class Upscaler {
    static final int BILINEAR = 0, BICUBIC = 1, LANCZOS = 2;

    private Upscaler() {
    }

    /** Returns a new picture showing the centre 1/factor of src at the same size. */
    static byte[] zoom(byte[] src, int w, int h, int stride, int slice, float factor,
                       int method, float sharpen) {
        byte[] out = src.clone();
        plane(src, out, 0, stride, 1, w, h, factor, method);
        int chroma = stride * slice;
        plane(src, out, chroma, stride, 2, w / 2, h / 2, factor, method);
        plane(src, out, chroma + 1, stride, 2, w / 2, h / 2, factor, method);
        if (sharpen > 0f) sharpen(out, w, h, stride, sharpen);
        return out;
    }

    private static final class Taps {
        final int[][] index;
        final float[][] weight;

        Taps(int size, float factor, int method) {
            int radius = method == BILINEAR ? 1 : method == BICUBIC ? 2 : 3;
            index = new int[size][radius * 2];
            weight = new float[size][radius * 2];
            double start = (size - size / (double) factor) / 2;
            for (int i = 0; i < size; i++) {
                double pos = start + (i + 0.5) / factor - 0.5;
                int first = (int) Math.floor(pos) - radius + 1;
                double sum = 0;
                for (int k = 0; k < radius * 2; k++) {
                    double v = kernel(Math.abs(pos - (first + k)), method);
                    index[i][k] = Math.max(0, Math.min(size - 1, first + k));
                    weight[i][k] = (float) v;
                    sum += v;
                }
                for (int k = 0; k < radius * 2; k++) weight[i][k] /= (float) sum;
            }
        }

        private static double kernel(double x, int method) {
            if (method == BILINEAR) return Math.max(0, 1 - x);
            if (method == BICUBIC) { // Catmull-Rom
                if (x < 1) return 1.5 * x * x * x - 2.5 * x * x + 1;
                if (x < 2) return -0.5 * x * x * x + 2.5 * x * x - 4 * x + 2;
                return 0;
            }
            if (x < 1e-9) return 1;
            if (x >= 3) return 0;
            double p = Math.PI * x;
            return 3 * Math.sin(p) * Math.sin(p / 3) / (p * p);
        }
    }

    private static void plane(byte[] src, byte[] out, int offset, int stride, int step,
                              int w, int h, float factor, int method) {
        Taps tx = new Taps(w, factor, method);
        Taps ty = new Taps(h, factor, method);
        int top = ty.index[0][0];
        int bottom = ty.index[h - 1][ty.index[h - 1].length - 1];
        float[][] rows = new float[bottom - top + 1][w]; // horizontally resampled source rows
        for (int y = top; y <= bottom; y++) {
            int base = offset + y * stride;
            float[] row = rows[y - top];
            for (int x = 0; x < w; x++) {
                int[] index = tx.index[x];
                float[] weight = tx.weight[x];
                float v = 0;
                for (int k = 0; k < index.length; k++) v += (src[base + index[k] * step] & 255) * weight[k];
                row[x] = v;
            }
        }
        float[] sum = new float[w];
        for (int y = 0; y < h; y++) {
            java.util.Arrays.fill(sum, 0f);
            for (int k = 0; k < ty.index[y].length; k++) {
                float[] row = rows[ty.index[y][k] - top];
                float weight = ty.weight[y][k];
                for (int x = 0; x < w; x++) sum[x] += row[x] * weight;
            }
            int base = offset + y * stride;
            for (int x = 0; x < w; x++) out[base + x * step] = clamp(sum[x]);
        }
    }

    /** Unsharp mask on brightness only. */
    private static void sharpen(byte[] data, int w, int h, int stride, float amount) {
        byte[] above = new byte[w], current = new byte[w], below = new byte[w];
        System.arraycopy(data, 0, current, 0, w);
        System.arraycopy(current, 0, above, 0, w);
        for (int y = 0; y < h; y++) {
            System.arraycopy(data, Math.min(h - 1, y + 1) * stride, below, 0, w);
            for (int x = 0; x < w; x++) {
                int l = Math.max(0, x - 1), r = Math.min(w - 1, x + 1);
                int blur = (above[l] & 255) + 2 * (above[x] & 255) + (above[r] & 255)
                        + 2 * (current[l] & 255) + 4 * (current[x] & 255) + 2 * (current[r] & 255)
                        + (below[l] & 255) + 2 * (below[x] & 255) + (below[r] & 255);
                int v = current[x] & 255;
                data[y * stride + x] = clamp(v + amount * (v - blur / 16f));
            }
            byte[] free = above;
            above = current;
            current = below;
            below = free;
        }
    }

    private static byte clamp(float v) {
        return (byte) (v <= 0 ? 0 : v >= 255 ? 255 : (int) (v + 0.5f));
    }
}
