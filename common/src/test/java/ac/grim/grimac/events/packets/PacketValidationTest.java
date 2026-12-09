package ac.grim.grimac.events.packets;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class PacketValidationTest {
    @Test
    void preservesTheDecoderOnAForwardedConfigurationAcknowledgement() {
        User user = mock(User.class);
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        List<Runnable> postTasks = new ArrayList<>();
        when(event.getUser()).thenReturn(user);
        when(event.getPacketType()).thenReturn(PacketType.Play.Client.CONFIGURATION_ACK);
        when(event.getPostTasks()).thenReturn(postTasks);
        when(user.getPreViaEncoderState()).thenReturn(ConnectionState.CONFIGURATION);

        assertFalse(PacketValidation.rejectUnsolicitedConfigurationAck(event, true));
        postTasks.forEach(Runnable::run);

        verify(user).getPreViaEncoderState();
        verifyNoMoreInteractions(user);
    }

    @Test
    void restoresOnlyThePostViaDecoderOnLateCancellation() {
        User user = mock(User.class);
        PacketReceiveEvent event = mock(PacketReceiveEvent.class);
        List<Runnable> postTasks = new ArrayList<>();
        when(event.getUser()).thenReturn(user);
        when(event.getPacketType()).thenReturn(PacketType.Play.Client.CONFIGURATION_ACK);
        when(event.getPostTasks()).thenReturn(postTasks);
        when(user.getPostViaEncoderState()).thenReturn(ConnectionState.CONFIGURATION);

        assertFalse(PacketValidation.rejectUnsolicitedConfigurationAck(event, false));
        when(event.isCancelled()).thenReturn(true);
        postTasks.forEach(Runnable::run);

        verify(user).getPostViaEncoderState();
        verify(user).setPostViaDecoderState(ConnectionState.PLAY);
        verifyNoMoreInteractions(user);
    }

    @Test
    void restoresTheEncoderWhenTheServerConfigurationStartIsCancelled() {
        User user = mock(User.class);
        PacketSendEvent event = mock(PacketSendEvent.class);
        List<Runnable> postTasks = new ArrayList<>();
        when(event.getUser()).thenReturn(user);
        when(event.getPacketType()).thenReturn(PacketType.Play.Server.CONFIGURATION_START);
        when(event.getPostTasks()).thenReturn(postTasks);

        PacketValidation.restoreEncoderIfConfigurationStartCancelled(event, true);
        when(event.isCancelled()).thenReturn(true);
        postTasks.forEach(Runnable::run);

        verify(user).setPreViaEncoderState(ConnectionState.PLAY);
        verifyNoMoreInteractions(user);
    }
}
