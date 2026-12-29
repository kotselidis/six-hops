package demo.hops;

import io.github.jbellis.jvector.vector.VectorUtil;
import io.github.jbellis.jvector.vector.VectorizationProvider;
import io.github.jbellis.jvector.vector.types.VectorFloat;
import java.util.stream.IntStream;

/** The same work as {@link Kernels}, in plain Java on all cores of the CPU. */
final class Cores {

    static void move(float[] from, float[] to, int[] links, int seed, float step, float near, float far, int count) {
        IntStream.range(0, count).parallel().forEach(id -> {
            float x = from[3 * id];
            float y = from[3 * id + 1];
            float z = from[3 * id + 2];
            float mx = 0f;
            float my = 0f;
            float mz = 0f;
            int linked = 0;
            for (int l = 0; l < Kernels.LINKS; l++) {
                int other = links[id * Kernels.LINKS + l];
                if (other >= 0) {
                    float dx = from[3 * other] - x;
                    float dy = from[3 * other + 1] - y;
                    float dz = from[3 * other + 2] - z;
                    float pull = 1f / (1f + dx * dx + dy * dy + dz * dz);
                    mx += pull * dx;
                    my += pull * dy;
                    mz += pull * dz;
                    linked++;
                }
            }
            if (linked > 0) {
                mx /= linked;
                my /= linked;
                mz /= linked;
                for (int o = 0; o < Kernels.OTHERS; o++) {
                    int h = id * 747796405 + o * 277803737 + seed * 915488749;
                    h = (h ^ (h >>> 15)) * 739982445;
                    h = (h ^ (h >>> 12)) * 695872825;
                    h = (h ^ (h >>> 15)) & 0x7FFFFFFF;
                    int other = h % count;
                    float dx = from[3 * other] - x;
                    float dy = from[3 * other + 1] - y;
                    float dz = from[3 * other + 2] - z;
                    float apart = dx * dx + dy * dy + dz * dz;
                    float push = (near / ((0.05f + apart) * (1f + apart)) + far / (10f + apart)) / Kernels.OTHERS;
                    mx -= push * dx;
                    my -= push * dy;
                    mz -= push * dz;
                }
                float length = (float) Math.sqrt(mx * mx + my * my + mz * mz) + 1e-9f;
                float go = Math.min(step, 1.5f / length);
                x += go * mx;
                y += go * my;
                z += go * mz;
            }
            to[3 * id] = x;
            to[3 * id + 1] = y;
            to[3 * id + 2] = z;
        });
    }

    /** With the vector instructions of the CPU, through JVector. */
    static float[] compare(VectorFloat<?>[] vectors, float[] with) {
        var question = vector(with);
        var alike = new float[vectors.length];
        IntStream.range(0, vectors.length).parallel().forEach(i -> alike[i] = VectorUtil.dotProduct(vectors[i], question));
        return alike;
    }

    static VectorFloat<?> vector(float[] of) {
        return VectorizationProvider.getInstance().getVectorTypeSupport().createFloatVector(of);
    }

    private Cores() {
    }
}
