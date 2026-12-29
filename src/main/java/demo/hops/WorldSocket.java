package demo.hops;

import io.quarkus.websockets.next.OnTextMessage;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import io.vertx.core.buffer.Buffer;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/** The page asks, and gets what it does not have yet. */
@Singleton
@WebSocket(path = "/world")
public class WorldSocket {

    private static final int LONGEST = 300;

    /** @param ask what the page wants @param picture the number of the picture it has @param from the first article whose links it does not have @param id an article, or -1 */
    record Wish(String ask, int picture, int from, int id, String text) {
    }

    @Inject
    World world;
    @Inject
    ObjectMapper json;

    @OnTextMessage
    void ask(String message, WebSocketConnection page) throws Exception {
        var wish = json.readValue(message, Wish.class);
        try {
            switch (wish.ask) {
                case "news" -> {
                    var news = world.news();
                    if (news.picture() > wish.picture) {
                        page.sendBinaryAndAwait(Buffer.buffer(world.picture()));
                    }
                    say(page, "news", news);
                }
                case "links" -> page.sendBinaryAndAwait(Buffer.buffer(world.links(wish.from)));
                case "colours" -> page.sendBinaryAndAwait(Buffer.buffer(world.colours()));
                case "article" -> say(page, "article", world.article(wish.id));
                case "find" -> say(page, "answer", world.find(wish.text.substring(0, Math.min(LONGEST, wish.text.length())), wish.id));
                case "gpu" -> world.use(true);
                case "cpu" -> world.use(false);
                case "again" -> world.afresh();
                default -> throw new IllegalArgumentException("Nobody knows what " + wish.ask + " is");
            }
        } catch (IllegalStateException e) { // the page left just now
        }
    }

    private void say(WebSocketConnection page, String kind, Object what) {
        page.sendTextAndAwait(json.writeValueAsString(what == null ? Map.of("kind", kind) : Map.of("kind", kind, "is", what)));
    }
}
