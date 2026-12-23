package dev.atinder.readmerunner.util;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import dev.atinder.readmerunner.sandbox.Language;

/** Decides which AI-suggested commands we accept. The sandbox would contain a bad one, this keeps nonsense out. */
public final class StepRules {

    public static final int MAX_STEPS = 10;

    private static final Map<Language, List<String>> PROGRAMS = Map.of(
            Language.NODE, List.of("npm", "npx", "yarn", "node"),
            Language.PYTHON, List.of("python", "pip", "uvicorn", "flask", "gunicorn", "streamlit"),
            Language.JAVA, List.of("mvn", "./mvnw", "./gradlew", "java"));

    // No quotes, ;, |, &, $, backticks, <, > or new lines, so one command can never become two.
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9 ._/:=@,+*\\[\\]-]{1,200}");

    private StepRules() {
    }

    public static List<String> programs(Language language) {
        return PROGRAMS.get(language);
    }

    public static boolean allows(Language language, List<String> install, String run) {
        return install.size() < MAX_STEPS && install.stream().allMatch(step -> allows(language, step))
                && allows(language, run);
    }

    private static boolean allows(Language language, String step) {
        return step != null && SAFE.matcher(step).matches() && PROGRAMS.get(language).contains(step.split(" ")[0]);
    }
}
