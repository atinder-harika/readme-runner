package dev.atinder.readmerunner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class PartTest {

    @Test
    void findsABackendAndAFrontendInTheirFolders() {
        assertThat(Part.find(List.of("README.md", "backend/pom.xml", "frontend/package.json", "frontend/src/main.tsx")))
                .containsExactly(new Part("backend", Language.JAVA), new Part("frontend", Language.NODE));
    }

    @Test
    void theTopOfTheRepoWins() {
        assertThat(Part.find(List.of("pom.xml", "frontend/package.json"))).containsExactly(new Part("", Language.JAVA));
    }

    @Test
    void skipsFoldersThatAreNotAppsOrHaveOddNames() {
        assertThat(Part.find(List.of("docs/package.json", "Examples/pom.xml", ".github/package.json", "-x/package.json",
                "a b/package.json", "deep/er/package.json", "README.md"))).isEmpty();
    }

    @Test
    void takesAtMostThree() {
        assertThat(Part.find(List.of("a/pom.xml", "b/pom.xml", "c/pom.xml", "d/pom.xml"))).hasSize(Part.MAX_PARTS);
    }
}
