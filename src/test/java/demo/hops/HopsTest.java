package demo.hops;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** With 20,000 of the real articles. Without the downloaded data there is nothing to test. */
class HopsTest {

    private static final String[] QUESTIONS = {"why is the sky blue", "a river in Germany", "who invented the telephone", "football players from Brazil", "animals that live in the desert",
            "music from Vienna", "an actor who was in a film about space", "how do volcanoes form", "a disease of the lungs", "kings of England"};

    private static Articles articles;
    private static Graph graph;
    private static Space space;
    private static Reader reader;

    @BeforeAll
    static void build() throws Exception {
        var folder = Path.of(System.getenv().getOrDefault("DATA", System.getProperty("user.home") + "/.cache/six-hops"));
        Assumptions.assumeTrue(Articles.unpacked(folder) || !Data.ARTICLES.missing(folder), "no articles in " + folder);
        Main.prepareGpu();
        if (!Articles.unpacked(folder)) {
            Articles.unpack(folder, count -> { });
        }
        articles = Articles.read(folder, 20_000);
        reader = new Reader(folder);
        space = new Space(articles.vectors);
        graph = new Graph(articles.vectors);
        graph.build(count -> { }, true);
    }

    @AfterAll
    static void close() throws Exception {
        if (space != null) {
            space.close();
        }
    }

    @Test
    void theNetworkReadsAsTheOneThatReadTheArticles() {
        int[] some = IntStream.range(0, articles.count()).filter(i -> articles.body(i).length() < 150).limit(20).toArray();
        for (int i : some) {
            float same = dot(reader.read(articles.body(i)), articles.vectors[i]);
            assertTrue(same > 0.999, articles.title(i) + ": " + same);
        }
    }

    @Test
    void everyArticleHasATitle() {
        for (int i = 0; i < articles.count(); i++) {
            assertTrue(!articles.title(i).isBlank() && !articles.title(i).startsWith("Title:"), articles.body(i));
        }
    }

    @Test
    void theGpuComparesRight() throws Exception {
        float[] question = reader.read(QUESTIONS[0]);
        float[] alike = space.compare(question);
        for (int i = 0; i < articles.count(); i += 97) {
            assertEquals(dot(question, articles.vectors[i]), alike[i], 1e-4);
        }
        var sorted = IntStream.range(0, alike.length).boxed().sorted((a, b) -> Float.compare(alike[b], alike[a])).limit(10).mapToInt(i -> i).toArray();
        assertArrayEquals(sorted, Arrays.stream(Space.best(alike, 10)).mapToInt(Graph.Hit::id).toArray());
    }

    @Test
    void theSearchFindsNearlyAllAndSeesFew() throws Exception {
        int right = 0;
        for (String text : QUESTIONS) {
            float[] question = reader.read(text);
            var exact = new HashSet<Integer>();
            for (var hit : Space.best(space.compare(question), 10)) {
                exact.add(hit.id());
            }
            var found = graph.find(question, 10, -1);
            right += (int) found.hits().stream().filter(h -> exact.contains(h.id())).count();
            assertTrue(found.seen() < articles.count() / 5, text + " saw " + found.seen());
        }
        assertTrue(right >= 90, "only " + right + " of 100");
    }

    @Test
    void theWayThatIsShownIsTheWayOfTheSearch() {
        for (String text : QUESTIONS) {
            float[] question = reader.read(text);
            var found = graph.find(question, 10, -1);
            var walked = graph.walk(question, 10, -1);
            var both = new HashSet<>(found.hits().stream().map(Graph.Hit::id).toList());
            both.retainAll(walked.hits().stream().map(Graph.Hit::id).toList());
            assertEquals(10, both.size(), text);
            assertEquals(walked.hits().getFirst().id(), found.hops().getLast().id());
            for (int h = 1; h < found.hops().size(); h++) { // each hop follows a link
                var before = found.hops().get(h - 1);
                int next = found.hops().get(h).id();
                assertTrue(Arrays.stream(before.seen()).anyMatch(s -> s == next), text + ", hop " + h);
            }
        }
    }

    @Test
    void aSearchCanBeginAnywhere() {
        float[] question = reader.read("kings of England");
        for (int start = 5; start < 20_000; start += 4001) {
            var found = graph.find(question, 10, start);
            assertEquals(start, found.hops().getFirst().id());
            assertTrue(found.hits().getFirst().score() > 0.4, "from " + articles.title(start));
        }
    }

    @Test
    void linkedArticlesComeTogether() throws Exception {
        space.afresh();
        double before = apart();
        for (int i = 0; i < 100; i++) {
            space.move(graph.links(), 0.5f * (1 - i / 100f));
        }
        double after = apart();
        assertTrue(after < before / 2, before + " -> " + after);
    }

    @Test
    void theCpuDoesTheSameAsTheGpu() throws Exception {
        float[] question = reader.read(QUESTIONS[1]);
        assertTrue(dot(question, reader.read(QUESTIONS[1], false)) > 0.9999);
        float[] alike = space.compare(question);
        space.use(false);
        try {
            assertArrayEquals(alike, space.compare(question), 1e-4f);
        } finally {
            space.use(true);
        }
        try (var one = new Space(articles.vectors); var other = new Space(articles.vectors)) {
            one.afresh();
            other.use(false);
            other.afresh();
            one.move(graph.links(), 0.5f);
            other.move(graph.links(), 0.5f);
            float[] a = one.places();
            float[] b = other.places();
            int same = 0;
            for (int i = 0; i < a.length; i++) {
                same += Math.abs(a[i] - b[i]) < 0.01f ? 1 : 0;
            }
            assertTrue(same > a.length * 0.999, same + " of " + a.length);
        }
    }

    @Test
    void theWorkCanGoFromOneToTheOther() throws Exception {
        space.afresh();
        double before = apart();
        for (int i = 0; i < 100; i++) {
            float[] was = space.places();
            space.use(i / 10 % 2 == 0);
            assertArrayEquals(was, space.places());
            space.move(graph.links(), 0.5f * (1 - i / 100f));
        }
        space.use(true);
        assertTrue(apart() < before / 2);
    }

    @Test
    void theSoftwareIsNamedWithItsVersion() {
        for (var software : Machine.software()) {
            assertTrue(!software.version().isBlank(), software.name());
        }
    }

    /** How far linked articles are from each other, compared with any two. */
    private static double apart() {
        float[] at = space.places();
        int[] links = graph.links();
        double linked = 0;
        double any = 0;
        for (int i = 0; i < articles.count(); i++) {
            linked += distance(at, i, links[i * Kernels.LINKS]);
            any += distance(at, i, (int) (i * 7919L % articles.count()));
        }
        assertTrue(any > 0 && any < 1e9);
        return linked / any;
    }

    private static double distance(float[] at, int a, int b) {
        return Math.hypot(Math.hypot(at[3 * a] - at[3 * b], at[3 * a + 1] - at[3 * b + 1]), at[3 * a + 2] - at[3 * b + 2]);
    }

    private static float dot(float[] a, float[] b) {
        float sum = 0;
        for (int k = 0; k < a.length; k++) {
            sum += a[k] * b[k];
        }
        return sum;
    }
}
