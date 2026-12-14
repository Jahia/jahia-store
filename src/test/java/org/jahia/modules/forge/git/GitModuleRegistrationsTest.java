package org.jahia.modules.forge.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class GitModuleRegistrationsTest {

    @Test
    void aGitUrlNamesItsRepositoryInOneWay() {
        assertThat(GitModuleRegistrations.validateGitUrl(" https://github.com/Acme/repo.git ")).isEqualTo("https://github.com/Acme/repo.git");
        for (String url : new String[]{"https://github.com/Acme/../Evil/repo.git", "https://github.com/Acme/./repo.git",
                "https://github.com/Acme/%2e%2e/Evil/repo.git", "https://github.com/Acme%2FEvil/repo.git",
                "https://user@github.com/Acme/repo.git", "https://github.com/Acme//repo.git"}) {
            assertThatThrownBy(() -> GitModuleRegistrations.validateGitUrl(url)).as(url).isInstanceOf(StoreManifestException.class);
        }
    }

    @Test
    void aGitUrlIsAnAbsoluteHttpUrl() {
        assertThatThrownBy(() -> GitModuleRegistrations.validateGitUrl("ssh://github.com/Acme/repo.git")).isInstanceOf(StoreManifestException.class);
        assertThatThrownBy(() -> GitModuleRegistrations.validateGitUrl("/Acme/repo.git")).isInstanceOf(StoreManifestException.class);
    }
}
