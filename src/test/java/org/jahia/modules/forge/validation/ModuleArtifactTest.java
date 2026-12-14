package org.jahia.modules.forge.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ModuleArtifactTest {

    private static ModuleArtifact artifact(String url) {
        return new ModuleArtifact("store", "sample", "1.0.0", "org.example", url, null);
    }

    @Test
    void anArchiveOnAnotherHostIsExternalWhateverTheCaseOfItsScheme() {
        assertThat(artifact("https://example.org/m-1.0.jar").isExternal()).isTrue();
        assertThat(artifact("HTTPS://example.org/m-1.0.jar").isExternal()).isTrue();
        assertThat(artifact("Http://example.org/m-1.0.jar").isExternal()).isTrue();
    }

    @Test
    void anArchiveTheStoreHoldsIsNotExternal() {
        assertThat(artifact(null).isExternal()).isFalse();
        assertThat(artifact("/sites/store/files/m-1.0.jar").isExternal()).isFalse();
        assertThat(artifact("httpsx://example.org/m.jar").isExternal()).isFalse();
    }
}
