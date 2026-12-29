package demo.hops;

import io.github.jbellis.jvector.graph.GraphIndexBuilder;
import io.github.jbellis.jvector.graph.GraphSearcher;
import io.github.jbellis.jvector.graph.ImmutableGraphIndex;
import io.github.jbellis.jvector.graph.ListRandomAccessVectorValues;
import io.github.jbellis.jvector.graph.RandomAccessVectorValues;
import io.github.jbellis.jvector.graph.similarity.BuildScoreProvider;
import io.github.jbellis.jvector.util.Bits;
import io.github.jbellis.jvector.vector.VectorSimilarityFunction;
import io.github.jbellis.jvector.vector.VectorizationProvider;
import io.github.jbellis.jvector.vector.types.VectorFloat;
import io.github.jbellis.jvector.vector.types.VectorTypeSupport;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.ForkJoinPool;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/** The index: JVector links every article to at most 32 others. A search only follows links, and so it sees very few articles. */
final class Graph {

    static final int DEGREE = 32;
    private static final int CARE = 100; // how many candidates are looked at to find good links
    private static final int BATCH = 2048;
    private static final int BEAM = 40; // how many good places a search keeps in mind
    private static final VectorSimilarityFunction ALIKE = VectorSimilarityFunction.DOT_PRODUCT; // all vectors have length 1
    private static final VectorTypeSupport VECTORS = VectorizationProvider.getInstance().getVectorTypeSupport();
    /** Builds the graph on an NVIDIA GPU. It is not in Maven Central, see the README. */
    private static final String ACCELERATOR = "io.github.jbellis.jvector.gpu.TornadoGraphBuildAccelerator";

    record Hit(int id, float score) {
    }

    /** @param level on which floor of the graph: the higher ones have few articles and long links @param seen the articles whose links were compared here */
    record Hop(int id, int level, float score, int[] seen) {
    }

    /** @param hops from the first article to the best one @param seen how many articles were compared with the question @param micros how long JVector took */
    record Found(List<Hop> hops, List<Hit> hits, int seen, double micros) {
    }

    private final List<VectorFloat<?>> list;
    private final RandomAccessVectorValues vectors;
    private final GraphIndexBuilder builder;
    private final ImmutableGraphIndex graph;
    private final int[] links; // the closest ones of each article, for the picture
    private volatile String where = "";

    Graph(float[][] all) {
        list = new ArrayList<>(Arrays.stream(all).<VectorFloat<?>>map(VECTORS::createFloatVector).toList());
        vectors = new ListRandomAccessVectorValues(list, Articles.SIZE);
        builder = new GraphIndexBuilder(BuildScoreProvider.randomAccessScoreProvider(vectors, ALIKE), Articles.SIZE, DEGREE, CARE, 1.2f, 1.2f, true, true);
        graph = builder.getGraph();
        links = new int[all.length * Kernels.LINKS];
        Arrays.fill(links, -1);
    }

