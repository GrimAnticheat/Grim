package ac.grim.grimac.manager;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AttackCooldownHandler#progress against the 26.3 client's numbers: a spear stabs at a progress of 1 and no lower. */
class AttackCooldownProgressTest {
    /** The first tick count that is a full charge at this attack speed. */
    private static int fullAt(double attackSpeed) {
        for (int ticks = 0; ticks < 100; ticks++) {
            if (!(AttackCooldownHandler.progress(ticks, 0, attackSpeed) < 1.0F)) return ticks;
        }
        return -1;
    }

    @Test
    void aSpearIsChargedOnTheTickTheClientSaysSo() {
        // a spear's attack speed is 1.0F / its swing time
        assertEquals(19, fullAt(1.0F / 0.95F));     // iron
        // copper's swing time comes out at 17.000002 ticks in float, so 17 isn't enough
        assertEquals(18, fullAt(1.0F / 0.85F));
        assertEquals(5, fullAt(4.0));               // an empty hand
    }

    @Test
    void aCountWithNoResetSeenYetIsCharged() {
        assertEquals(1.0F, AttackCooldownHandler.progress(Integer.MAX_VALUE, 0, 1.0F / 0.95F));
    }

    @Test
    void theMinimumAddsVanillasHalfTick() {
        // what the attack slowdown reads: 4.5 of a sword's 12.5 ticks
        assertEquals(0.36F, AttackCooldownHandler.progress(4, 0.5F, 1.6));
        assertTrue(AttackCooldownHandler.progress(11, 0.5F, 1.6) > 0.9F);
        // and a stab doesn't: copper is charged on its 18th tick, with the half tick it would be on the 17th
        assertTrue(AttackCooldownHandler.progress(17, 0, 1.0F / 0.85F) < 1.0F);
        assertEquals(1.0F, AttackCooldownHandler.progress(17, 0.5F, 1.0F / 0.85F));
    }
}
