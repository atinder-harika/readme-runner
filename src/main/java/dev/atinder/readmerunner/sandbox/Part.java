package dev.atinder.readmerunner.sandbox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Something in a repo that starts by itself, such as a backend. folder is empty when it's the whole repo. */
public record Part(String folder, Language language) {

    // Each part gets its own 1 GB of memory, so this also limits what one run can take.
    static final int MAX_PARTS = 3;

    private static final Set<String> NOT_APPS = Set.of("docs", "doc", "test", "tests", "e2e", "example", "examples",
            "sample", "samples", "scripts", "tools", "infra", "node_modules");

    /** Looks at the top of the repo first, and only then one folder down, for repos with a backend and a frontend. */
    public static List<Part> find(Collection<String> paths) {
        Map<String, Set<String>> folders = new TreeMap<>();
        for (String path : paths) {
            String[] names = path.split("/");
            if (names.length <= 2) {
                folders.computeIfAbsent(names.length == 1 ? "" : names[0], f -> new HashSet<>()).add(names[names.length - 1]);
            }
        }
        Optional<Language> whole = Language.detect(folders.getOrDefault("", Set.of()));
        if (whole.isPresent()) {
            return List.of(new Part("", whole.get()));
        }
        List<Part> parts = new ArrayList<>();
        folders.forEach((folder, files) -> {
            if (folder.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,49}") && !NOT_APPS.contains(folder.toLowerCase())) {
                Language.detect(files).ifPresent(language -> parts.add(new Part(folder, language)));
            }
        });
        return List.copyOf(parts.subList(0, Math.min(MAX_PARTS, parts.size())));
    }

    /** Goes in front of this part's log lines. The page groups commands by it. */
    String tag() {
        return folder.isEmpty() ? "" : "[" + folder + "] ";
    }
}
