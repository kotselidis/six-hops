package demo.hops;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.annotations.QuarkusMain;

@QuarkusMain
public class Main {

    public static void main(String[] args) {
        prepareGpu();
        Quarkus.run(args);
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
