package dev.atinder.readmerunner.sandbox;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Order matters: the first match wins, the same way Railway's Railpack does it. */
enum Language {

    JAVA("Java", "maven:3.9-eclipse-temurin-25", List.of("pom.xml", "gradlew"), """
            set -e
            if [ -f pom.xml ]; then mvn -B -ntp -DskipTests package
            else sh ./gradlew --no-daemon build -x test
            fi
            """, """
            jar=$(ls target/*.jar build/libs/*.jar 2>/dev/null | grep -vE '(sources|javadoc|tests|plain)[.]jar$' | head -n 1)
            [ -n "$jar" ] || { echo "The build made no jar file to run"; exit 1; }
            exec java -jar "$jar"
            """),

    PYTHON("Python", "python:3.13", List.of("requirements.txt", "pyproject.toml"), """
            set -e
            python -m venv .venv
            if [ -f requirements.txt ]; then .venv/bin/pip install -r requirements.txt
            else .venv/bin/pip install .
            fi
            """, """
            export PYTHONUNBUFFERED=1
            [ -f manage.py ] && exec .venv/bin/python manage.py runserver 8000
            for f in main app server run; do
              [ -f $f.py ] || continue
              # FastAPI and Flask files often only define the app, and need a server to start it.
              grep -q 'FastAPI(' $f.py && [ -x .venv/bin/uvicorn ] && exec .venv/bin/uvicorn $f:app
              grep -q 'Flask(' $f.py && [ -x .venv/bin/flask ] && exec .venv/bin/flask --app $f run
              exec .venv/bin/python $f.py
            done
            echo "Found no main.py, app.py, server.py, run.py or manage.py to start"
            exit 1
            """),

    NODE("Node", "node:24", List.of("package.json"), """
            set -e
            if [ -f package-lock.json ]; then npm ci; else npm install; fi
            npm run build --if-present
            """, """
            if node -e 'process.exit(require("./package.json").scripts?.start ? 0 : 1)'; then exec npm start; fi
            exec node .
            """);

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
        this.install = install;
        this.run = run;
    }

    static Optional<Language> detect(Set<String> filesInRepo) {
        return Arrays.stream(values()).filter(l -> l.files.stream().anyMatch(filesInRepo::contains)).findFirst();
    }
}
