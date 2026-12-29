package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Mask scripting (#283): text parser, converters, Lua sandbox policy. */
class MaskScriptingTest {

    @Test
    void parsesAndOrNot() {
        Mask mask = MaskParser.parse("x > 5 and y < 10 or !selected");
        assertTrue(mask.test(6, 5, 0, "stone"));
        assertFalse(mask.test(3, 5, 0, "stone"));
    }

    @Test
    void parsesOffsetAndBlockCondition() {
        Mask mask = MaskParser.parse("offset(1, 0, 0) { block = stone }");
        assertTrue(mask instanceof Mask.Offset);
        Mask block = MaskParser.parse("block != [stone, dirt]");
        assertTrue(block instanceof Mask.BlockCondition);
        assertTrue(block.test(0, 0, 0, "grass"));
        assertFalse(block.test(0, 0, 0, "stone"));
    }

    @Test
    void parsesNumericExpressions() {
        Mask mask = MaskParser.parse("x = 2 + 3 * 4");
        assertTrue(mask.test(14, 0, 0, "stone"));
        assertFalse(mask.test(9, 0, 0, "stone"));
    }

    @Test
    void rejectsInvalidInputWithTypedError() {
        MaskParser.MaskParseException e = assertThrows(MaskParser.MaskParseException.class,
                () -> MaskParser.parse("x >> 5"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        assertThrows(MaskParser.MaskParseException.class, () -> MaskParser.parse("x = 1 / 0"));
        assertThrows(MaskParser.MaskParseException.class, () -> MaskParser.parse(""));
    }

    @Test
    void converterRoundTripsSimpleTrees() {
        Mask mask = MaskParser.parse("block = stone and selected");
        String text = MaskTextConverter.toCmdString(mask);
        Mask reparsed = MaskParser.parse(text);
        assertEquals(mask.test(6, 0, 0, "stone"), reparsed.test(6, 0, 0, "stone"));
        assertEquals(mask.test(6, 0, 0, "dirt"), reparsed.test(6, 0, 0, "dirt"));
    }

    @Test
    void luaScriptsAreHashIdentifiedAndAdminGated() {
        LuaMask.LuaScript script = LuaMask.LuaScript.of("return true");
        assertEquals(64, script.contentHash().length());
        assertTrue(LuaMask.mayRun(script, true));
        assertFalse(LuaMask.mayRun(script, false));
        LuaMask.StepBudget budget = new LuaMask.StepBudget(new LuaMask.SandboxLimits(3, 1024, 100, 1024, 8));
        assertTrue(budget.consume());
        assertTrue(budget.consume());
        assertTrue(budget.consume());
        assertFalse(budget.consume());
    }
}
