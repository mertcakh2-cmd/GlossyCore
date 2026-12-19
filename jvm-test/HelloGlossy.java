import java.io.FileWriter;
import java.io.Writer;

public class HelloGlossy {
    public static void main(String[] args) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("Hello from Java inside Glossy Core!\n");
        String[] keys = {"java.version", "java.vendor", "java.vm.name", "java.home", "os.name", "os.arch"};
        for (String k : keys) sb.append(k).append(" = ").append(System.getProperty(k)).append('\n');
        long t = System.nanoTime();
        double x = 0;
        for (int i = 1; i < 20000000; i++) x += Math.sqrt(i);
        sb.append("cpu test: ").append((System.nanoTime() - t) / 1000000).append(" ms (").append(x > 0).append(")\n");
        sb.append("cores = ").append(Runtime.getRuntime().availableProcessors()).append('\n');
        sb.append("max heap = ").append(Runtime.getRuntime().maxMemory() / (1024 * 1024)).append(" MB\n");
        System.out.print(sb);
        String out = System.getProperty("glossy.out");
        if (out != null) {
            try (Writer w = new FileWriter(out)) { w.write(sb.toString()); }
        }
    }
}
