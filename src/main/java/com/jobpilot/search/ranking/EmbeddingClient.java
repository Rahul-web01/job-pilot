package com.jobpilot.search.ranking;

import com.jobpilot.config.JobPilotProperties;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Text embeddings from the local Ollama model nomic-embed-text (free, nothing leaves the laptop). Cached per text. */
@Component
public class EmbeddingClient {

    static final String MODEL = "nomic-embed-text";
    private final RestClient http;
    private final String url;
    /** Recent embeddings, keyed by the text itself (hash codes collide), at most 5,000 kept. */
    private final Map<String, float[]> cache = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
            return size() > 5_000;
        }
    });

    public EmbeddingClient(JobPilotProperties props) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(60_000);
        this.http = RestClient.builder().requestFactory(factory).build();
        this.url = props.ollama() == null || props.ollama().url() == null ? "http://localhost:11434" : props.ollama().url();
    }

    record EmbedResponse(List<float[]> embeddings) {
    }

    /** The embedding of the text, or throws {@link EmbeddingUnavailableException} if Ollama or the model is missing. */
    public float[] embed(String text) {
        String t = text == null ? "" : text.length() > 6000 ? text.substring(0, 6000) : text;
        float[] known = cache.get(t);
        if (known != null) {
            return known;
        }
        // asked outside any lock: one slow Ollama answer mustn't hold up other texts
        try {
            EmbedResponse r = http.post().uri(url + "/api/embed").contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("model", MODEL, "input", t)).retrieve().body(EmbedResponse.class);
            if (r == null || r.embeddings() == null || r.embeddings().isEmpty()) {
                throw new EmbeddingUnavailableException("Ollama returned no embedding");
            }
            float[] e = r.embeddings().get(0);
            cache.put(t, e);
            return e;
        } catch (RestClientException e) {
            throw new EmbeddingUnavailableException("Ollama embeddings unavailable (run: ollama pull " + MODEL + "): " + e.getMessage());
        }
    }

    static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    public static class EmbeddingUnavailableException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public EmbeddingUnavailableException(String message) {
            super(message);
        }
    }
}
