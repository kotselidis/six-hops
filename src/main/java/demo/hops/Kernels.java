package demo.hops;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** What runs on the GPU, one thread for each article. */
final class Kernels {

    static final int LINKS = 8; // of each article, the closest ones, that pull
    static final int OTHERS = 12; // articles picked by chance, that push

    /**
     * Moves every star a little: towards the articles it is linked to, and away from some others. It is the idea of UMAP, on the links that the
     * search uses.
     *
     * @param links for each article {@link #LINKS} others, or -1 @param how 0 a seed, 1 how far to go, 2 how much others push that are near, 3 the same for those far away
     */
    static void move(KernelContext gpu, FloatArray from, FloatArray to, IntArray links, FloatArray how, int turn, int count) {
        int id = gpu.globalIdx;
        if (id < count) {
            float x = from.get(3 * id);
            float y = from.get(3 * id + 1);
            float z = from.get(3 * id + 2);
            float mx = 0f;
            float my = 0f;
            float mz = 0f;
            int linked = 0;
            for (int l = 0; l < LINKS; l++) {
                int other = links.get(id * LINKS + l);
                if (other >= 0) {
                    float dx = from.get(3 * other) - x;
                    float dy = from.get(3 * other + 1) - y;
                    float dz = from.get(3 * other + 2) - z;
                    float pull = 1f / (1f + dx * dx + dy * dy + dz * dz);
                    mx = mx + pull * dx;
                    my = my + pull * dy;
                    mz = mz + pull * dz;
                    linked = linked + 1;
                }
            }
            if (linked > 0) {
                float each = 1f / linked;
                mx = mx * each;
                my = my * each;
                mz = mz * each;
                int seed = (int) how.get(0) + turn;
                for (int o = 0; o < OTHERS; o++) {
                    int h = id * 747796405 + o * 277803737 + seed * 915488749;
                    h = (h ^ (h >>> 15)) * 739982445;
                    h = (h ^ (h >>> 12)) * 695872825;
                    h = (h ^ (h >>> 15)) & 0x7FFFFFFF;
                    int other = h % count;
                    float dx = from.get(3 * other) - x;
                    float dy = from.get(3 * other + 1) - y;
                    float dz = from.get(3 * other + 2) - z;
                    float far = dx * dx + dy * dy + dz * dz;
                    float push = (how.get(2) / ((0.05f + far) * (1f + far)) + how.get(3) / (10f + far)) / OTHERS;
                    mx = mx - push * dx;
                    my = my - push * dy;
                    mz = mz - push * dz;
                }
                float step = how.get(1);
                float length = TornadoMath.sqrt(mx * mx + my * my + mz * mz) + 1e-9f;
                float go = TornadoMath.min(step, 1.5f / length); // nobody jumps
                x = x + go * mx;
                y = y + go * my;
                z = z + go * mz;
            }
            to.set(3 * id, x);
            to.set(3 * id + 1, y);
            to.set(3 * id + 2, z);
        }
    }

    /** Compares a question with every article. That is the slow and exact way, to check what the search has found. */
    static void compare(KernelContext gpu, FloatArray vectors, FloatArray question, FloatArray alike, int count, int size) {
        int id = gpu.globalIdx;
        if (id < count) {
            float sum = 0f;
            for (int k = 0; k < size; k++) {
                sum = sum + vectors.get(id * size + k) * question.get(k);
            }
            alike.set(id, sum);
        }
    }

    private Kernels() {
    }
}
