package org.chaosforge.repair;

import org.chaosforge.repair.decision.Dsl;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DecisionDslTest {

    @Test
    void nestedParenthesesAndOperatorPrecedence() {
        Dsl.Eval eval = Dsl.evaluate("(tier == 'critical' OR tier == 'monitoring') AND wait_minutes >= 40",
                Map.of("tier", "critical", "wait_minutes", 40));
        assertEquals(Dsl.Outcome.TRUE, eval.outcome());
        assertTrue(eval.detail().contains("wait_minutes"));
    }

    @Test
    void boundaryAndContainsOperators() {
        assertEquals(Dsl.Outcome.TRUE,
                Dsl.evaluate("code in ['A','B'] AND text contains '黑屏'", Map.of("code", "B", "text", "屏幕黑屏无显示")).outcome());
        assertEquals(Dsl.Outcome.TRUE, Dsl.evaluate("warranty_expired == false", Map.of("warranty_expired", false)).outcome());
        assertEquals(Dsl.Outcome.FALSE, Dsl.evaluate("wait_minutes > 40", Map.of("wait_minutes", 40)).outcome());
        assertEquals(Dsl.Outcome.TRUE, Dsl.evaluate("wait_minutes >= 40", Map.of("wait_minutes", 40)).outcome());
    }

    @Test
    void syntaxErrorReportsColumn() {
        Dsl.DslException e = assertThrows(Dsl.DslException.class, () -> Dsl.parse("tier == 'critical' AND ("));
        assertTrue(e.getMessage().contains("列"));
    }

    @Test
    void typeMismatchIsExplicitNotFalse() {
        Dsl.DslTypeException e = assertThrows(Dsl.DslTypeException.class,
                () -> Dsl.evaluate("wait_minutes > 'forty'", Map.of("wait_minutes", 40)));
        assertTrue(e.getMessage().contains("类型不匹配"));
    }

    @Test
    void missingVariableIsUnknownNotFalse() {
        Dsl.Eval eval = Dsl.evaluate("tier == 'critical'", Map.of("other", "x"));
        assertEquals(Dsl.Outcome.UNKNOWN, eval.outcome());
        assertTrue(eval.detail().contains("变量缺失"));
    }

    @Test
    void printableSyntaxTree() {
        String printed = Dsl.parse("a == 1 OR b == 2").toString();
        assertTrue(printed.contains("OR"));
        assertTrue(printed.contains("a"));
    }
}
