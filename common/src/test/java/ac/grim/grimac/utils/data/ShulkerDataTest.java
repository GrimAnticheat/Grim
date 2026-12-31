package ac.grim.grimac.utils.data;

import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.util.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShulkerDataTest {
    private static GrimPlayer player(ClientVersion version) {
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(version);
        return player;
    }

    private static ShulkerData box(boolean isClosing) {
        return new ShulkerData(new Vector3i(0, 0, 0), 0, isClosing);
    }

    @Test
    void openBoxStopsPushing() {
        GrimPlayer player = player(ClientVersion.V_1_21_4);
        ShulkerData box = box(false);
        assertTrue(box.getMaxPush(player, 0) > 0.11);
        for (int i = 0; i < 40; i++) assertFalse(box.tickIfGuaranteedFinished());
        assertEquals(0, box.getMaxPush(player, 0));
    }

    @Test
    void closingBoxOnlyFinishesItsLastPush() {
        GrimPlayer player = player(ClientVersion.V_1_21_4);
        ShulkerData box = box(true);
        assertTrue(box.getMaxPush(player, 0) > 0.11);
        for (int i = 0; i < 2; i++) box.tickIfGuaranteedFinished();
        assertEquals(0, box.getMaxPush(player, 0));
    }

    @Test
    void oldClientsArePushedOutOfBoxesTheyAreIn() {
        GrimPlayer player = player(ClientVersion.V_1_16_4);
        ShulkerData box = box(true);
        for (int i = 0; i < 2; i++) box.tickIfGuaranteedFinished();
        assertEquals(0, box.getMaxPush(player, 0));
        assertTrue(box.getMaxPush(player, 0.8) > 0.8);
    }
}
