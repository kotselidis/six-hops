package demo.hops;

import io.github.jbellis.jvector.vector.types.VectorFloat;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.stream.IntStream;
import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** Gives each article a place in space, and compares a question with all of them, on the GPU or on the CPU. Used by one thread. */
final class Space implements AutoCloseable {

    private static final int TURNS = 4; // moves before the page sees them
    private static final int TEAM = 64;
    private static final float NEAR = 40f; // how much others push: found by trying
    private static final float FAR = 0.5f;
    private static final int SAMPLE = 20_000;

    private final int count;
    private final FloatArray places;
    private final FloatArray others;
    private final IntArray links;
    private final FloatArray how = new FloatArray(4);
    private final FloatArray question = new FloatArray(Articles.SIZE);
    private final FloatArray alike;
    private final float[] begin;
    private final VectorFloat<?>[] vectors;
    private float[] here; // where the stars are now
    private float[] next;
    private boolean gpu = true;
    private final TornadoExecutionPlan compare;
    private TornadoExecutionPlan move;
    private int moves;
    private int plans;

    Space(float[][] vectors) {
        count = vectors.length;
        this.vectors = Arrays.stream(vectors).map(Cores::vector).toArray(VectorFloat<?>[]::new);
        next = new float[3 * count];
        places = new FloatArray(3 * count);
        others = new FloatArray(3 * count);
        links = new IntArray(count * Kernels.LINKS);
        alike = new FloatArray(count);
        var all = new FloatArray(count * Articles.SIZE);
        IntStream.range(0, count).parallel().forEach(i -> {
            for (int k = 0; k < Articles.SIZE; k++) {
                all.set(i * Articles.SIZE + k, vectors[i][k]);
            }
        });
        begin = flatten(vectors);
        here = begin.clone();
        var graph = new TaskGraph("compare")
                .transferToDevice(DataTransferMode.FIRST_EXECUTION, all)
                .transferToDevice(DataTransferMode.EVERY_EXECUTION, question)
                .task("all", Kernels::compare, new KernelContext(), all, question, alike, count, Articles.SIZE)
                .transferToHost(DataTransferMode.EVERY_EXECUTION, alike);
        var grid = new GridScheduler();
        grid.addWorkerGrid("compare.all", threads(count));
        compare = new TornadoExecutionPlan(graph.snapshot()).withGridScheduler(grid);
    }

    /** All stars back to where they began. */
    void afresh() throws Exception {
        here = begin.clone();
        if (gpu) {
            load();
        }
    }

    /** From now on the GPU does the work, or the CPU. The stars stay where they are. */
    void use(boolean gpu) throws Exception {
        if (gpu != this.gpu) {
            this.gpu = gpu;
            if (gpu) {
                load();
            }
        }
    }

    boolean onGpu() {
        return gpu;
    }

    /** Brings the stars to the GPU. */
    private void load() throws Exception {
        if (move != null) {
            move.freeDeviceMemory();
            move.close();
        }
        for (int i = 0; i < here.length; i++) {
            places.set(i, here[i]);
        }
        links.init(-1);
        others.init(0f);
        String name = "move" + plans++;
        var context = new KernelContext();
        var graph = new TaskGraph(name)
                .transferToDevice(DataTransferMode.FIRST_EXECUTION, places, others)
                .transferToDevice(DataTransferMode.EVERY_EXECUTION, links, how);
        var grid = new GridScheduler();
        for (int t = 0; t < TURNS; t++) {
            graph.task("t" + t, Kernels::move, context, t % 2 == 0 ? places : others, t % 2 == 0 ? others : places, links, how, t, count);
            grid.addWorkerGrid(name + ".t" + t, threads(count));
        }
        graph.transferToHost(DataTransferMode.EVERY_EXECUTION, places);
        move = new TornadoExecutionPlan(graph.snapshot()).withGridScheduler(grid);
    }

    /** @param now the links as far as they are known @param step how far to go, from 0 to 1 */
    void move(int[] now, float step) throws Exception {
        int seed = moves++ * TURNS % 1_000_003;
        if (!gpu) {
            for (int t = 0; t < TURNS; t++) {
                Cores.move(here, next, now, seed + t, step, NEAR, FAR, count);
                float[] old = here;
                here = next;
                next = old;
            }
            return;
        }
        MemorySegment.copy(now, 0, links.getSegment(), ValueLayout.JAVA_INT, 0, now.length);
        how.set(0, seed);
        how.set(1, step);
        how.set(2, NEAR);
        how.set(3, FAR);
        move.execute();
        here = places.toHeapArray();
    }

