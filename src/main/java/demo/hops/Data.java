package demo.hops;

import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.function.LongConsumer;

/** What the demo needs from Hugging Face. It comes the first time, and is checked. */
enum Data {

    ARTICLES("wiki_minilm.ndjson.gz", "datasets/Supabase/wikipedia-en-embeddings", 654_784_495, "3bc4755a26037f4d78b8a931d84c2a7c5d5271aa6e64bb976d1d8b4cb29b97bc"),
    NETWORK("model.safetensors", "sentence-transformers/all-MiniLM-L6-v2", 90_868_376, "53aa51172d142c89d9012cce15ae4d6cc0ca6895895114379cacb4fab128d9db"),
    PIECES("vocab.txt", "sentence-transformers/all-MiniLM-L6-v2", 231_508, "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3");

    final String file;
    final long size;
    private final String from;
    private final String sum;

    Data(String file, String from, long size, String sum) {
        this.file = file;
        this.from = from;
        this.size = size;
        this.sum = sum;
    }

    boolean missing(Path folder) {
        return !Files.exists(folder.resolve(file));
    }

    /** The file gets its name only when it is complete and right. @param progress hears how many bytes have come */
    void fetch(Path folder, LongConsumer progress) throws Exception {
        Files.createDirectories(folder);
        var part = Files.createTempFile(folder, file, ".part");
        try (var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()) {
            var uri = URI.create("https://huggingface.co/" + from + "/resolve/main/" + file);
            var answer = client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofInputStream());
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = new DigestInputStream(new BufferedInputStream(new Counting(answer.body(), progress), 1 << 16), digest)) {
                if (answer.statusCode() != 200) {
                    throw new IOException("Hugging Face does not give out " + file + " (" + answer.statusCode() + ")");
                }
                Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(sum)) {
                throw new IOException(file + " arrived damaged, or was changed. Start again to fetch it once more");
            }
            Files.move(part, folder.resolve(file), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static final class Counting extends FilterInputStream {

        private final LongConsumer progress;
        private long count;

        Counting(InputStream in, LongConsumer progress) {
            super(in);
            this.progress = progress;
        }

        @Override
        public int read(byte[] to, int at, int length) throws IOException {
            int n = super.read(to, at, length);
            if (n > 0) {
                count += n;
                progress.accept(count);
            }
            return n;
        }
    }
}
