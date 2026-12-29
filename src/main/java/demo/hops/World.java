package demo.hops;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** All articles, the graph that links them, and the space they float in. */
@ApplicationScoped
public class World {

    static final int LINES = 3; // links of each article that are drawn
    private static final int HITS = 10;
    private static final int TYPICAL = 101; // articles that show where a topic is
    private static final int SETTLE = 260; // pictures until the stars stand still
    private static final float STEP = 0.6f;
    private static final long PICTURE = 45_000_000; // ns between two pictures
    private static final Logger LOG = Logger.getLogger("Hops");
    private static final String[][] TOPICS = {{"Sport", "football, sports and athletes"}, {"Music", "music, songs, singers and bands"}, {"Film and TV", "films, television series and actors"},
            {"Towns", "towns, villages and cities"}, {"Politics", "politics, presidents, parties and governments"}, {"Nature", "animals, birds and plants"},
            {"Science", "chemistry, physics and mathematics"}, {"War", "war, armies and battles"}, {"Medicine", "medicine, diseases and the human body"}, {"Space", "planets, stars and space travel"},
            {"Religion", "religion, gods and churches"}, {"Computers", "computers, software and the internet"}};

    /** @param round a new number each time the links have to be fetched afresh @param linked articles that have their links @param picture number of the newest one @param gpu whether the GPU does the work
     * @param gpuMillis how long it takes the GPU to move all stars for one picture, 0 if not known yet @param cpuMillis the same for the CPU */
    record News(String phase, String doing, String problem, int count, int round, int linked, double seconds, String where, int floors, int picture, List<Topic> topics, boolean gpu, double gpuMillis, double cpuMillis, Machine.Load load,
            List<Machine.Software> software) {
    }

    record Topic(String name, int[] typical) {
    }

    record Article(int id, String title, String text, float score) {
    }

    record Hop(int id, String title, String text, float score, int level, int[] seen) {
    }

    /** @param right how many of the hits are also among the best when all articles are compared @param exactMillis how long that took @param gpu whether the GPU did it */
    record Answer(String question, List<Hop> hops, List<Article> hits, int seen, double micros, int right, double exactMillis, boolean gpu) {
    }

    @ConfigProperty(name = "quarkus.http.port")
    int port;
    @ConfigProperty(name = "hops.data")
    String folder;

