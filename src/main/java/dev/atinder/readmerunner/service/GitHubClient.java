package dev.atinder.readmerunner.service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonProperty;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import dev.atinder.readmerunner.sandbox.Language;

/** Looks up public repos. Answers are kept for 10 minutes, because GitHub allows 60 calls an hour without a token. */
@Service
@Profile("!worker")
public class GitHubClient {

    /** language is null when we can't run the repo. */
    public record Repo(String name, String description, int stars, long sizeKb, String sha, Language language,
            List<String> files) {

        public String url() {
            return "https://github.com/" + name;
        }
    }

    private record Details(@JsonProperty("full_name") String fullName, String description,
            @JsonProperty("stargazers_count") int stars, @JsonProperty("size") long sizeKb) {
    }

    private record Tree(List<Entry> tree) {
    }

    private record Entry(String path, String type) {
    }

    private record Cached(Repo repo, Instant until) {
    }

    private static final int CACHE_SIZE = 500;
    private static final int MAX_FILES = 2_000;

    private final RestClient api;
    private final Map<String, Cached> cache = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    public GitHubClient(@Value("${github.api-url}") String url, @Value("${github.token}") String token) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(5_000);
        requests.setReadTimeout(10_000);
        RestClient.Builder builder = RestClient.builder().requestFactory(requests).baseUrl(url);
        if (!token.isBlank()) {
            builder.defaultHeader("Authorization", "Bearer " + token);
        }
        this.api = builder.build();
    }

    /** Answers 404 for a missing or private repo, and 503 when GitHub can't be asked right now. */
    public Repo find(String owner, String name) {
        String key = (owner + "/" + name).toLowerCase();
        synchronized (cache) {
            Cached cached = cache.get(key);
            if (cached != null && cached.until().isAfter(Instant.now())) {
                return cached.repo();
            }
        }
        Repo repo = load(owner, name);
        synchronized (cache) {
            cache.put(key, new Cached(repo, Instant.now().plus(Duration.ofMinutes(10))));
        }
        return repo;
    }

    private Repo load(String owner, String name) {
        try {
            Details details = api.get().uri("/repos/{owner}/{name}", owner, name).retrieve().body(Details.class);
            String sha = api.get().uri("/repos/{owner}/{name}/commits/HEAD", owner, name)
                    .header("Accept", "application/vnd.github.sha").retrieve().body(String.class);
            Tree tree = api.get().uri("/repos/{owner}/{name}/git/trees/{sha}?recursive=1", owner, name, sha)
                    .retrieve().body(Tree.class);
            List<String> files = tree.tree().stream().filter(e -> "blob".equals(e.type())).map(Entry::path)
                    .limit(MAX_FILES).toList();
            Set<String> atTheTop = tree.tree().stream().map(Entry::path).filter(p -> !p.contains("/"))
                    .collect(Collectors.toSet());
            return new Repo(details.fullName(), details.description(), details.stars(), details.sizeKb(), sha,
                    Language.detect(atTheTop).orElse(null), files);
        } catch (HttpClientErrorException.NotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There's no public repo called " + owner + "/" + name);
        } catch (HttpClientErrorException.Conflict e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That repo is empty");
        } catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "GitHub isn't answering us right now. Try again in a few minutes.", e);
        }
    }
}
