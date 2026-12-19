package ac.grim.grimac.utils.data.tags;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.viaversion.ViaVersionUtil;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluid;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluids;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.defaulttags.BlockTags;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTags;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * This class stores tags that the client is aware of.
 */
public final class SyncedTags {

    public static final ResourceLocation CLIMBABLE = ResourceLocation.minecraft("climbable");
    public static final ResourceLocation MINEABLE_AXE = ResourceLocation.minecraft("mineable/axe");
    public static final ResourceLocation MINEABLE_PICKAXE = ResourceLocation.minecraft("mineable/pickaxe");
    public static final ResourceLocation MINEABLE_SHOVEL = ResourceLocation.minecraft("mineable/shovel");
    public static final ResourceLocation MINEABLE_HOE = ResourceLocation.minecraft("mineable/hoe");
    public static final ResourceLocation NEEDS_DIAMOND_TOOL = ResourceLocation.minecraft("needs_diamond_tool");
    public static final ResourceLocation NEEDS_IRON_TOOL = ResourceLocation.minecraft("needs_iron_tool");
    public static final ResourceLocation NEEDS_STONE_TOOL = ResourceLocation.minecraft("needs_stone_tool");
    public static final ResourceLocation SWORD_EFFICIENT = ResourceLocation.minecraft("sword_efficient");
    public static final ResourceLocation SUPPORTS_LILY_PAD = ResourceLocation.minecraft("supports_lily_pad");
    public static final ResourceLocation SWIMMABLE = ResourceLocation.minecraft("swimmable");
    public static final ResourceLocation ENTITY_FLOATABLE = ResourceLocation.minecraft("entity_floatable");
    public static final ResourceLocation WATER = ResourceLocation.minecraft("water");
    public static final ResourceLocation LAVA = ResourceLocation.minecraft("lava");
    public static final ResourceLocation REDIRECTABLE_PROJECTILE = ResourceLocation.minecraft("redirectable_projectile");
    private static final ServerVersion VERSION = PacketEvents.getAPI().getServerManager().getVersion();
    private static final ResourceLocation BLOCK = ResourceLocation.minecraft("block");
    private static final ResourceLocation FLUID = ResourceLocation.minecraft("fluid");
    private static final ResourceLocation ENTITY_TYPE = ResourceLocation.minecraft("entity_type");
    private final GrimPlayer player;
    private final Map<ResourceLocation, Map<ResourceLocation, SyncedTag<?>>> synced = new HashMap<>();

