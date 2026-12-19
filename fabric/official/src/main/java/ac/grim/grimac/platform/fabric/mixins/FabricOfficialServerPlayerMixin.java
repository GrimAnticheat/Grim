package ac.grim.grimac.platform.fabric.mixins;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.platform.fabric.inject.FabricServerPlayerHandle;
import ac.grim.grimac.platform.fabric.player.FabricPlatformPlayerFactory;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Implements;
import org.spongepowered.asm.mixin.Interface;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(ServerPlayer.class)
@Implements(@Interface(iface = ac.grim.grimac.platform.fabric.inject.FabricServerPlayerHandle.class, prefix = "grim$"))
abstract class FabricOfficialServerPlayerMixin extends Player {

    public FabricOfficialServerPlayerMixin(Level level, GameProfile gameProfile) {
        super(level, gameProfile);
    }

    // Minecraft builds a new ServerPlayer on respawn (death, or leaving the End) and copies the old one into it here.
    // Point Grim's cached platform player at the new one, or it keeps reading the removed player's inventory and world.
    // Not named with the grim$ prefix: that prefix is the soft-implemented handle interface.
    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void grimac$rebindPlatformPlayer(ServerPlayer oldPlayer, boolean keepEverything, CallbackInfo ci) {
        if (GrimAPI.INSTANCE.getPlatformPlayerFactory() instanceof FabricPlatformPlayerFactory factory) {
            factory.replaceNativePlayer(oldPlayer.getUUID(), (FabricServerPlayerHandle) (Object) this);
        }
    }

    public void grim$resyncSharedFlags() {
        this.getEntityData().getItem(DATA_SHARED_FLAGS_ID).setDirty(true);
        this.getEntityData().isDirty = true;
    }

    public boolean grim$isDead() {
        return this.isDeadOrDying();
    }

    public void grim$sendSystemText(Object nativeComponent) {
        ((ServerPlayer) (Object) this).sendSystemMessage((Component) nativeComponent, false);
    }

    public boolean grim$isDisconnected() {
        return ((ServerPlayer) (Object) this).hasDisconnected();
    }

    public String grim$usernameString() {
        return this.getName().getString();
    }

    public void grim$broadcastInventoryChanges() {
        this.containerMenu.broadcastChanges();
    }

    public double grim$posX() {
        return this.getX();
    }

    public double grim$posY() {
        return this.getY();
    }

    public double grim$posZ() {
        return this.getZ();
    }

    public UUID grim$uuid() {
        return this.getUUID();
    }

    public Object grim$vehicleEntity() {
        return this.getVehicle();
    }

    public Object grim$gameMode() {
        return ((ServerPlayer) (Object) this).gameMode.getGameModeForPlayer();
    }

    public Object grim$heldItemStack() {
        return this.inventory.getSelectedItem();
    }

    public Object grim$inventoryItemAt(int slot) {
        return this.inventory.getItem(slot);
    }

    public Object grim$usedItemHand() {
        return this.getUsedItemHand();
    }

    public int grim$inventorySlotCount() {
        return this.inventory.getContainerSize();
    }

    // NOTE: isUsingItem()/stopUsingItem() are intentionally NOT bodied here. On the mojmap
    // runtime the vanilla ServerPlayer methods of the same name satisfy the injected interface
    // directly; a grim$ body would graft a same-named method and self-recurse (StackOverflow).
    // The intermediary mixin DOES body them (vanilla is method_6115/method_6021 there, so no clash).
}
