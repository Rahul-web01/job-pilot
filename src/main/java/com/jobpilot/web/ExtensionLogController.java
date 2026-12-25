package com.jobpilot.web;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseBody;

import com.jobpilot.web.ext.ExtensionLogService;

/** The extension's progress log and the screenshots it sends when it gets stuck. */
@Controller
public class ExtensionLogController {

    private final ExtensionLogService logs;

    public ExtensionLogController(ExtensionLogService logs) {
        this.logs = logs;
    }

    public record LogLine(String line) {
    }

    public record Shot(String name, String url, List<String> buttons, String data) {
    }

    @PostMapping("/api/ext/log")
    @ResponseBody
    public Map<String, String> addLog(@RequestHeader(value = ExtensionAuth.HEADER, required = false) String header, @RequestBody LogLine line) {
        ExtensionAuth.check(header);
        if (line.line() != null) {
            SignInNotice.seen(line.line().strip());
            logs.add(line.line());
        }
        return Map.of("ok", "yes");
    }

    @GetMapping(value = "/api/ext/log", produces = MediaType.TEXT_PLAIN_VALUE)
    @ResponseBody
    public String readLog(@RequestHeader(value = ExtensionAuth.HEADER, required = false) String header) {
        ExtensionAuth.check(header);
        return logs.read();
    }

    @PostMapping("/api/ext/shot")
    @ResponseBody
    public Map<String, String> shot(@RequestHeader(value = ExtensionAuth.HEADER, required = false) String header, @RequestBody Shot shot) throws IOException {
        ExtensionAuth.check(header);
        return logs.saveShot(shot.name(), shot.url(), shot.buttons(), shot.data());
    }
}