    /** How much each article is like the question, from -1 to 1. */
    float[] compare(float[] with) throws Exception {
        if (!gpu) {
            return Cores.compare(vectors, with);
        }
        for (int k = 0; k < with.length; k++) {
            question.set(k, with[k]);
        }
        compare.execute();
        return alike.toHeapArray();
    }

    static Graph.Hit[] best(float[] alike, int most) {
        var best = new Graph.Hit[most];
        int found = 0;
        for (int i = 0; i < alike.length; i++) {
            if (found < most || alike[i] > best[found - 1].score()) {
                int at = found < most ? found++ : most - 1;
                for (; at > 0 && best[at - 1].score() < alike[i]; at--) {
                    best[at] = best[at - 1];
                }
                best[at] = new Graph.Hit(i, alike[i]);
            }
        }
        return Arrays.copyOf(best, found);
    }

    /** All places for the page, as small numbers; 32000 is a distance from the middle that nearly all are within. */
    byte[] picture(int version) {
        float[] mine = here;
        var far = new float[Math.min(SAMPLE, count)];
        for (int i = 0; i < far.length; i++) {
            int at = 3 * (int) ((long) i * count / far.length);
            far[i] = (float) Math.sqrt(mine[at] * mine[at] + mine[at + 1] * mine[at + 1] + mine[at + 2] * mine[at + 2]);
        }
        Arrays.sort(far);
        float scale = 16000f / Math.max(1e-3f, far[far.length * 98 / 100]);
        var to = ByteBuffer.allocate(8 + 6 * count).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(version);
        for (float place : mine) {
            to.putShort((short) Math.clamp(Math.round(place * scale), -32000, 32000));
        }
        return to.array();
    }

    float[] places() {
        return here.clone();
    }

    /** The three directions in which the articles differ most: a first idea of the map, before there are links. */
    private static float[] flatten(float[][] vectors) {
        int size = Articles.SIZE;
        int step = Math.max(1, vectors.length / SAMPLE);
        int used = (vectors.length + step - 1) / step;
        var middle = new double[size];
        for (int i = 0; i < vectors.length; i += step) {
            for (int k = 0; k < size; k++) {
                middle[k] += vectors[i][k] / used;
            }
        }
        var spread = new double[size][size];
        IntStream.range(0, size).parallel().forEach(a -> {
            for (int i = 0; i < vectors.length; i += step) {
                double x = vectors[i][a] - middle[a];
                for (int b = 0; b < size; b++) {
                    spread[a][b] += x * (vectors[i][b] - middle[b]);
                }
            }
        });
        var axes = new double[3][size];
        for (int axis = 0; axis < 3; axis++) {
            var v = new double[size];
            for (int k = 0; k < size; k++) {
                v[k] = Math.sin(k * (axis + 1.7) + axis);
            }
            for (int round = 0; round < 60; round++) {
                var next = new double[size];
                for (int a = 0; a < size; a++) {
                    for (int b = 0; b < size; b++) {
                        next[a] += spread[a][b] * v[b];
                    }
                }
                for (int before = 0; before < axis; before++) {
                    double along = 0;
                    for (int k = 0; k < size; k++) {
                        along += next[k] * axes[before][k];
                    }
                    for (int k = 0; k < size; k++) {
                        next[k] -= along * axes[before][k];
                    }
                }
                double length = Math.sqrt(Arrays.stream(next).map(x -> x * x).sum());
                for (int k = 0; k < size; k++) {
                    v[k] = next[k] / length;
                }
            }
            axes[axis] = v;
        }
        var places = new float[3 * vectors.length];
        IntStream.range(0, vectors.length).parallel().forEach(i -> {
            for (int axis = 0; axis < 3; axis++) {
                double at = 0;
                for (int k = 0; k < size; k++) {
                    at += (vectors[i][k] - middle[k]) * axes[axis][k];
                }
                places[3 * i + axis] = (float) (at * 40);
            }
        });
        return places;
    }

    private static WorkerGrid1D threads(int needed) {
        var grid = new WorkerGrid1D((needed + TEAM - 1) / TEAM * TEAM);
        grid.setLocalWork(TEAM, 1, 1);
        return grid;
    }

    @Override
    public void close() throws Exception {
        compare.freeDeviceMemory();
        compare.close();
        if (move != null) {
            move.freeDeviceMemory();
            move.close();
        }
    }
}
