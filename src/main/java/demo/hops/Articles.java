package demo.hops;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;

import tools.jackson.databind.ObjectMapper;

/** All articles of the Simple English Wikipedia: for each the beginning of its text, and the 384 numbers that say what it is about. */
final class Articles {

    static final int SIZE = 384;
    static final int LONGEST = 600; // letters that are kept
    private static final String FILE = "articles-1.bin";
    private static final int LINES = 4096; // read at once
    private static final Pattern PICTURES = Pattern.compile("(?:(?:thumb|thumbnail|left|right|center|frame|upright|\\d+(?:x\\d+)?px|alt=[^|]*)\\|)+");
    private static final Pattern HEADINGS = Pattern.compile("\\s*={2,}\\s*[^=]{1,80}={2,}\\s*");
    private static final String TITLE = "Title: ";
    private static final String CONTENT = " Content:";

    final float[][] vectors;
    private final String[] bodies;

    private Articles(float[][] vectors, String[] bodies) {
        this.vectors = vectors;
        this.bodies = bodies;
    }

    int count() {
        return vectors.length;
    }

    /** As the network read it, but not longer than {@link #LONGEST}. */
    String body(int i) {
        return bodies[i];
    }

    String title(int i) {
        String body = bodies[i];
        int end = body.indexOf(CONTENT);
        return body.startsWith(TITLE) && end > 0 ? body.substring(TITLE.length(), end).strip() : body.substring(0, Math.min(60, body.length()));
    }

    /** The beginning, without the leftovers of pictures and headings. */
    String text(int i) {
        String body = bodies[i];
        int begin = body.indexOf(CONTENT);
        String text = begin < 0 ? body : body.substring(begin + CONTENT.length());
        text = HEADINGS.matcher(PICTURES.matcher(text).replaceAll("")).replaceAll(" \u2026 ").replace("( or ", "(or ").strip();
        if (text.length() <= 330) {
            return text;
        }
        int end = text.lastIndexOf(' ', 320);
        return text.substring(0, end < 200 ? 320 : end) + " \u2026";
    }

    static boolean unpacked(Path folder) {
        return Files.exists(folder.resolve(FILE));
    }

    /** Turns the downloaded lines of JSON into a file that is read in a second. */
    static void unpack(Path folder, IntConsumer progress) throws IOException {
        var part = Files.createTempFile(folder, FILE, ".part");
        var json = new ObjectMapper();
        int count = 0;
        try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(new BufferedInputStream(Files.newInputStream(folder.resolve(Data.ARTICLES.file)), 1 << 20), 1 << 20), StandardCharsets.UTF_8), 1 << 20);
                var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(part), 1 << 20))) {
            var lines = new ArrayList<String>(LINES);
            for (boolean more = true; more;) {
                lines.clear();
                String line = null;
                while (lines.size() < LINES && (line = in.readLine()) != null) {
                    lines.add(line);
                }
                more = line != null;
                var packed = lines.parallelStream().map(text -> pack(json, text)).toList(); // keeps the order
                for (byte[] article : packed) {
                    out.write(article);
                }
                count += packed.size();
                progress.accept(count);
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(part);
            throw e;
        }
        Files.move(part, folder.resolve(FILE), StandardCopyOption.REPLACE_EXISTING);
    }

    private static byte[] pack(ObjectMapper json, String line) {
        var article = json.readTree(line);
        String body = article.get("body").asString();
        byte[] text = body.substring(0, Math.min(LONGEST, body.length())).getBytes(StandardCharsets.UTF_8);
        var numbers = article.get("all-MiniLM-L6-v2");
        if (numbers.size() != SIZE) {
            throw new IllegalStateException("An article has " + numbers.size() + " numbers instead of " + SIZE);
        }
        var to = ByteBuffer.allocate(4 + text.length + 4 * SIZE).order(ByteOrder.LITTLE_ENDIAN).putInt(text.length).put(text);
        for (int k = 0; k < SIZE; k++) {
            to.putFloat((float) numbers.get(k).asDouble());
        }
        return to.array();
    }

    /** @param most how many articles at most */
    static Articles read(Path folder, int most) throws IOException {
        try (var file = FileChannel.open(folder.resolve(FILE))) {
            var all = file.map(FileChannel.MapMode.READ_ONLY, 0, file.size()).order(ByteOrder.LITTLE_ENDIAN);
            var starts = new ArrayList<Integer>(230_000);
            for (int at = 0; at < all.limit() && starts.size() < most; at += 4 + all.getInt(at) + 4 * SIZE) {
                starts.add(at);
            }
            var vectors = new float[starts.size()][];
            var bodies = new String[starts.size()];
            IntStream.range(0, vectors.length).parallel().forEach(i -> {
                int at = starts.get(i);
                var text = new byte[all.getInt(at)];
                all.get(at + 4, text);
                bodies[i] = new String(text, StandardCharsets.UTF_8);
                var vector = new float[SIZE];
                all.slice(at + 4 + text.length, 4 * SIZE).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(vector);
                vectors[i] = vector;
            });
            return new Articles(vectors, bodies);
        }
    }
}
