/*
 * ==========================================================================================
 * =                            JAHIA'S ENTERPRISE DISTRIBUTION                             =
 * ==========================================================================================
 *
 *                                  http://www.jahia.com
 *
 * JAHIA'S ENTERPRISE DISTRIBUTIONS LICENSING - IMPORTANT INFORMATION
 * ==========================================================================================
 *
 *     Copyright (C) 2002-2026 Jahia Solutions Group. All rights reserved.
 *
 *     This file is part of a Jahia's Enterprise Distribution.
 *
 *     Jahia's Enterprise Distributions must be used in accordance with the terms
 *     contained in the Jahia Solutions Group Terms & Conditions as well as
 *     the Jahia Sustainable Enterprise License (JSEL).
 *
 *     For questions regarding licensing, production usage...
 *     please contact our team at sales@jahia.com or go to http://www.jahia.com/license.
 *
 * ==========================================================================================
 */
package org.jahia.modules.forge.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StoreManifestParserTest {

    private static final String VALID = "{\n"
            + "  \"name\": \"my-module\",\n"
            + "  \"groupId\": \"org.example.modules\",\n"
            + "  \"title\": \"My Module\",\n"
            + "  \"description\": \"store/description.md\",\n"
            + "  \"license\": \"Apache-2.0\",\n"
            + "  \"icon\": \"docs/icon.png\",\n"
            + "  \"screenshots\": [\"docs/shot-1.png\", \"./docs/shot-2.png\"],\n"
            + "  \"video\": \"https://www.youtube.com/watch?v=dQw4w9WgXcQ\",\n"
            + "  \"author\": \"Example Inc.\",\n"
            + "  \"authorUrl\": \"https://example.com\",\n"
            + "  \"categories\": [\"Administration\"],\n"
            + "  \"tags\": [\"monitoring\", \"health\"],\n"
            + "  \"requiredVersion\": \"8.2.0.0\",\n"
            + "  \"dependencies\": [\"default\", \"search\"],\n"
            + "  \"versions\": [\n"
            + "    {\n"
            + "      \"version\": \"1.2.0\",\n"
            + "      \"artifact\": \"https://example.com/releases/{version}/my-module-{version}.jar\",\n"
            + "      \"sha256\": \"E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855\",\n"
            + "      \"date\": \"2026-03-04\",\n"
            + "      \"tag\": \"v1.2.0\",\n"
            + "      \"changelog\": \"https://example.com/changes/1.2.0\",\n"
            + "      \"requiredVersion\": \"8.2.1.0\",\n"
            + "      \"dependencies\": [\"default\"],\n"
            + "      \"notes\": \"store/1.2.0/notes.md\"\n"
            + "    },\n"
            + "    {\"version\": \"1.1.0\", \"artifact\": \"https://example.com/releases/1.1.0/my-module-1.1.0.jar\", \"disabled\": true}\n"
            + "  ],\n"
            + "  \"tabs\": [\n"
            + "    {\"title\": \"Installation\", \"file\": \"store/installation.md\", \"translations\": {\"fr\": {\"title\": \"Mise en place\"}}},\n"
            + "    {\"title\": \"License\", \"file\": \"store/license.md\"}\n"
            + "  ],\n"
            + "  \"translations\": {\n"
            + "    \"fr\": {\"title\": \"Mon module\", \"description\": \"store/description.fr.md\"}\n"
            + "  }\n"
            + "}\n";

    @Test
    @DisplayName("parses the fields of the module")
    void parsesFields() {
        StoreManifest manifest = StoreManifestParser.parse(VALID);

        assertThat(manifest.getName()).isEqualTo("my-module");
        assertThat(manifest.getGroupId()).isEqualTo("org.example.modules");
        assertThat(manifest.getTitle()).isEqualTo("My Module");
        assertThat(manifest.getDescriptionFile()).isEqualTo("store/description.md");
        assertThat(manifest.getLicense()).isEqualTo("Apache-2.0");
        assertThat(manifest.getIcon()).isEqualTo("docs/icon.png");
        assertThat(manifest.getScreenshots()).containsExactly("docs/shot-1.png", "docs/shot-2.png");
        assertThat(manifest.getAuthor()).isEqualTo("Example Inc.");
        assertThat(manifest.getAuthorUrl()).isEqualTo("https://example.com");
        assertThat(manifest.getCategories()).containsExactly("Administration");
        assertThat(manifest.getTags()).containsExactly("monitoring", "health");
        assertThat(manifest.getRequiredVersion()).isEqualTo("8.2.0.0");
        assertThat(manifest.getDependencies()).containsExactly("default", "search");
    }

    @Test
    @DisplayName("parses a version: the placeholder of the artefact URL, the checksum in lowercase, the date and the notes file")
    void parsesVersions() {
        StoreManifest manifest = StoreManifestParser.parse(VALID);

        assertThat(manifest.getVersions()).extracting(StoreManifest.Version::getNumber).containsExactly("1.2.0", "1.1.0");
        StoreManifest.Version version = manifest.getVersions().get(0);
        assertThat(version.getArtifactUrl()).isEqualTo("https://example.com/releases/1.2.0/my-module-1.2.0.jar");
        assertThat(version.getSha256()).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(version.getDate()).isEqualTo(Instant.parse("2026-03-04T00:00:00Z"));
        assertThat(version.isDisabled()).isFalse();
        assertThat(version.getTag()).isEqualTo("v1.2.0");
        assertThat(version.getTagUrl()).isNull();
        assertThat(version.getChangelogUrl()).isEqualTo("https://example.com/changes/1.2.0");
        assertThat(version.getRequiredVersion()).isEqualTo("8.2.1.0");
        assertThat(version.getDependencies()).containsExactly("default");
        assertThat(version.getNotesFile()).isEqualTo("store/1.2.0/notes.md");
        StoreManifest.Version old = manifest.getVersions().get(1);
        assertThat(old.isDisabled()).isTrue();
        assertThat(old.getDate()).isNull();
        assertThat(old.getSha256()).isNull();
        assertThat(old.getNotesFile()).isNull();
    }

    @Test
    @DisplayName("a module without versions has no version")
    void noVersions() {
        assertThat(StoreManifestParser.parse("{\"name\": \"m\", \"groupId\": \"g\", \"title\": \"M\"}").getVersions()).isEmpty();
    }

    @Test
    @DisplayName("a version without a number or an artefact, listed twice, or whose number is not a Maven version is refused")
    void versionRules() {
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"version\": \"1.1.0\"", "\"version\": \"1.2.0\"")))
                .isInstanceOf(StoreManifestException.class).hasMessageContaining("twice");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"version\": \"1.1.0\"", "\"version\": \"the latest\"")))
                .hasMessageContaining("Maven version");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"version\": \"1.1.0\", ", "")))
                .hasMessageContaining("version 2").hasMessageContaining("'version'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace(", \"disabled\": true", "").replace(
                "\"artifact\": \"https://example.com/releases/1.1.0/my-module-1.1.0.jar\"", "\"date\": \"2026-01-01\"")))
                .hasMessageContaining("version 1.1.0").hasMessageContaining("'artifact'");
    }

    @Test
    @DisplayName("the artefact must be an absolute http or https URL, the checksum 64 hexadecimal digits and the date YYYY-MM-DD")
    void versionValues() {
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("https://example.com/releases/{version}", "ftp://example.com/{version}")))
                .hasMessageContaining("version 1.2.0").hasMessageContaining("'artifact'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("https://example.com/releases/{version}/", "releases/")))
                .hasMessageContaining("'artifact'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("E3B0C442", "nothex42")))
                .hasMessageContaining("'sha256'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("2026-03-04", "March 4")))
                .hasMessageContaining("'date'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("https://example.com/changes/1.2.0", "changes.md")))
                .hasMessageContaining("'changelog'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"disabled\": true", "\"disabled\": \"maybe\"")))
                .hasMessageContaining("'disabled'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("store/1.2.0/notes.md", "store/1.2.0/notes.txt")))
                .hasMessageContaining("Markdown file");
    }

    @Test
    @DisplayName("a tab has a title and a Markdown file, and a title names one tab")
    void tabs() {
        StoreManifest manifest = StoreManifestParser.parse(VALID);

        assertThat(manifest.getTabs()).extracting(StoreManifest.Tab::getTitle).containsExactly("Installation", "License");
        assertThat(manifest.getTabs()).extracting(StoreManifest.Tab::getFile).containsExactly("store/installation.md", "store/license.md");
        assertThat(manifest.getTabs().get(0).getTranslatedTitles()).containsEntry("fr", "Mise en place");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("store/license.md", "store/license.txt")))
                .hasMessageContaining("tab License").hasMessageContaining("Markdown file");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"title\": \"License\"", "\"title\": \"installation\"")))
                .hasMessageContaining("twice");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace(", \"file\": \"store/license.md\"", "")))
                .hasMessageContaining("tab License").hasMessageContaining("'file'");
    }

    @Test
    @DisplayName("a translation gives the title, the description file and the license of a language")
    void translations() {
        StoreManifest manifest = StoreManifestParser.parse(VALID);

        assertThat(manifest.getTranslations()).containsOnlyKeys("fr");
        assertThat(manifest.getTranslations().get("fr").getTitle()).isEqualTo("Mon module");
        assertThat(manifest.getTranslations().get("fr").getDescriptionFile()).isEqualTo("store/description.fr.md");
        assertThat(manifest.getTranslations().get("fr").getLicense()).isNull();
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"fr\": {\"title\": \"Mon module\"", "\"French\": {\"title\": \"Mon module\"")))
                .hasMessageContaining("'translations'").hasMessageContaining("French");
    }

    @Test
    @DisplayName("the video is the page of a YouTube or Vimeo video")
    void video() {
        assertThat(StoreManifestParser.parse(VALID).getVideo().getProvider()).isEqualTo("youtube");
        assertThat(StoreManifestParser.parse(VALID).getVideo().getIdentifier()).isEqualTo("dQw4w9WgXcQ");
        StoreManifest shortLink = StoreManifestParser.parse(VALID.replace("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ?t=3"));
        assertThat(shortLink.getVideo().getIdentifier()).isEqualTo("dQw4w9WgXcQ");
        StoreManifest vimeo = StoreManifestParser.parse(VALID.replace("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://vimeo.com/76979871"));
        assertThat(vimeo.getVideo().getProvider()).isEqualTo("vimeo");
        assertThat(vimeo.getVideo().getIdentifier()).isEqualTo("76979871");
        assertThat(StoreManifestParser.parse(VALID.replace("  \"video\": \"https://www.youtube.com/watch?v=dQw4w9WgXcQ\",\n", "")).getVideo()).isNull();
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://example.com/video.mp4")))
                .hasMessageContaining("'video'");
    }

    @Test
    @DisplayName("a missing mandatory field is refused and named")
    void mandatoryFieldNamed() {
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("  \"title\": \"My Module\",\n", "")))
                .isInstanceOf(StoreManifestException.class).hasMessageContaining("'title'");
    }

    @Test
    @DisplayName("a field the contract does not name is refused and named")
    void unknownFieldNamed() {
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"license\":", "\"licence\":")))
                .hasMessageContaining("'licence'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"artifact\": \"https://example.com/releases/1.1.0", "\"artefact\": \"https://example.com/releases/1.1.0")))
                .hasMessageContaining("'artefact'");
    }

    @Test
    @DisplayName("a value of the wrong type is refused: a version such as 8.2 is a text")
    void typesChecked() {
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"requiredVersion\": \"8.2.0.0\"", "\"requiredVersion\": 8.2")))
                .hasMessageContaining("'requiredVersion'").hasMessageContaining("quotes");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("[\"default\", \"search\"]", "\"default, search\"")))
                .hasMessageContaining("'dependencies'").hasMessageContaining("array");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("[\"monitoring\", \"health\"]", "[\"monitoring\", 3]")))
                .hasMessageContaining("'tags'");
    }

    @Test
    @DisplayName("a name that is not a Maven coordinate is refused")
    void nameMustBeCoordinate() {
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("\"name\": \"my-module\"", "\"name\": \"../etc\"")))
                .hasMessageContaining("'name'");
    }

    @Test
    @DisplayName("a path that leaves the repository, or that is a URL, is refused")
    void filesStayInRepository() {
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("docs/icon.png", "../secret.png"))).hasMessageContaining("'icon'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("./docs/shot-2.png", "/etc/passwd"))).hasMessageContaining("'screenshots'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("store/description.md", "https://example.com/description.md")))
                .hasMessageContaining("'description'");
        assertThatThrownBy(() -> StoreManifestParser.parse(VALID.replace("store/1.2.0/notes.md", "../1.2.0/notes.md")))
                .hasMessageContaining("version 1.2.0").hasMessageContaining("'notes'");
    }

    @Test
    @DisplayName("a file that is not a JSON object is refused")
    void jsonRequired() {
        assertThatThrownBy(() -> StoreManifestParser.parse("# Just a README\n"))
                .isInstanceOf(StoreManifestException.class).hasMessageContaining("JSON object");
        assertThatThrownBy(() -> StoreManifestParser.parse("{\"name\": \"x\",")).hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> StoreManifestParser.parse("")).hasMessageContaining("empty");
    }
}
