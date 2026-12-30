package com.jobpilot.web.ext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;

import org.springframework.stereotype.Service;

/** The extension's progress lines (kept in memory) and the screenshots it sends when stuck (kept in data/ext-shots). */
@Service
public class ExtensionLogService {

    /** The extension's progress lines, newest last, so you can follow a run without opening Chrome. */
    private final Deque<String> runLog = new ConcurrentLinkedDeque<>();

    public void add(String raw) {
        String line = raw.strip();
        runLog.addLast(LocalTime.now().withNano(0) + " " + line.substring(0, Math.min(400, line.length())));
        while (runLog.size() > 300) {
            runLog.pollFirst();
        }
    }

    /** The newest line, or null. */
    public String last() {
        return runLog.peekLast();
    }

    public String read() {
        return String.join("\n", runLog) + "\n";
    }

    /** A screenshot of a tab the extension got stuck on, kept in data/ext-shots for looking at later. */
    public Map<String, String> saveShot(String name, String url, List<String> buttons, String imageData) throws IOException {
        Path dir = com.jobpilot.DataDir.get().resolve("ext-shots");
        Files.createDirectories(dir);
        String base = LocalDateTime.now().withNano(0).toString().replace(':', '-') + "-"
                + String.valueOf(name).replaceAll("[^A-Za-z0-9]+", "-");
        String data = imageData == null ? "" : imageData.replaceFirst("^data:image/\\w+;base64,", "");
        if (!data.isEmpty() && data.length() < 8_000_000) {
            Files.write(dir.resolve(base + ".jpg"), Base64.getDecoder().decode(data));
        }
        Files.writeString(dir.resolve(base + ".txt"), url + "\n" + String.join("\n", buttons == null ? List.of() : buttons));
        return Map.of("ok", "yes");
    }
}
