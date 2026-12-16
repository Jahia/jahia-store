package org.jahia.modules.forge.company;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;

class CompanyTest {

    private static final Company COMPANY = new Company("jahia", "Jahia", Arrays.asList("org.jahia.modules", "org.jahia.community"),
            Collections.singletonList("jahia-developers"), Arrays.asList("https://github.com/Jahia", "https://git.example.org/team/"));

    @Test
    void allowsItsGroupIdsAndTheOnesUnderThem() {
        assertTrue(COMPANY.allowsGroupId("org.jahia.modules"));
        assertTrue(COMPANY.allowsGroupId("org.jahia.modules.forge"));
        assertFalse(COMPANY.allowsGroupId("org.jahia.modulesother"));
        assertFalse(COMPANY.allowsGroupId("org.jahia"));
        assertFalse(COMPANY.allowsGroupId(null));
    }

    @Test
    void allowsTheGitUrlsUnderItsPrefixes() {
        assertTrue(COMPANY.allowsGitUrl("https://github.com/Jahia/jahia-store.git"));
        assertTrue(COMPANY.allowsGitUrl("https://github.com/jahia/jahia-store"));
        assertTrue(COMPANY.allowsGitUrl("https://git.example.org/team/module"));
        assertFalse(COMPANY.allowsGitUrl("https://github.com/JahiaOther/module"));
        assertFalse(COMPANY.allowsGitUrl("https://github.com.evil.example/Jahia/module"));
        assertFalse(COMPANY.allowsGitUrl("http://github.com/Jahia/module"));
        assertFalse(COMPANY.allowsGitUrl(null));
    }

    @Test
    void aPrefixIsAnHttpUrlWithAHost() {
        assertEquals("https://github.com/Jahia", Companies.validPrefix("https://github.com/Jahia"));
        assertThrows(IllegalArgumentException.class, () -> Companies.validPrefix("github.com/Jahia"));
        assertThrows(IllegalArgumentException.class, () -> Companies.validPrefix("file:///tmp/repo"));
        assertThrows(IllegalArgumentException.class, () -> Companies.validPrefix("https://github.com/Jahia?x=1"));
        assertThrows(IllegalArgumentException.class, () -> Companies.validPrefix("https://user@github.com/Jahia"));
    }
}
