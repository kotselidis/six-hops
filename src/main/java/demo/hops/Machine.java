package demo.hops;

import com.sun.management.OperatingSystemMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** How busy the computer is, and which software does the work. */
final class Machine {

    private static final long PAUSE = 1000; // ms
    private static final boolean MAC = System.getProperty("os.name").startsWith("Mac");
    private static final Pattern BUSY = Pattern.compile("\"Device Utilization %\"=(\\d+)");
    private static final Pattern NUMBER = Pattern.compile("(?m)^\\s*(\\d+)\\s*$");

    /** In percent of the whole computer, or -1 if nobody knows. */
    record Load(int cpu, int gpu, int cores) {
    }

    record Software(String name, String version) {
    }

    private volatile Load load = new Load(-1, -1, Runtime.getRuntime().availableProcessors());

    void watch() {
        Thread.ofPlatform().name("machine").daemon().start(() -> {
            var system = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
            boolean known = true;
            try {
                while (true) {
                    double cpu = system.getCpuLoad();
                    int gpu = known ? gpu() : -1;
                    known = gpu >= 0;
                    load = new Load(cpu >= 0 ? (int) Math.round(cpu * 100) : -1, gpu, load.cores);
                    Thread.sleep(PAUSE);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    Load load() {
        return load;
    }

    /** macOS and the driver of NVIDIA tell it without special rights. */
    static int gpu() throws InterruptedException {
        var ask = MAC ? List.of("/usr/sbin/ioreg", "-r", "-d", "1", "-w", "0", "-c", "IOAccelerator")
                : List.of("nvidia-smi", "--query-gpu=utilization.gpu", "--format=csv,noheader,nounits");
        try {
            var process = new ProcessBuilder(ask).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            String said = new String(process.getInputStream().readAllBytes());
            process.waitFor(2, TimeUnit.SECONDS);
            return (MAC ? BUSY : NUMBER).matcher(said).results().mapToInt(m -> Integer.parseInt(m.group(1))).max().orElse(-1);
        } catch (IOException e) {
            return -1;
        }
    }

    static List<Software> software() {
        var all = new ArrayList<Software>();
        all.add(new Software("TornadoVM", version("io.github.beehive-lab/tornado-api")));
        all.add(new Software("jitNN", version("ai.beestream/jitnn-nn")));
        all.add(new Software("JVector", version("io.github.jbellis/jvector-base")));
        all.add(new Software("Quarkus", version("io.quarkus/quarkus-core")));
        all.add(new Software("Java", String.valueOf(Runtime.version().feature())));
        return all;
    }

    private static String version(String of) {
        try (var in = Machine.class.getClassLoader().getResourceAsStream("META-INF/maven/" + of + "/pom.properties")) {
            var all = new Properties();
            if (in != null) {
                all.load(in);
            }
            return all.getProperty("version", "").replaceFirst("-jdk.*", "");
        } catch (IOException e) {
            return "";
        }
    }
}
