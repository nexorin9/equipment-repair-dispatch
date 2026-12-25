package org.chaosforge.repair;

import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.StateGuard;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StateGuardTest {

    @Test
    void fullSevenBySevenMatrixIsDeterministic() {
        int legal = 0;
        for (State from : State.values()) {
            for (State to : State.values()) {
                boolean expected = switch (from) {
                    case DISPATCHED -> to == State.ACCEPTED || to == State.AWAITING_PARTS || to == State.OUTSOURCED;
                    case ACCEPTED -> to == State.IN_PROGRESS;
                    case IN_PROGRESS -> to == State.AWAITING_PARTS || to == State.OUTSOURCED
                            || to == State.PENDING_VERIFICATION;
                    case AWAITING_PARTS -> to == State.IN_PROGRESS || to == State.OUTSOURCED;
                    case OUTSOURCED -> to == State.IN_PROGRESS || to == State.AWAITING_PARTS;
                    case PENDING_VERIFICATION -> to == State.CLOSED || to == State.IN_PROGRESS;
                    case CLOSED -> false;
                };
                assertEquals(expected, StateGuard.canTransition(from, to), from + " → " + to);
                if (expected) {
                    legal++;
                }
            }
        }
        assertTrue(legal > 7 && legal < 20);
        assertFalse(StateGuard.canTransition(State.DISPATCHED, State.DISPATCHED), "同态自转非法");
    }

    @Test
    void illegalTransitionCarriesReasonAndAllowedTargets() {
        StateGuard.IllegalTransitionException e = assertThrows(StateGuard.IllegalTransitionException.class,
                () -> StateGuard.transition(State.DISPATCHED, State.CLOSED, "REQ-TEST"));
        assertTrue(e.getMessage().contains("dispatched"));
        assertTrue(e.getMessage().contains("closed"));
        assertTrue(e.getMessage().contains("允许目标集"));
    }

    @Test
    void closedOnlyAllowedFromSignoffPath() {
        assertTrue(StateGuard.isSignoffPath(State.PENDING_VERIFICATION, State.CLOSED));
        assertFalse(StateGuard.isSignoffPath(State.IN_PROGRESS, State.CLOSED));
        assertFalse(StateGuard.isSignoffPath(State.DISPATCHED, State.CLOSED));
    }
}
