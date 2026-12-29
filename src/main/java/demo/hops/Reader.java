package demo.hops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;

import ai.beestream.jitnn.Backend;
import ai.beestream.jitnn.Grad;
import ai.beestream.jitnn.JitnnRuntime;
import ai.beestream.jitnn.nn.models.Bert;
import ai.beestream.jitnn.nn.text.Tokenizer;
import tools.jackson.databind.ObjectMapper;

/** all-MiniLM-L6-v2 in jitNN: turns a question into 384 numbers. The same network has read all articles, so the numbers can be compared. */
final class Reader {

    private static final int LONGEST = 64; // pieces of words. Always the same shape, so the GPU code is made only once
    private static final String SHAPE = """
            {"model_type": "bert", "hidden_act": "gelu", "hidden_size": 384, "intermediate_size": 1536, "layer_norm_eps": 1e-12, "max_position_embeddings": 512,
             "num_attention_heads": 12, "num_hidden_layers": 6, "pad_token_id": 0, "position_embedding_type": "absolute", "type_vocab_size": 2, "vocab_size": 30522}
            """;

    /** The words of BERT, in the form that jitNN reads. */
    private static final String CUTTING = """
            {"added_tokens": [], "normalizer": {"type": "BertNormalizer", "clean_text": true, "handle_chinese_chars": true, "strip_accents": null, "lowercase": true},
             "pre_tokenizer": {"type": "BertPreTokenizer"}, "post_processor": {"type": "BertProcessing", "cls": ["[CLS]", 101], "sep": ["[SEP]", 102]},
             "model": {"type": "WordPiece", "unk_token": "[UNK]", "continuing_subword_prefix": "##", "max_input_chars_per_word": 100, "vocab": %s}}
            """;

    private final Tokenizer pieces;
    private final Bert network;

    Reader(Path folder) throws IOException {
        Files.writeString(folder.resolve("config.json"), SHAPE);
        var numbers = new LinkedHashMap<String, Integer>();
        for (String piece : Files.readAllLines(folder.resolve(Data.PIECES.file))) {
            numbers.put(piece, numbers.size());
        }
        Files.writeString(folder.resolve("tokenizer.json"), CUTTING.formatted(new ObjectMapper().writeValueAsString(numbers)));
        pieces = Tokenizer.load(folder);
        network = Bert.fromHuggingFace(folder);
        network.train(false);
    }

    /** @return {@link Articles#SIZE} numbers with length 1 */
    float[] read(String text, boolean gpu) {
        return gpu ? read(text) : JitnnRuntime.with(Backend.CPU, () -> read(text));
    }

    float[] read(String text) {
        var cut = pieces.encode(text, null, LONGEST).ids();
        var there = new int[LONGEST];
        Arrays.fill(there, 0, cut.length, 1);
        var batch = new Tokenizer.Batch(Arrays.copyOf(cut, LONGEST), new int[LONGEST], there, 1, LONGEST);
        float[] thoughts = Grad.inference(() -> network.encode(batch.ids(), batch.typeIds(), batch.additiveMask())).toFloatArray();
        var meaning = new float[Articles.SIZE];
        for (int i = 0; i < cut.length * Articles.SIZE; i++) {
            meaning[i % Articles.SIZE] += thoughts[i];
        }
        double length = 0;
        for (float m : meaning) {
            length += m * m;
        }
        for (int k = 0; k < meaning.length; k++) {
            meaning[k] /= (float) Math.sqrt(length);
        }
        return meaning;
    }
}
