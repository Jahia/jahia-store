package org.jahia.modules.forge.git;

import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;
import javax.jcr.RepositoryException;
import javax.jcr.query.qom.And;
import javax.jcr.query.qom.Comparison;
import javax.jcr.query.qom.Constraint;
import javax.jcr.query.qom.DynamicOperand;
import javax.jcr.query.qom.FullTextSearch;
import javax.jcr.query.qom.Literal;
import javax.jcr.query.qom.LowerCase;
import javax.jcr.query.qom.NodeLocalName;
import javax.jcr.query.qom.NodeName;
import javax.jcr.query.qom.Not;
import javax.jcr.query.qom.Or;
import javax.jcr.query.qom.PropertyExistence;
import javax.jcr.query.qom.PropertyValue;
import javax.jcr.query.qom.QueryObjectModelConstants;
import javax.jcr.query.qom.StaticOperand;
import javax.jcr.query.qom.UpperCase;

/**
 * Tells whether a node of a git-backed module satisfies the constraint of a JCR-SQL2 query: the
 * comparisons and the text searches the storefront sends, joined by AND, OR and NOT. A constraint
 * on the path is always satisfied, because the data source scopes the query by path itself, and
 * so is a constraint this class does not know.
 */
final class QueryConstraints {

    private final String localName;
    private final Function<String, String[]> properties;

    /**
     * @param localName  the name of the node
     * @param properties the values of a property of the node by its name, or null when the node lacks it
     */
    QueryConstraints(String localName, Function<String, String[]> properties) {
        this.localName = localName;
        this.properties = properties;
    }

    boolean matches(Constraint constraint) throws RepositoryException {
        if (constraint == null) {
            return true;
        }
        if (constraint instanceof And) {
            return matches(((And) constraint).getConstraint1()) && matches(((And) constraint).getConstraint2());
        }
        if (constraint instanceof Or) {
            return matches(((Or) constraint).getConstraint1()) || matches(((Or) constraint).getConstraint2());
        }
        if (constraint instanceof Not) {
            return !matches(((Not) constraint).getConstraint());
        }
        if (constraint instanceof PropertyExistence) {
            return properties.apply(((PropertyExistence) constraint).getPropertyName()) != null;
        }
        if (constraint instanceof Comparison) {
            return compare((Comparison) constraint);
        }
        if (constraint instanceof FullTextSearch) {
            return searchText((FullTextSearch) constraint);
        }
        return true;
    }

    private boolean compare(Comparison comparison) throws RepositoryException {
        String expected = literal(comparison.getOperand2());
        String[] actual = values(comparison.getOperand1());
        if (expected == null || actual == null) {
            // An operand this class does not know never excludes a node.
            return true;
        }
        String operator = comparison.getOperator();
        if (QueryObjectModelConstants.JCR_OPERATOR_NOT_EQUAL_TO.equals(operator)) {
            for (String value : actual) {
                if (value.equals(expected)) {
                    return false;
                }
            }
            return true;
        }
        Pattern like = QueryObjectModelConstants.JCR_OPERATOR_LIKE.equals(operator) ? likePattern(expected) : null;
        if (like == null && !QueryObjectModelConstants.JCR_OPERATOR_EQUAL_TO.equals(operator)) {
            return true;
        }
        // A multi-valued property satisfies a comparison when one of its values does.
        for (String value : actual) {
            if (like == null ? value.equals(expected) : like.matcher(value).matches()) {
                return true;
            }
        }
        return false;
    }

    /** The values of a dynamic operand for the node, empty when the node lacks the property, null when the operand is not known. */
    private String[] values(DynamicOperand operand) {
        if (operand instanceof PropertyValue) {
            String[] found = properties.apply(((PropertyValue) operand).getPropertyName());
            return found == null ? new String[0] : found;
        }
        if (operand instanceof NodeLocalName || operand instanceof NodeName) {
            return new String[]{localName};
        }
        boolean lower = operand instanceof LowerCase;
        if (lower || operand instanceof UpperCase) {
            String[] inner = values(lower ? ((LowerCase) operand).getOperand() : ((UpperCase) operand).getOperand());
            if (inner == null) {
                return null;
            }
            String[] cased = new String[inner.length];
            for (int i = 0; i < inner.length; i++) {
                cased[i] = lower ? inner[i].toLowerCase(Locale.ROOT) : inner[i].toUpperCase(Locale.ROOT);
            }
            return cased;
        }
        return null;
    }

    private static String literal(StaticOperand operand) throws RepositoryException {
        return operand instanceof Literal ? ((Literal) operand).getLiteralValue().getString() : null;
    }

    /** A LIKE pattern as a regular expression: {@code %} is any text, {@code _} any character, a backslash escapes. */
    private static Pattern likePattern(String like) {
        StringBuilder regex = new StringBuilder();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < like.length(); i++) {
            char c = like.charAt(i);
            if (c == '\\' && i + 1 < like.length()) {
                text.append(like.charAt(++i));
            } else if (c == '%' || c == '_') {
                regex.append(Pattern.quote(text.toString())).append(c == '%' ? ".*" : ".");
                text.setLength(0);
            } else {
                text.append(c);
            }
        }
        return Pattern.compile(regex.append(Pattern.quote(text.toString())).toString(), Pattern.DOTALL);
    }

    /** A text search: every word of the expression is in the property, or in the name of the node. */
    private boolean searchText(FullTextSearch search) throws RepositoryException {
        String expression = literal(search.getFullTextSearchExpression());
        if (expression == null) {
            return true;
        }
        StringBuilder text = new StringBuilder(localName);
        String property = search.getPropertyName();
        for (String name : property == null ? new String[]{"jcr:title", "description"} : new String[]{property}) {
            String[] found = properties.apply(name);
            if (found != null) {
                for (String value : found) {
                    text.append(' ').append(value);
                }
            }
        }
        String haystack = text.toString().toLowerCase(Locale.ROOT);
        for (String word : expression.toLowerCase(Locale.ROOT).split("[\\s\"*]+")) {
            if (!word.isEmpty() && !haystack.contains(word)) {
                return false;
            }
        }
        return true;
    }
}
