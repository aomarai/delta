package com.aomarai.delta.client.edit.dispatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The dispatch chain contract (#221): fixed stage order, stop/continue/
 * fall-through semantics, reentrancy guard, and statistics.
 */
class DispatchChainTest {

    private static EditEvent click() {
        return EditEvent.click(0, 10.0, 20.0, 0);
    }

    @Test
    void stopShortCircuitsRemainingHandlers() {
        DispatchChain chain = new DispatchChain();
        List<String> seen = new ArrayList<>();
        chain.register("placement", event -> {
            seen.add("placement");
            return ActionResult.USED_STOP;
        });
        chain.register("tool", event -> {
            seen.add("tool");
            return ActionResult.USED_STOP;
        });
        assertTrue(chain.dispatch(click()));
        assertEquals(List.of("placement"), seen);
    }

    @Test
    void continueAndFallThroughWalkAllStages() {
        DispatchChain chain = new DispatchChain();
        List<String> seen = new ArrayList<>();
        chain.register("placement", event -> {
            seen.add("placement");
            return ActionResult.USED_CONT;
        });
        chain.register("tool", event -> {
            seen.add("tool");
            return ActionResult.NOT_HANDLED;
        });
        chain.register("general", event -> {
            seen.add("general");
            return ActionResult.USED_STOP;
        });
        assertTrue(chain.dispatch(click()));
        assertEquals(List.of("placement", "tool", "general"), seen);
    }

    @Test
    void fallThroughReturnsFalseWhenNothingStops() {
        DispatchChain chain = new DispatchChain();
        chain.register("tool", event -> ActionResult.NOT_HANDLED);
        assertFalse(chain.dispatch(click()));
    }

    @Test
    void unregisteredStagesAreSkipped() {
        DispatchChain chain = new DispatchChain();
        List<String> seen = new ArrayList<>();
        chain.register("tool", event -> {
            seen.add("tool");
            return ActionResult.USED_STOP;
        });
        assertTrue(chain.dispatch(click()));
        assertEquals(List.of("tool"), seen);
        assertEquals(List.of("tool"), chain.registeredStages());
    }

    @Test
    void stageOrderIsFixedRegardlessOfRegistrationOrder() {
        DispatchChain chain = new DispatchChain();
        List<String> seen = new ArrayList<>();
        chain.register("general", event -> {
            seen.add("general");
            return ActionResult.USED_STOP;
        });
        chain.register("placement", event -> {
            seen.add("placement");
            return ActionResult.USED_CONT;
        });
        assertTrue(chain.dispatch(click()));
        assertEquals(List.of("placement", "general"), seen);
    }

    @Test
    void reentrantDispatchIsRejected() {
        DispatchChain chain = new DispatchChain();
        chain.register("tool", event -> {
            chain.dispatch(event);
            return ActionResult.USED_STOP;
        });
        assertThrows(IllegalStateException.class, () -> chain.dispatch(click()));
    }

    @Test
    void unknownStageRejected() {
        DispatchChain chain = new DispatchChain();
        assertThrows(IllegalArgumentException.class,
                () -> chain.register("nope", event -> ActionResult.NOT_HANDLED));
    }

    @Test
    void statsCountHandledAndStopped() {
        DispatchChain chain = new DispatchChain();
        chain.setCollectStats(true);
        chain.register("tool", event -> ActionResult.USED_STOP);
        chain.register("general", event -> ActionResult.NOT_HANDLED);
        chain.dispatch(click());
        assertEquals(1, chain.stats().get("tool").handled());
        assertEquals(1, chain.stats().get("tool").stopped());
        assertEquals(0, chain.stats().get("general").handled());
    }

    @Test
    void editDispatchRegistersPlacementAndTool() {
        EditDispatch dispatch = new EditDispatch(
                event -> ActionResult.NOT_HANDLED,
                event -> ActionResult.USED_STOP);
        assertEquals(List.of("placement", "tool"), dispatch.chain().registeredStages());
        assertTrue(dispatch.dispatch(click()));
    }
}
