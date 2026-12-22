package com.danz.ipwl.manager;

import com.danz.ipwl.IPWLMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * History of blocked connection attempts.
 * <ul>
 *   <li>The last {@code blockedHistorySize} attempts are kept in memory for {@code /ipwl blocked}.</li>
 *   <li>Every attempt is also appended to {@code config/ipwl_blocked.log} (one line:
 *       {@code time | name | ip | reason}) when {@code logBlockedToFile} is on. The file is rotated to
 *       {@code ipwl_blocked.log.1} at about 1 MB, and the tail is reloaded on server start.</li>
 * </ul>
 */
public final class BlockLog {

    public record Entry(String time, String name, String ip, String reason) {}

    private static final long MAX_FILE_BYTES = 1_000_000L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Deque<Entry> recent = new ArrayDeque<>();

    private BlockLog() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("ipwl_blocked.log");
    }

    private static int capacity() {
        var cfg = IPWLMod.getConfig();
        return cfg == null ? 100 : cfg.getBlockedHistorySize();
    }

    /** Names and reasons can come from the network: no control characters, no field separator. */
    private static String clean(String s) {
        if (s == null) return "?";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            sb.append(c < 0x20 || c == 0x7f || c == '|' ? '/' : c);
        }
        return sb.toString();
    }

    /** Records one blocked attempt (memory + file). */
    public static synchronized void add(String name, String ip, String reason) {
        Entry e = new Entry(LocalDateTime.now().format(TIME), clean(name), clean(ip), clean(reason));

        // The same attempt repeated within the same second (a client retrying in a loop) is one line
        Entry last = recent.peekLast();
        if (last != null && last.equals(e)) return;

        recent.addLast(e);
        int cap = capacity();
        while (recent.size() > cap) recent.removeFirst();

        var cfg = IPWLMod.getConfig();
        if (cfg == null || cfg.isLogBlockedToFile()) append(e);
    }

    /** The most recent attempts, newest first. */
    public static synchronized List<Entry> latest(int n) {
        List<Entry> out = new ArrayList<>();
        var it = recent.descendingIterator();
        while (it.hasNext() && out.size() < n) out.add(it.next());
        return out;
    }

    /** Reloads the tail of the log file into memory (called when the server starts). */
    public static synchronized void load() {
        recent.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            int cap = capacity();
            for (String line : lines.subList(Math.max(0, lines.size() - cap), lines.size())) {
                String[] p = line.split(" \\| ", 4);
                if (p.length == 4) recent.addLast(new Entry(p[0], p[1], p[2], p[3]));
            }
        } catch (IOException | RuntimeException e) {
            IPWLMod.LOGGER.error("[IPWL] Failed to read blocked-attempts log: {}", e.getMessage());
        }
    }

    private static void append(Entry e) {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            if (Files.exists(f) && Files.size(f) > MAX_FILE_BYTES) {
                Files.move(f, f.resolveSibling(f.getFileName() + ".1"), StandardCopyOption.REPLACE_EXISTING);
            }
            String line = e.time() + " | " + e.name() + " | " + e.ip() + " | " + e.reason()
                    + System.lineSeparator();
            Files.writeString(f, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ex) {
            IPWLMod.LOGGER.error("[IPWL] Failed to write blocked-attempts log: {}", ex.getMessage());
        }
    }
}
