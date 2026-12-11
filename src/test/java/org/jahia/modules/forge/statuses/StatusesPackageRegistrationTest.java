package org.jahia.modules.forge.statuses;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The pom's {@code <_dsannotations>} is an allow-list: without {@code statuses.*},
 * {@link ForgeStatusChoiceListInitializer} never registers, and the status field offers no choice.
 */
class StatusesPackageRegistrationTest {

    @Test
    @DisplayName("_dsannotations scans the statuses package so the status choices register")
    void dsAnnotationsIncludeStatusesPackage() throws Exception {
        String pom = new String(Files.readAllBytes(Paths.get("pom.xml")), StandardCharsets.UTF_8);
        int start = pom.indexOf("<_dsannotations>");
        int end = pom.indexOf("</_dsannotations>");

        assertThat(start).isGreaterThan(-1);
        assertThat(pom.substring(start, end)).contains("org.jahia.modules.forge.statuses.*");
    }
}
