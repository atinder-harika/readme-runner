package dev.atinder.readmerunner.sandbox;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Order matters: the first match wins, the same way Railway's Railpack does it. */
public enum Language {

    JAVA("Java", "maven:3.9-eclipse-temurin-25", List.of("pom.xml", "gradlew"), """
            set -e
            if [ -f pom.xml ]; then show mvn -B -ntp -DskipTests package
            else show sh ./gradlew --no-daemon build -x test
            fi
            """, """
            jar=$(ls target/*.jar build/libs/*.jar 2>/dev/null | grep -vE '(sources|javadoc|tests|plain)[.]jar$' | head -n 1)
            [ -n "$jar" ] || { echo "The build made no jar file to run"; exit 1; }
            start java -jar "$jar"
            """),

    PYTHON("Python", "python:3.13", List.of("requirements.txt", "pyproject.toml"), """
            set -e
            show python -m venv .venv
            if [ -f requirements.txt ]; then show .venv/bin/pip install -r requirements.txt
            else show .venv/bin/pip install .
            fi
            """, """
            [ -f manage.py ] && start .venv/bin/python manage.py runserver 8000
            for f in main app server run; do
              [ -f $f.py ] || continue
              # FastAPI and Flask files often only define the app, and need a server to start it.
              grep -q 'FastAPI(' $f.py && [ -x .venv/bin/uvicorn ] && start .venv/bin/uvicorn $f:app
              grep -q 'Flask(' $f.py && [ -x .venv/bin/flask ] && start .venv/bin/flask --app $f run
              start .venv/bin/python $f.py
            done
            echo "Found no main.py, app.py, server.py, run.py or manage.py to start"
            exit 1
            """),

    NODE("Node", "node:24", List.of("package.json"), """
            set -e
            if [ -f package-lock.json ]; then show npm ci; else show npm install; fi
            show npm run build --if-present
            """, """
            has() { node -e "process.exit(require('./package.json').scripts?.$1 ? 0 : 1)"; }
            if has start; then start npm start; fi
            if has dev; then start npm run dev; fi
            start node .
            """);

    /** show prints a command before running it. start does the same, and replaces the shell with it. */
    private static final String HELPERS = """
            show() { echo "$ $*"; "$@"; }
            start() { echo "$ $*"; exec "$@"; }
            """;

    /** For projects made for Java 21 or older. Many of them don't build on 25, mostly because of Lombok. */
    static final String OLDER_JAVA_IMAGE = "maven:3.9-eclipse-temurin-21";
    static final String GIT_IMAGE = "alpine/git:latest";

    final String label;
    final String image;
    final List<String> files;
    final String install;
    final String run;

    Language(String label, String image, List<String> files, String install, String run) {
        this.label = label;
        this.image = image;
        this.files = files;
        this.install = HELPERS + install;
        this.run = HELPERS + run;
    }

    /** The same as install, but with the README's commands. */
    String installWith(List<String> steps) {
        String setup = this == PYTHON ? "show python -m venv .venv\nshow . .venv/bin/activate\n" : "";
        return HELPERS + "set -e\n" + setup + steps.stream().map(step -> "show " + step + "\n").collect(Collectors.joining());
    }

    String runWith(String step) {
        return HELPERS + (this == PYTHON ? ". .venv/bin/activate\n" : "") + "start " + step + "\n";
    }

    String image(boolean newestJava) {
        return this == JAVA && !newestJava ? OLDER_JAVA_IMAGE : image;
    }

    public String label() {
        return label;
    }

    public static Optional<Language> detect(Set<String> filesInRepo) {
        return Arrays.stream(values()).filter(l -> l.files.stream().anyMatch(filesInRepo::contains)).findFirst();
    }
}
