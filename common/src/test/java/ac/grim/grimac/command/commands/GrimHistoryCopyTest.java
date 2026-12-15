package ac.grim.grimac.command.commands;

import ac.grim.grimac.platform.api.sender.Sender;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.parser.flag.CommandFlag;
import org.incendo.cloud.parser.flag.FlagContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GrimHistoryCopyTest {

    @SuppressWarnings("unchecked")
    @Test
    void historyCopyRefusesDeleteFlagBeforeRunningCopy() {
        Sender sender = mock(Sender.class);
        CommandContext<Sender> ctx = mock(CommandContext.class);
        FlagContext flags = FlagContext.create();
        flags.addPresenceFlag(CommandFlag.<Sender>builder("delete").build());
        when(ctx.sender()).thenReturn(sender);
        when(ctx.get("src")).thenReturn("sqlite");
        when(ctx.get("dst")).thenReturn("postgres");
        when(ctx.flags()).thenReturn(flags);

        new GrimHistoryCopy().handle(ctx);

        ArgumentCaptor<Component> msg = ArgumentCaptor.forClass(Component.class);
        verify(sender).sendMessage(msg.capture());
        String plain = ((TextComponent) msg.getValue()).content();
        assertTrue(plain.contains("--delete is disabled"), "expected --delete refusal, got: " + plain);
    }
}