    private final ExecutorService gpu = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("gpu").factory());
    private final ExecutorService builders = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("builder").daemon().factory());
    private volatile Articles articles;
    private Reader reader;
    private Space space;
    private volatile Graph graph;
    private volatile boolean built;
    private volatile String phase = "wait";
    private volatile String doing = "Waking up";
    private volatile String problem = "";
    private volatile int round;
    private volatile int linked;
    private volatile double seconds;
    private volatile byte[] picture = new byte[0];
    private volatile int version;
    private volatile byte[] colours = new byte[0];
    private volatile List<Topic> topics = List.of();
    private int settled;
    private boolean moving; // only the GPU thread knows
    private int warm; // the first moves take longer, they do not count
    private volatile boolean onGpu = true;
    private volatile double gpuMillis;
    private volatile double cpuMillis;
    private final Machine machine = new Machine();
    private final List<Machine.Software> software = Machine.software();

    void start(@Observes StartupEvent event) {
        machine.watch();
        gpu.submit(() -> {
            try {
                load();
                again();
                System.out.printf("%nOpen http://localhost:%d in your browser%n%n", port);
            } catch (Throwable t) {
                fail(t);
            }
        });
    }

    private void fail(Throwable t) {
        problem = String.valueOf(t.getMessage());
        LOG.error("Six Hops has stopped", t);
    }

    private void load() throws Exception {
        var data = Path.of(folder);
        var wanted = Arrays.stream(Data.values()).filter(d -> d.missing(data) && !(d == Data.ARTICLES && Articles.unpacked(data))).toList();
        long all = wanted.stream().mapToLong(d -> d.size).sum() / 1_000_000;
        if (!wanted.isEmpty()) {
            LOG.infof("Fetching the articles and the network, %d MB, into %s. This happens only once.", all, data);
        }
        long done = 0;
        for (var d : wanted) {
            long before = done;
            d.fetch(data, bytes -> doing = "Fetching the articles, %d of %d MB. This happens only once.".formatted((before + bytes) / 1_000_000, all));
            done += d.size;
        }
        if (!Articles.unpacked(data)) {
            Articles.unpack(data, count -> doing = "Unpacking %,d articles. This happens only once.".formatted(count));
        }
        doing = "Reading the articles";
        var read = Articles.read(data, Integer.getInteger("hops.most", Integer.MAX_VALUE));
        space = new Space(read.vectors);
        reader = new Reader(data);
        sort(read);
        articles = read;
    }

    /** Gives each article the colour of the topic that it is most like. */
    private void sort(Articles read) throws Exception {
        var alike = new float[TOPICS.length][];
        var found = new Topic[TOPICS.length];
        for (int t = 0; t < TOPICS.length; t++) {
            alike[t] = space.compare(reader.read(TOPICS[t][1]));
            found[t] = new Topic(TOPICS[t][0], Arrays.stream(Space.best(alike[t], TYPICAL)).mapToInt(Graph.Hit::id).toArray());
        }
        var to = ByteBuffer.allocate(4 + read.count()).order(ByteOrder.LITTLE_ENDIAN).putInt(3);
        for (int i = 0; i < read.count(); i++) {
            int best = 0;
            for (int t = 1; t < TOPICS.length; t++) {
                best = alike[t][i] > alike[best][i] ? t : best;
            }
            to.put((byte) (alike[best][i] < 0.12f ? TOPICS.length : best)); // like none of them
        }
        colours = to.array();
        topics = List.of(found);
    }

    /** Forgets all links and builds the graph once more. On the GPU thread. */
    private void again() throws Exception {
        built = false;
        linked = 0;
        seconds = 0;
        settled = 0;
        round++;
        space.afresh();
        warm = 0;
        show();
        phase = "build";
        doing = "Linking the articles";
        var next = new Graph(articles.vectors);
        graph = next;
        boolean gpuToo = onGpu;
        long begin = System.nanoTime();
        builders.submit(() -> {
            try {
                next.build(count -> {
                    linked = count;
                    seconds = (System.nanoTime() - begin) / 1e9;
                }, gpuToo);
                round++; // the links are different now
                built = true;
                phase = "ready";
                LOG.infof("%,d articles linked in %.1f s on the %s, %d floors", articles.count(), seconds, next.where(), next.floors());
            } catch (Throwable t) {
                fail(t);
            }
        });
        moveOn();
    }

    private void moveOn() {
        if (!moving) {
            moving = true;
            gpu.submit(this::live);
        }
    }

    /** Lets the GPU or the CPU do the work. If the stars stand still, they set out again, so that there is something to see. */
    void use(boolean gpuToo) {
        if (articles == null || onGpu == gpuToo) {
            return;
        }
        onGpu = gpuToo;
        gpu.submit(() -> {
            try {
                space.use(gpuToo);
                warm = 0;
                if (built) {
                    settled = 0;
                    space.afresh();
                    moveOn();
                }
            } catch (Throwable t) {
                fail(t);
            }
        });
    }

    /** One picture after the other, until the stars stand still. Questions come in between. */
    private void live() {
        try {
            long begin = System.nanoTime();
            float step = built ? STEP * (1 - settled++ / (float) SETTLE) : STEP;
            space.move(graph.links(), step);
            double took = (System.nanoTime() - begin) / 1e6;
            boolean counts = warm++ >= 5;
            if (counts && space.onGpu()) {
                gpuMillis = gpuMillis == 0 ? took : gpuMillis + (took - gpuMillis) * .1;
            } else if (counts) {
                cpuMillis = cpuMillis == 0 ? took : cpuMillis + (took - cpuMillis) * .1;
            }
            show();
            if (settled < SETTLE && !gpu.isShutdown()) {
                long left = PICTURE - (System.nanoTime() - begin);
                if (left > 0) {
                    TimeUnit.NANOSECONDS.sleep(left);
                }
                gpu.submit(this::live);
            } else {
                moving = false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            fail(t);
        }
    }

    private void show() {
        picture = space.picture(version + 1);
        version++;
    }

    News news() {
        int count = articles == null ? 0 : articles.count();
        return new News(phase, doing, problem, count, round, linked, seconds, graph == null ? "" : graph.where(), built ? graph.floors() : 0, version, topics, onGpu, gpuMillis, cpuMillis, machine.load(), software);
    }

    byte[] picture() {
        return picture;
    }

    byte[] colours() {
        return colours;
    }

    /** The links of the articles from this one on, as far as they are known. */
    byte[] links(int from) {
        int now = round;
        int end = linked;
        int begin = Math.clamp(from, 0, end);
        int[] all = graph == null ? new int[0] : graph.links();
        var to = ByteBuffer.allocate(16 + 4 * LINES * (end - begin)).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(now).putInt(begin).putInt(end - begin);
        for (int i = begin; i < end; i++) {
            for (int l = 0; l < LINES; l++) {
                int other = all[i * Kernels.LINKS + l];
                to.putInt(other < 0 ? i : other);
            }
        }
        return to.array();
    }

    Article article(int id) {
        return articles == null || id < 0 || id >= articles.count() ? null : new Article(id, articles.title(id), articles.text(id), 0);
    }

    /** @param start an article to begin at, or -1 @return nothing while the graph is being built */
    Answer find(String question, int start) throws Exception {
        if (!built || question.isBlank() || start >= articles.count()) {
            return null;
        }
        var now = graph;
        return gpu.submit(() -> {
            float[] asked = reader.read(question, space.onGpu());
            var found = now.find(asked, HITS, start);
            long begin = System.nanoTime();
            float[] alike = space.compare(asked);
            double exact = (System.nanoTime() - begin) / 1e6;
            var best = new HashSet<>(Arrays.stream(Space.best(alike, HITS)).map(Graph.Hit::id).toList());
            int right = (int) found.hits().stream().filter(h -> best.contains(h.id())).count();
            var hops = found.hops().stream().map(h -> new Hop(h.id(), articles.title(h.id()), articles.text(h.id()), h.score(), h.level(), h.seen())).toList();
            var hits = found.hits().stream().map(h -> new Article(h.id(), articles.title(h.id()), articles.text(h.id()), h.score())).toList();
            return new Answer(question, hops, hits, found.seen(), found.micros(), right, exact, space.onGpu());
        }).get();
    }

    void afresh() {
        if (built) {
            built = false;
            gpu.submit(() -> {
                try {
                    again();
                } catch (Throwable t) {
                    fail(t);
                }
            });
        }
    }

    void stop(@Observes ShutdownEvent event) throws Exception {
        gpu.shutdownNow();
        gpu.awaitTermination(5, TimeUnit.SECONDS);
    }
}
