package ac.grim.grimac.ml;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class RecordingInfo {
    public int format = RecordingStore.FORMAT_VERSION;
    public int schema = CombatSchema.VERSION;
    public String id;
    public String session;
    public String player;
    public int clientProtocol;
    public String server;
    public long startedAt;
    public String trigger;
    public @Nullable String triggerCheck;
    public RecordingLabel label = RecordingLabel.UNREVIEWED;
    public @Nullable String cheatType;
    public int windows;
    public int droppedWindows;

    public RecordingInfo(@NotNull String session, @NotNull String player, int clientProtocol, @NotNull String server, @NotNull String trigger) {
        this.session = session;
        this.player = player;
        this.clientProtocol = clientProtocol;
        this.server = server;
        this.trigger = trigger;
    }
}
