package demo.hops;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.annotations.QuarkusMain;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;

@QuarkusMain
public class Main {

    public static void main(String[] args) {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8160"));
        if (taken(port)) {
            System.err.printf("%nPort %d is in use, perhaps by another Six Hops: look at http://localhost:%d%nTo start one more, choose another port, such as PORT=%d%n%n", port, port, port + 1);
            System.exit(1);
        }
        prepareGpu();
        Quarkus.run(args);
    }

    /** Better to know this before all articles are read. */
    static boolean taken(int port) {
        try (var socket = new ServerSocket()) {
            socket.setReuseAddress(true); // a demo that has just ended does not count
            socket.bind(new InetSocketAddress("127.0.0.1", port));
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    /** What TornadoVM has to know before its first use. */
    static void prepareGpu() {
        if (System.getProperty("tornado.device.memory") == null) {
            System.setProperty("tornado.device.memory", System.getenv().getOrDefault("GPU_MEMORY", "4GB"));
        }
        // with the drivers for CUDA and Metal side by side, TornadoVM would ask for CUDA, also on a Mac
        if (System.getProperty("os.name").startsWith("Mac") && System.getProperty("tornado.metal.priority") == null) {
            System.setProperty("tornado.metal.priority", "100");
        }
    }
}
