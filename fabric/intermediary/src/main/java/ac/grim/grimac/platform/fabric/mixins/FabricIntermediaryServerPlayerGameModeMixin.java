package ac.grim.grimac.platform.fabric.mixins;

import ac.grim.grimac.platform.fabric.inject.FabricServerPlayerHandle;
import ac.grim.grimac.platform.fabric.manager.FabricItemResetHandler;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayerGameMode.class)
abstract class FabricIntermediaryServerPlayerGameModeMixin {
    @Inject(method = "useItem", at = @At("HEAD"))
    private void grim$beforeItemUse(ServerPlayer player, Level level, ItemStack item, InteractionHand hand, CallbackInfoReturnable<InteractionResult> callback) {
        if (!player.isSpectator()) FabricItemResetHandler.beforeItemUse((FabricServerPlayerHandle) player);
    }
}
