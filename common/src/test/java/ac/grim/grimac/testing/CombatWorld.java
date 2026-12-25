package ac.grim.grimac.testing;

import ac.grim.grimac.checks.impl.aim.processor.AimProcessor;
import ac.grim.grimac.manager.AttackCooldownHandler;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.combat.CombatTracker;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.latency.CompensatedInventory;
import ac.grim.grimac.utils.math.TrigHandler;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public final class CombatWorld {
    public final CheckHarness harness;
    public final GrimPlayer player;
    public final PacketEntity target;
    public final CombatTracker tracker;
    public final AttackCooldownHandler cooldown = mock(AttackCooldownHandler.class, withSettings().stubOnly());
    private final CompensatedInventory inventory = mock(CompensatedInventory.class, withSettings().stubOnly());

    public CombatWorld(ClientVersion client, ServerVersion server) throws ReflectiveOperationException {
        harness = new CheckHarness(client, server);
        player = harness.player;
        EntityType playerType = EntityTypes.PLAYER;
        ItemStack empty = ItemStack.EMPTY;
        target = mock(PacketEntity.class, withSettings().stubOnly());
        CompensatedEntities entities = mock(CompensatedEntities.class, withSettings().stubOnly());
        CheckHarness.set(GrimPlayer.class, player, "compensatedEntities", entities);
        CheckHarness.set(CompensatedEntities.class, entities, "player", player);
        CheckHarness.set(GrimPlayer.class, player, "inventory", inventory);
        CheckHarness.set(GrimPlayer.class, player, "attackCooldown", cooldown);
        CheckHarness.set(GrimPlayer.class, player, "trigHandler", new TrigHandler(player));
        player.predictedVelocity = new VectorData(new Vector3dm(), VectorData.VectorType.Normal);
        AimProcessor aim = new AimProcessor(player);
        when(player.checkManager.get(AimProcessor.class)).thenReturn(aim);
        when(player.isExperimentalChecks()).thenReturn(true);
        when(player.getEyeHeight()).thenReturn(1.62);
        when(player.getPossibleEyeHeights()).thenReturn(new double[]{1.62});
        when(inventory.getHeldItem()).thenReturn(empty);
        when(entities.getEntity(7)).thenReturn(target);
        when(target.getType()).thenReturn(playerType);
        when(target.getAttribute(any())).thenReturn(Optional.empty());
        moveTarget(3, 0);
        tracker = CheckHarness.withConfig(() -> new CombatTracker(player));
        when(player.checkManager.get(CombatTracker.class)).thenReturn(tracker);
        harness.add(tracker);
    }

    public void moveTarget(double z, double uncertainty) {
        when(target.getPossibleCollisionBoxes()).thenAnswer(call ->
                new SimpleCollisionBox(-0.3 - uncertainty, 0, z - 0.3 - uncertainty, 0.3 + uncertainty, 1.8, z + 0.3 + uncertainty, false));
    }

    public void hold(ItemType type) {
        ItemStack stack = ItemStack.builder().type(type).amount(1).build();
        when(inventory.getHeldItem()).thenReturn(stack);
    }
}
