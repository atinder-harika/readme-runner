package dev.atinder.readmerunner.util;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GitHubUrl {

    // The (?!...) part refuses names made only of dots, such as "..", and a bare ".git".
    private static final Pattern REPO = Pattern.compile(
            "https://github\\.com/([A-Za-z0-9][A-Za-z0-9-]{0,38})/(?!\\.+(?:git)?$)([A-Za-z0-9._-]{1,100}?)(?:\\.git)?");

    private GitHubUrl() {
    }

    /** Splits a normalized URL into owner and name. */
    public static String[] ownerAndName(String normalizedUrl) {
        return normalizedUrl.substring("https://github.com/".length()).split("/");
    }

    /** Returns https://github.com/owner/repo without .git, or empty if it isn't exactly a repo URL. */
    public static Optional<String> normalize(String url) {
        Matcher m = REPO.matcher(url);
        return m.matches()
                ? Optional.of("https://github.com/" + m.group(1) + "/" + m.group(2))
                : Optional.empty();
    }
}
