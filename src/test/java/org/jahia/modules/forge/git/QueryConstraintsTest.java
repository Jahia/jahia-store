package org.jahia.modules.forge.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import javax.jcr.Value;
import javax.jcr.query.qom.And;
import javax.jcr.query.qom.Comparison;
import javax.jcr.query.qom.Constraint;
import javax.jcr.query.qom.DescendantNode;
import javax.jcr.query.qom.DynamicOperand;
import javax.jcr.query.qom.Literal;
import javax.jcr.query.qom.LowerCase;
import javax.jcr.query.qom.NodeLocalName;
import javax.jcr.query.qom.Not;
import javax.jcr.query.qom.Or;
import javax.jcr.query.qom.PropertyValue;
import javax.jcr.query.qom.QueryObjectModelConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The constraints the storefront sends, built as the query object model of JCR gives them. */
class QueryConstraintsTest {

    private static final String EQ = QueryObjectModelConstants.JCR_OPERATOR_EQUAL_TO;
    private static final String LIKE = QueryObjectModelConstants.JCR_OPERATOR_LIKE;

    private static final Map<String, String[]> PROPERTIES = new HashMap<>();

    static {
        PROPERTIES.put("published", new String[]{"true"});
        PROPERTIES.put("jcr:title", new String[]{"Sample Module", "Module exemple"});
        PROPERTIES.put("j:defaultCategory", new String[]{"uuid-a", "uuid-b"});
    }

    private static final QueryConstraints NODE = new QueryConstraints("sample-module", PROPERTIES::get);

    /** An object of the query object model that answers each getter with the value named after it. */
    @SuppressWarnings("unchecked")
    private static <T> T qom(Class<T> type, Object... namedValues) {
        if (namedValues.length % 2 != 0) {
            throw new IllegalArgumentException("A name without its value: " + namedValues[namedValues.length - 1]);
        }
        Map<String, Object> answers = new HashMap<>();
        for (int i = 0; i < namedValues.length; i += 2) {
            answers.put((String) namedValues[i], namedValues[i + 1]);
        }
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> answers.get(method.getName()));
    }

    private static Literal literal(String text) {
        return qom(Literal.class, "getLiteralValue", qom(Value.class, "getString", text));
    }

    private static PropertyValue property(String name) {
        return qom(PropertyValue.class, "getPropertyName", name);
    }

    private static Constraint compare(DynamicOperand operand, String operator, String text) {
        return qom(Comparison.class, "getOperand1", operand, "getOperator", operator, "getOperand2", literal(text));
    }

    private static Constraint and(Constraint a, Constraint b) {
        return qom(And.class, "getConstraint1", a, "getConstraint2", b);
    }

    private static Constraint or(Constraint a, Constraint b) {
        return qom(Or.class, "getConstraint1", a, "getConstraint2", b);
    }

    @Test
    @DisplayName("an equality holds when one value of the property is the literal")
    void equality() throws Exception {
        assertThat(NODE.matches(compare(property("published"), EQ, "true"))).isTrue();
        assertThat(NODE.matches(compare(property("published"), EQ, "false"))).isFalse();
        assertThat(NODE.matches(compare(property("j:defaultCategory"), EQ, "uuid-b"))).isTrue();
        assertThat(NODE.matches(compare(property("j:defaultCategory"), EQ, "uuid-c"))).isFalse();
        assertThat(NODE.matches(compare(property("absent"), EQ, "x"))).isFalse();
    }

    @Test
    @DisplayName("the category filter of the storefront, an OR of equalities under an AND, selects by category")
    void categoryFilter() throws Exception {
        Constraint published = compare(property("published"), EQ, "true");
        Constraint path = qom(DescendantNode.class, "getAncestorPath", "/sites/store/contents/modules-repository");

        assertThat(NODE.matches(and(and(path, published),
                or(compare(property("j:defaultCategory"), EQ, "uuid-x"), compare(property("j:defaultCategory"), EQ, "uuid-a"))))).isTrue();
        assertThat(NODE.matches(and(and(path, published),
                or(compare(property("j:defaultCategory"), EQ, "uuid-x"), compare(property("j:defaultCategory"), EQ, "uuid-y"))))).isFalse();
    }

    @Test
    @DisplayName("the text search of the storefront, LIKE on the lowercase title or name, finds a substring")
    void textSearch() throws Exception {
        DynamicOperand title = qom(LowerCase.class, "getOperand", property("jcr:title"));
        DynamicOperand name = qom(LowerCase.class, "getOperand", qom(NodeLocalName.class));

        assertThat(NODE.matches(compare(title, LIKE, "%exemple%"))).isTrue();
        assertThat(NODE.matches(compare(title, LIKE, "%sample-m%"))).isFalse();
        assertThat(NODE.matches(or(compare(title, LIKE, "%sample-m%"), compare(name, LIKE, "%sample-m%")))).isTrue();
        assertThat(NODE.matches(compare(title, LIKE, "sample"))).as("without a wildcard, LIKE is the whole value").isFalse();
        assertThat(NODE.matches(compare(title, LIKE, "sample_module"))).isTrue();
        assertThat(NODE.matches(compare(title, LIKE, "%.*%"))).as("a regular expression character is a plain character").isFalse();
    }

    @Test
    @DisplayName("NOT inverts, and no constraint at all matches")
    void notAndNone() throws Exception {
        assertThat(NODE.matches(qom(Not.class, "getConstraint", compare(property("published"), EQ, "false")))).isTrue();
        assertThat(NODE.matches(null)).isTrue();
    }
}
