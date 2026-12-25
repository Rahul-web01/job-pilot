package com.jobpilot.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The header check every extension call goes through, so ordinary web pages can't read your details. */
final class ExtensionAuth {

    static final String HEADER = "X-JobPilot";

    private ExtensionAuth() {
    }

    static void check(String header) {
        if (!"extension".equals(header)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the JobPilot extension may call this");
        }
    }
}
