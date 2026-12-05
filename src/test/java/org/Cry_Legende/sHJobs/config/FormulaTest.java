package org.Cry_Legende.sHJobs.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FormulaTest {

    @Test
    void constante() {
        assertEquals(100, Formula.evaluate("100", 7));
    }

    @Test
    void formulesDeLaConfig() {
        // experience.default_xp_formula et les exemples commentés de config.yml
        assertEquals(1000 + 7 * 100, Formula.evaluate("1000 + %level% * 100", 7));
        assertEquals(1000 + (7 - 1) * 500, Formula.evaluate("1000 + (%level% - 1) * 500", 7));
    }

    @Test
    void prioritesEtParentheses() {
        assertEquals(26, Formula.evaluate("2*3+4*5", 1));
        assertEquals(4, Formula.evaluate("10-2*3", 1));
        assertEquals(70, Formula.evaluate("(2+5)*10", 1));
        assertEquals(-5, Formula.evaluate("-(2+3)", 1));
        assertEquals(50, Formula.evaluate("%level% * %level% / 2", 10));
        assertEquals(2.5, Formula.evaluate("5 / 2", 1));
    }

    @Test
    void formulesIllisibles() {
        assertThrows(IllegalArgumentException.class, () -> Formula.evaluate("", 1));
        assertThrows(IllegalArgumentException.class, () -> Formula.evaluate("100 +", 1));
        assertThrows(IllegalArgumentException.class, () -> Formula.evaluate("(100", 1));
        assertThrows(IllegalArgumentException.class, () -> Formula.evaluate("100 x 2", 1));
        assertThrows(IllegalArgumentException.class, () -> Formula.evaluate("10 / 0", 1));
    }
}