    public SyncedTags(GrimPlayer player) {
        this.player = player;
        ClientVersion version = player.getClientVersion();
        trackTags(BLOCK, this::getBlocks,
                SyncedTag.<StateType>builder(CLIMBABLE).defaults(BlockTags.CLIMBABLE.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_16)),
                SyncedTag.<StateType>builder(MINEABLE_AXE).defaults(BlockTags.MINEABLE_AXE.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_17)),
                SyncedTag.<StateType>builder(MINEABLE_PICKAXE).defaults(BlockTags.MINEABLE_PICKAXE.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_17)),
                SyncedTag.<StateType>builder(MINEABLE_SHOVEL).defaults(BlockTags.MINEABLE_SHOVEL.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_17)),
                SyncedTag.<StateType>builder(MINEABLE_HOE).defaults(BlockTags.MINEABLE_HOE.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_17)),
                SyncedTag.<StateType>builder(NEEDS_DIAMOND_TOOL).defaults(BlockTags.NEEDS_DIAMOND_TOOL.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_17)),
                SyncedTag.<StateType>builder(NEEDS_IRON_TOOL).defaults(BlockTags.NEEDS_IRON_TOOL.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_17)),
                SyncedTag.<StateType>builder(NEEDS_STONE_TOOL).defaults(BlockTags.NEEDS_STONE_TOOL.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_17)),
                SyncedTag.<StateType>builder(SWORD_EFFICIENT).defaults(BlockTags.SWORD_EFFICIENT.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_1_20)),
                SyncedTag.<StateType>builder(SUPPORTS_LILY_PAD).defaults(BlockTags.SUPPORTS_LILY_PAD.getStates()).supported(version.isNewerThanOrEquals(ClientVersion.V_26_4))
        );

        // 26.4 removed the flowing fluids, so its tags only hold water and lava
        final boolean unifiedFluids = version.isNewerThanOrEquals(ClientVersion.V_26_4);
        trackTags(FLUID, this::getFluids,
                SyncedTag.<Fluid>builder(WATER).defaults(unifiedFluids ? Set.of(Fluids.WATER) : Set.of(Fluids.WATER, Fluids.FLOWING_WATER))
                        .supported(version.isNewerThanOrEquals(ClientVersion.V_26_3)),
                SyncedTag.<Fluid>builder(LAVA).defaults(unifiedFluids ? Set.of(Fluids.LAVA) : Set.of(Fluids.LAVA, Fluids.FLOWING_LAVA))
                        .supported(version.isNewerThanOrEquals(ClientVersion.V_26_3)),
                SyncedTag.<Fluid>builder(ENTITY_FLOATABLE).defaults(unifiedFluids ? Set.of(Fluids.WATER) : Set.of(Fluids.WATER, Fluids.FLOWING_WATER))
                        .supported(version.isNewerThanOrEquals(ClientVersion.V_26_3)),
                SyncedTag.<Fluid>builder(SWIMMABLE).defaults(unifiedFluids ? Set.of(Fluids.WATER) : Set.of(Fluids.WATER, Fluids.FLOWING_WATER))
                        .supported(unifiedFluids)
        );

        Set<EntityType> defaultRedirectableProjectiles = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21)
                ? Set.of(EntityTypes.FIREBALL, EntityTypes.WIND_CHARGE, EntityTypes.BREEZE_WIND_CHARGE) : Set.of(EntityTypes.FIREBALL);
        trackTags(ENTITY_TYPE, this::getEntities,
                SyncedTag.<EntityType>builder(REDIRECTABLE_PROJECTILE).defaults(defaultRedirectableProjectiles).supported(version.isNewerThanOrEquals(ClientVersion.V_1_20_5))
        );
    }

    @SafeVarargs
    private <T> void trackTags(ResourceLocation location, IntFunction<Collection<T>> remapper, SyncedTag.Builder<T>... syncedTags) {
        final Map<ResourceLocation, SyncedTag<?>> tags = new HashMap<>(syncedTags.length);
        for (SyncedTag.Builder<T> syncedTag : syncedTags) {
            final SyncedTag<T> built = syncedTag.remapper(remapper).build();
            tags.put(built.location(), built);
        }
        synced.put(location, tags);
    }

    // The servers block, plus the block Via shows a client older than the server in its place if that's a different one
    // (copper chests are chests on 1.21.8). FastBreak checks the block the client sees, climbable gets checked with the servers
    private Collection<StateType> getBlocks(int id) {
        final StateType serverType = StateTypes.getById(VERSION.toClientVersion(), id);
        if (serverType == null || !ViaVersionUtil.isAvailable || player.getClientVersion().isNewerThanOrEquals(VERSION.toClientVersion())
                || player.getViaUserConnection() == null) {
            return Collections.singletonList(serverType);
        }

        final int serverStateId = WrappedBlockState.getDefaultState(VERSION.toClientVersion(), serverType).getGlobalId();
        final StateType clientType = WrappedBlockState.getByGlobalId(player.getClientVersion(), player.getViaTranslatedClientBlockID(serverStateId)).getType();
        return clientType == serverType || clientType == StateTypes.AIR ? Collections.singletonList(serverType) : List.of(serverType, clientType);
    }

    private Collection<Fluid> getFluids(int id) {
        final Fluid fluid = Fluids.getRegistry().getById(VERSION.toClientVersion(), id);
        final boolean serverUnified = VERSION.isNewerThanOrEquals(ServerVersion.V_26_4);
        final boolean clientUnified = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4);
        if (clientUnified && !serverUnified) {
            if (fluid == Fluids.FLOWING_WATER) return Collections.singletonList(Fluids.WATER);
            if (fluid == Fluids.FLOWING_LAVA) return Collections.singletonList(Fluids.LAVA);
        } else if (serverUnified && !clientUnified) {
            if (fluid == Fluids.WATER) return List.of(Fluids.WATER, Fluids.FLOWING_WATER);
            if (fluid == Fluids.LAVA) return List.of(Fluids.LAVA, Fluids.FLOWING_LAVA);
        }

        return Collections.singletonList(fluid);
    }

    private Collection<EntityType> getEntities(int id) {
        final EntityType serverType = EntityTypes.getRegistry().getById(VERSION.toClientVersion(), id);
        if (serverType == null || !ViaVersionUtil.isAvailable || player.getClientVersion().isNewerThanOrEquals(VERSION.toClientVersion())
                || player.getViaUserConnection() == null) {
            return Collections.singletonList(serverType);
        }

        final int clientStateId = player.getViaTranslatedClientEntityID(id);
        final EntityType clientType = EntityTypes.getRegistry().getById(player.getClientVersion(), clientStateId);
        return clientType == serverType || clientType == null ? Collections.singletonList(serverType) : List.of(serverType, clientType);
    }

    public SyncedTag<StateType> block(ResourceLocation tag) {
        final Map<ResourceLocation, SyncedTag<?>> blockTags = synced.get(BLOCK);
        return (SyncedTag<StateType>) blockTags.get(tag);
    }

    public void handleTagSync(WrapperPlayServerTags tags) {
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_13)) return;
        tags.getTagMap().forEach((location, tagList) -> {
            if (!synced.containsKey(location)) return;
            final Map<ResourceLocation, SyncedTag<?>> syncedTags = synced.get(location);
            tagList.forEach(tag -> {
                if (!syncedTags.containsKey(tag.getKey())) return;
                syncedTags.get(tag.getKey()).readTagValues(tag);
            });
        });
    }

    public SyncedTag<Fluid> fluid(ResourceLocation tag) {
        Map<ResourceLocation, SyncedTag<?>> fluidTags = synced.get(FLUID);
        return (SyncedTag<Fluid>) fluidTags.get(tag);
    }

    public SyncedTag<EntityType> entityType(ResourceLocation tag) {
        Map<ResourceLocation, SyncedTag<?>> entityTypeTags = synced.get(ENTITY_TYPE);
        return (SyncedTag<EntityType>) entityTypeTags.get(tag);
    }
}
