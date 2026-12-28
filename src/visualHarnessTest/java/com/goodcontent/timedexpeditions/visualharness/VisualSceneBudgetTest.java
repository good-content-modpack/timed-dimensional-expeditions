package com.goodcontent.timedexpeditions.visualharness;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VisualSceneBudgetTest {
    @Test void boundsIncludeBiomeBottomAndWholeClearedPad() {
        assertFalse(VisualSceneBudget.fitsHeight(-61, 22, -64, 320));
        assertTrue(VisualSceneBudget.fitsHeight(-60, 22, -64, 320));
        assertTrue(VisualSceneBudget.fitsHeight(297, 22, -64, 320));
        assertFalse(VisualSceneBudget.fitsHeight(298, 22, -64, 320));
    }

    @Test void workIsBoundedNoIndexRepeatedAndOnlyFinalSliceCompletes() {
        var budget = new VisualSceneBudget(5);
        var visited = new ArrayList<Integer>();
        assertFalse(budget.advance(2, visited::add));
        assertEquals(List.of(0, 1), visited);
        assertFalse(budget.advance(2, visited::add));
        assertTrue(budget.advance(2, visited::add));
        assertTrue(budget.advance(2, visited::add));
        assertEquals(List.of(0, 1, 2, 3, 4), visited);
    }
}