    /** @param linked hears how many articles have their links @param gpu whether the GPU may do it, if it can */
    void build(IntConsumer linked, boolean gpu) throws Exception {
        if (!gpu || !buildOnGpu()) {
            where = "CPU";
            int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 2); // the page wants to be drawn too
            try (var pool = new ForkJoinPool(threads)) {
                for (int begin = 0; begin < list.size(); begin += BATCH) {
                    int first = begin;
                    int end = Math.min(list.size(), begin + BATCH);
                    pool.submit(() -> IntStream.range(first, end).parallel().forEach(i -> builder.addGraphNode(i, vectors))).get();
                    note(first, end);
                    linked.accept(end);
                }
                pool.submit(builder::cleanup).get();
            }
        }
        note(0, list.size()); // later articles have changed the links of earlier ones
        linked.accept(list.size());
    }

    private boolean buildOnGpu() throws Exception {
        Class<?> type;
        try {
            type = Class.forName(ACCELERATOR);
        } catch (ClassNotFoundException e) {
            return false;
        }
        var accelerator = type.getConstructor().newInstance();
        Class<?>[] kinds = {GraphIndexBuilder.class, RandomAccessVectorValues.class, VectorSimilarityFunction.class};
        if (!(boolean) type.getMethod("supports", kinds).invoke(accelerator, builder, vectors, ALIKE)) {
            return false;
        }
        where = "GPU";
        type.getMethod("build", kinds).invoke(accelerator, builder, vectors, ALIKE);
        builder.cleanup();
        return true;
    }

    private void note(int begin, int end) throws IOException {
        IntStream.range(begin, end).parallel().forEach(i -> {
            try (var view = graph.getView()) {
                int[] others = neighbours(view, 0, i);
                for (int l = 0; l < Kernels.LINKS; l++) {
                    links[i * Kernels.LINKS + l] = l < others.length ? others[l] : -1;
                }
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    /** The closest first. */
    private static int[] neighbours(ImmutableGraphIndex.View view, int level, int id) {
        var iterator = view.getNeighborsIterator(level, id);
        var others = new int[iterator.size()];
        int count = 0;
        while (iterator.hasNext() && count < others.length) {
            others[count++] = iterator.nextInt();
        }
        return Arrays.copyOf(others, count);
    }

    String where() {
        return where;
    }

    int[] links() {
        return links;
    }

    int floors() {
        return graph.getMaxLevel() + 1;
    }

    /** What JVector finds. */
    List<Hit> search(float[] question, int most) {
        var result = GraphSearcher.search(VECTORS.createFloatVector(question), most, BEAM, vectors, ALIKE, graph, Bits.ALL);
        return Arrays.stream(result.getNodes()).map(n -> new Hit(n.node, 2 * n.score - 1)).toList(); // JVector scores between 0 and 1
    }

    /** JVector searches, and then the same way is walked once more to write it down. @param start an article to begin at, or -1 for where every search begins */
    Found find(float[] question, int most, int start) {
        long begin = System.nanoTime();
        var hits = search(question, most);
        double micros = (System.nanoTime() - begin) / 1e3;
        var walk = walk(question, most, start);
        return new Found(walk.hops, start < 0 ? hits : walk.hits, walk.seen, start < 0 ? micros : walk.micros);
    }

    /** Where an article was first seen: in the links of which other one, and on which floor. */
    private record Seen(int from, int level) {
    }

    /**
     * The search of JVector, step by step, to know the way it takes. On the upper floors it looks for the closest article, on the ground for {@link #BEAM}
     * good ones. What it has seen on one floor it takes along to the next.
     */
    Found walk(float[] question, int most, int start) {
        long begin = System.nanoTime();
        var q = VECTORS.createFloatVector(question);
        var came = new HashMap<Integer, Seen>();
        try (var view = graph.getView()) {
            var entry = view.entryNode();
            int first = start < 0 ? entry.node : start;
            came.put(first, new Seen(-1, 0));
            var todo = new PriorityQueue<Hit>((a, b) -> Float.compare(b.score, a.score));
            var good = new PriorityQueue<Hit>((a, b) -> Float.compare(a.score, b.score));
            todo.add(new Hit(first, score(q, first)));
            for (int level = start < 0 ? entry.level : 0; level >= 0; level--) {
                int beam = level > 0 ? 1 : BEAM;
                todo.addAll(good);
                good.clear();
                var dropped = new ArrayList<Hit>();
                while (!todo.isEmpty() && (good.size() < beam || todo.peek().score >= good.peek().score)) {
                    var hit = todo.poll();
                    good.add(hit);
                    if (good.size() > beam) {
                        dropped.add(good.poll());
                    }
                    for (int other : neighbours(view, level, hit.id)) {
                        if (came.putIfAbsent(other, new Seen(hit.id, level)) == null) {
                            todo.add(new Hit(other, score(q, other)));
                        }
                    }
                }
                todo.addAll(dropped);
            }
            var hits = good.stream().sorted((a, b) -> Float.compare(b.score, a.score)).limit(most).toList();
            double micros = (System.nanoTime() - begin) / 1e3;
            var way = new ArrayList<Hop>();
            int level = 0;
            for (int at = hits.getFirst().id; at >= 0; at = came.get(at).from) {
                way.add(new Hop(at, level, score(q, at), neighbours(view, level, at)));
                level = came.get(at).level;
            }
            Collections.reverse(way);
            return new Found(way, hits, came.size(), micros);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private float score(VectorFloat<?> question, int id) {
        return 2 * ALIKE.compare(question, vectors.getVector(id)) - 1;
    }
}
