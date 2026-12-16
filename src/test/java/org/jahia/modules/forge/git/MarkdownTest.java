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

    @Test
    void aTableIsATable() {
        String html = Markdown.toHtml("| Name | Value |\n|------|:-----:|\n| -l | a <br/> b |\n", null);

        assertThat(html).contains("<table>", "<th>Name</th>", "a <br /> b").doesNotContain("|");
    }

    @Test
    void aLinkOfThePageFindsItsHeadingAndItsNamedAnchor() {
        String html = Markdown.toHtml("[FAQ](#faq) and [UI](#how-to-use-ui)\n\n## FAQ\n\n### <a name=\"how-to-use-ui\"></a>UI\n", null);

        assertThat(html).contains("href=\"#doc-faq\"", "href=\"#doc-how-to-use-ui\"", "<h2 id=\"doc-faq\">FAQ</h2>",
                "<a id=\"doc-how-to-use-ui\"></a>UI");
    }

    @Test
    void anAlertOfGitHubIsAQuoteWithItsKindAsTitle() {
        String html = Markdown.toHtml("> [!CAUTION]\n> Back up first.\n", null);

        assertThat(html).contains("<blockquote>", "<strong>Caution</strong>", "Back up first.").doesNotContain("[!");
    }

    @Test
    void everyOtherTagStaysText() {
        String html = Markdown.toHtml("a <script>alert(1)</script> b <a href=\"javascript:alert(1)\">x</a> "
                + "<a name=\"x\" onclick=\"alert(1)\">y</a> <img src=x onerror=alert(1)>\n\n<div onclick=\"alert(1)\">block</div>\n", null);

        assertThat(html).doesNotContain("<script", "<a href", "<a name", "<a id", "<img", "<div", "</a>");
    }
}
