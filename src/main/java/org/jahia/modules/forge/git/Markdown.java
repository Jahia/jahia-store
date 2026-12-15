package org.jahia.modules.forge.git;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.lang.StringUtils;
import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.heading.anchor.HeadingAnchorExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.NodeRenderer;
import org.commonmark.renderer.html.AttributeProvider;
import org.commonmark.renderer.html.HtmlNodeRendererContext;
import org.commonmark.renderer.html.HtmlRenderer;

/**
 * Renders the Markdown of a repository to the HTML that a richtext property holds, as GitHub
 * shows a README: tables, a heading a link of the page can target, and alerts. Raw HTML in the
 * Markdown is escaped: the text comes from a contributor and the storefront renders it. Two
 * inline tags that carry no script are kept, a line break and a named anchor. A relative image
 * or link names a file of the repository, which the store serves beside the node under its
 * base name.
 */
final class Markdown {

    /** What starts each id of the HTML, so that an id of a repository never is an id of the page that shows it. */
    static final String ID_PREFIX = "doc-";

    /** A bare URL in the text, such as the compare link of a GitHub release, is a link. */
    private static final List<Extension> EXTENSIONS = Collections.unmodifiableList(Arrays.asList(
            AutolinkExtension.create(), TablesExtension.create(), HeadingAnchorExtension.builder().idPrefix(Markdown.ID_PREFIX).build()));
    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();
    /** The first line of a GitHub alert, such as {@code > [!NOTE]}: the quote keeps its kind as a title. */
    private static final Pattern ALERT = Pattern.compile("(?m)^([ \\t]*>[ \\t]*)\\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)][ \\t]*$");
    private static final Pattern LINE_BREAK = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern NAMED_ANCHOR = Pattern.compile("(?i)<a\\s+(?:name|id)=\"([A-Za-z][\\w:.-]*)\"\\s*>");

    private Markdown() {
    }

    /**
     * @param baseUrl the URL under which the files are served, with its trailing slash, which a
     *                relative image or link is resolved against by its base name; or null to
     *                leave relative links as they are
     */
    static String toHtml(String markdown, String baseUrl) {
        if (markdown == null || markdown.trim().isEmpty()) {
            return "";
        }
        Node document = PARSER.parse(alertsAsTitles(markdown));
        return HtmlRenderer.builder().extensions(EXTENSIONS).escapeHtml(true).sanitizeUrls(true).nodeRendererFactory(SafeInlineHtml::new)
                .attributeProviderFactory(context -> new Links(baseUrl)).build().render(document).trim();
    }

    /** {@code > [!NOTE]} becomes the bold title of its quote, on a line of its own. */
    private static String alertsAsTitles(String markdown) {
        Matcher alert = ALERT.matcher(markdown);
        StringBuffer text = new StringBuffer();
        while (alert.find()) {
            String kind = alert.group(2);
            alert.appendReplacement(text, Matcher.quoteReplacement(alert.group(1) + "**" + kind.charAt(0) + kind.substring(1).toLowerCase() + "**\\"));
        }
        alert.appendTail(text);
        return text.toString();
    }

    /** The relative images and links of the Markdown, as written, in the order of the text, without duplicates. */
    static List<String> relativeReferences(String markdown) {
        List<String> references = new ArrayList<>();
        if (markdown == null || markdown.trim().isEmpty()) {
            return references;
        }
        PARSER.parse(markdown).accept(new AbstractVisitor() {
            @Override
            public void visit(Image image) {
                add(image.getDestination());
                super.visit(image);
            }

            @Override
            public void visit(Link link) {
                add(link.getDestination());
                super.visit(link);
            }

            private void add(String destination) {
                if (destination != null && isRelative(destination) && !references.contains(destination)) {
                    references.add(destination);
                }
            }
        });
        return references;
    }

    /** A path of the repository: not absolute, not an anchor, not a URL with a scheme, not climbing out. */
    static boolean isRelative(String url) {
        return !url.isEmpty() && !url.startsWith("/") && !url.startsWith("#") && !url.contains(":")
                && !url.startsWith("..") && !url.contains("/../");
    }

    /** The base name of a relative reference, which is the name the store serves the file under. */
    static String baseName(String reference) {
        return StringUtils.substringAfterLast("/" + StringUtils.removeEnd(reference, "/"), "/");
    }

    /** Writes a line break and the two tags of a named anchor as HTML, and every other inline tag as text. */
    private static final class SafeInlineHtml implements NodeRenderer {
        private final HtmlNodeRendererContext context;

        private SafeInlineHtml(HtmlNodeRendererContext context) {
            this.context = context;
        }

        @Override
        public Set<Class<? extends Node>> getNodeTypes() {
            return Collections.singleton(HtmlInline.class);
        }

        @Override
        public void render(Node node) {
            String tag = ((HtmlInline) node).getLiteral();
            Matcher anchor = NAMED_ANCHOR.matcher(tag);
            if (LINE_BREAK.matcher(tag).matches()) {
                context.getWriter().raw("<br />");
            } else if (anchor.matches()) {
                context.getWriter().raw("<a id=\"" + ID_PREFIX + anchor.group(1) + "\">");
            } else if ("</a>".equalsIgnoreCase(tag) && closesAnAnchor(node)) {
                context.getWriter().raw("</a>");
            } else {
                context.getWriter().text(tag);
            }
        }

        /** True when the tag before this one, with nothing between them, opened a named anchor. */
        private static boolean closesAnAnchor(Node node) {
            Node previous = node.getPrevious();
            return previous instanceof HtmlInline && NAMED_ANCHOR.matcher(((HtmlInline) previous).getLiteral()).matches();
        }
    }

    /** Points a relative {@code href} or {@code src} at the served file, and a link of the page at the id of its target. An absolute link stays. */
    private static final class Links implements AttributeProvider {
        private final String baseUrl;

        private Links(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        @Override
        public void setAttributes(Node node, String tagName, Map<String, String> attributes) {
            String attribute = node instanceof Image ? "src" : node instanceof Link ? "href" : null;
            if (attribute == null) {
                return;
            }
            String value = attributes.get(attribute);
            if (value != null && value.startsWith("#") && value.length() > 1 && node instanceof Link) {
                attributes.put(attribute, "#" + ID_PREFIX + value.substring(1));
            } else if (value != null && baseUrl != null && isRelative(value)) {
                attributes.put(attribute, baseUrl + baseName(value));
            }
        }
    }
}
