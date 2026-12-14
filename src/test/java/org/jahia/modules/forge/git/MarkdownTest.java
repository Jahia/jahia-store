package org.jahia.modules.forge.git;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MarkdownTest {

    @Test
    void aLinkToAScriptLosesItsDestination() {
        for (String base : new String[]{null, "/files/live/sites/store/x/"}) {
            String html = Markdown.toHtml("[Docs](javascript:alert(1)) and [site](https://example.org)", base);
            assertThat(html).doesNotContain("javascript:").contains("href=\"https://example.org\"");
        }
    }
}
