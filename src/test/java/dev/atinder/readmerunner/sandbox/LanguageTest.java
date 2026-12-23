package dev.atinder.readmerunner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

class LanguageTest {

    @Test
    void findsEachLanguage() {
        assertThat(Language.detect(Set.of("README.md", "pom.xml"))).contains(Language.JAVA);
        assertThat(Language.detect(Set.of("gradlew"))).contains(Language.JAVA);
        assertThat(Language.detect(Set.of("requirements.txt"))).contains(Language.PYTHON);
        assertThat(Language.detect(Set.of("pyproject.toml"))).contains(Language.PYTHON);
        assertThat(Language.detect(Set.of("package.json"))).contains(Language.NODE);
        assertThat(Language.detect(Set.of("README.md", "Cargo.toml"))).isEmpty();
    }

    @Test
    void firstMatchWins() {
        assertThat(Language.detect(Set.of("package.json", "requirements.txt", "pom.xml"))).contains(Language.JAVA);
        assertThat(Language.detect(Set.of("package.json", "requirements.txt"))).contains(Language.PYTHON);
    }
}
