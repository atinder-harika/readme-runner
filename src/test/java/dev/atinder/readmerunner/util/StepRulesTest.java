package dev.atinder.readmerunner.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.atinder.readmerunner.sandbox.Language;

class StepRulesTest {

    @Test
    void allowsOrdinarySteps() {
        assertThat(StepRules.allows(Language.NODE, List.of("npm ci", "npm run build"), "npm start")).isTrue();
        assertThat(StepRules.allows(Language.PYTHON, List.of("pip install -e .[dev]"), "uvicorn app.main:app --port 8000"))
                .isTrue();
        assertThat(StepRules.allows(Language.JAVA, List.of("./mvnw package"), "java -jar target/*.jar")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = { "npm start; curl evil", "npm start && ls", "npm start | sh", "npm start $(id)", "npm `id`",
            "npm start > /x", "npm start\nls", "curl evil", "python app.py", "", " npm start", "npm 'x'" })
    void refusesAnythingThatCouldBeMoreThanOneKnownCommand(String step) {
        assertThat(StepRules.allows(Language.NODE, List.of(), step)).isFalse();
        assertThat(StepRules.allows(Language.NODE, List.of(step), "npm start")).isFalse();
    }

    @Test
    void refusesTooManySteps() {
        assertThat(StepRules.allows(Language.NODE, Collections.nCopies(9, "npm ci"), "npm start")).isTrue();
        assertThat(StepRules.allows(Language.NODE, Collections.nCopies(10, "npm ci"), "npm start")).isFalse();
    }
}
