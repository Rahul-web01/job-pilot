package com.jobpilot.outreach;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Addresses that bounced or whose mail server said they don't exist. Their emails and contacts are deleted; only the
 * address is kept (in data/bounced-addresses.txt) so it's never found or emailed again.
 */
@Component
public class BouncedAddresses {

    private static final Logger log = LoggerFactory.getLogger(BouncedAddresses.class);

    private final Path file;
    private final Set<String> all = ConcurrentHashMap.newKeySet();
    private final OutreachEmailRepository emails;
    private final ContactRepository contacts;

    public BouncedAddresses(@Value("${jobpilot.data-dir}") String dataDir, OutreachEmailRepository emails, ContactRepository contacts) {
        this.file = Path.of(dataDir, "bounced-addresses.txt");
        this.emails = emails;
        this.contacts = contacts;
        try {
            if (Files.exists(file)) Files.readAllLines(file).stream().map(String::strip).filter(s -> !s.isEmpty()).forEach(all::add);
        } catch (Exception e) {
            log.warn("Couldn't read {}: {}", file, e.getMessage());
        }
    }

    public boolean contains(String email) {
        return email != null && all.contains(email.strip().toLowerCase(Locale.ROOT));
    }

    public synchronized void add(String email) {
        String e = email.strip().toLowerCase(Locale.ROOT);
        if (!all.add(e)) return;
        try {
            Files.writeString(file, e + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ex) {
            log.warn("Couldn't save bounced address: {}", ex.getMessage());
        }
    }

    /** Every 5 minutes: emails that bounced or whose address doesn't exist are deleted with their contacts. */
    @Scheduled(initialDelay = 60_000, fixedDelay = 5 * 60_000)
    public int purge() {
        int n = 0;
        for (OutreachEmail x : emails.findAllByOrderByIdDesc()) {
            boolean bounced = x.getError() != null && x.getError().startsWith("Bounced");
            if (!bounced && !contains(x.getToEmail())) continue;
            if (x.getStatus() == OutreachStatus.SENT || x.getStatus() == OutreachStatus.REPLIED) continue; // delivered: kept
            add(x.getToEmail());
            emails.delete(x);
            contacts.findByEmailIgnoreCase(x.getToEmail()).forEach(contacts::delete);
            n++;
        }
        if (n > 0) log.info("Deleted {} emails to addresses that bounced or don't exist", n);
        return n;
    }
}
