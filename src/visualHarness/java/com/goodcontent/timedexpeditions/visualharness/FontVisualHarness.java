package com.goodcontent.timedexpeditions.visualharness;

import com.goodcontent.timedexpeditions.worldgen.structure.DimensionalFontSiteGenerator;
import com.goodcontent.timedexpeditions.worldgen.structure.DimensionalFontStructurePiece;
import com.goodcontent.timedexpeditions.data.ObeliskDataManager;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraft.world.level.Level;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Disposable server scene builder for direct screenshots of the production structure generator. */
@Mod(FontVisualHarness.MOD_ID)
public final class FontVisualHarness {
    public static final String MOD_ID = "timed_expeditions_visual_harness";
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(ResourceLocation.fromNamespaceAndPath(MOD_ID, "capture"))
            .networkProtocolVersion(() -> "1")
            .clientAcceptedVersions("1"::equals).serverAcceptedVersions("1"::equals).simpleChannel();
    private static final List<String> FONTS = List.of("nether", "aether", "bumblezone");
    private record Scene(ServerLevel level, BlockPos center, java.util.UUID fontId) {}
    private interface SceneWork { boolean advance(); }
    private record Job(ServerLevel level, ServerPlayer observer, SceneWork work) {}
    private static Scene ready;
    private static Job building;

    @SubscribeEvent
    public void stopped(ServerStoppedEvent event) {
        if (ready != null && ready.level().getServer() == event.getServer()) ready = null;
        if (building != null && building.level().getServer() == event.getServer()) building = null;
    }

    @SubscribeEvent
    public void advanceScene(TickEvent.ServerTickEvent event) {
        Job job = building;
        if (event.phase != TickEvent.Phase.END || job == null || job.level().getServer() != event.getServer()) return;
        try {
            if (job.observer().serverLevel() != job.level() || event.getServer().getPlayerList().getPlayer(job.observer().getUUID()) != job.observer()
                    || !canView(job.observer())) throw new IllegalStateException("Observer left the prepared level or camera mode");
            if (job.work().advance()) building = null;
        } catch (Exception failure) {
            building = null;
            System.err.println("FONT_VISUAL prepare failed: " + failure);
            job.observer().sendSystemMessage(Component.literal("Font scene failed: " + failure.getMessage()));
        }
    }

    private static boolean canView(ServerPlayer player) { return player.isSpectator() || player.isCreative(); }

    private static void publish(ServerPlayer player, ServerLevel level, BlockPos center, String angle) {
        if (!(level.getBlockEntity(center.above(3)) instanceof com.goodcontent.timedexpeditions.content.ObeliskBlockEntity font))
            throw new IllegalStateException("Missing generated Font at " + center);
        ready = new Scene(level, center, font.getObeliskId());
        if (view(player, angle) == 0) {
            ready = null;
            throw new IllegalStateException("Font scene camera was not established");
        }
        System.out.println("FONT_VISUAL ready=" + font.getDefinitionId() + " at=" + center.toShortString());
    }

    private static Scene sceneFor(ServerPlayer player) {
        Scene scene = ready;
        if (scene != null && player.serverLevel() == scene.level()) return scene;
        player.sendSystemMessage(Component.literal("The prepared Font scene is not in your current dimension."));
        return null;
    }

    public FontVisualHarness() {
        CHANNEL.messageBuilder(CapturePacket.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(CapturePacket::encode).decoder(CapturePacket::decode)
                .consumerMainThread(CapturePacket::handle).add();
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void registerCommands(final RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("fontvisual").requires(source -> source.hasPermission(2))
                .then(Commands.literal("prepare").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("font", StringArgumentType.word())
                                .then(Commands.argument("biome", StringArgumentType.word())
                                        .executes(context -> prepare(EntityArgument.getPlayer(context, "player"),
                                                StringArgumentType.getString(context, "font"),
                                                StringArgumentType.getString(context, "biome")))))))
                .then(Commands.literal("view").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("angle", StringArgumentType.word())
                                .executes(context -> view(EntityArgument.getPlayer(context, "player"),
                                        StringArgumentType.getString(context, "angle"))))))
                .then(Commands.literal("enter").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> enter(EntityArgument.getPlayer(context, "player")))))
                .then(Commands.literal("return").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> {
                            ServerPlayer player = EntityArgument.getPlayer(context, "player");
                            String result = com.goodcontent.timedexpeditions.runtime.run.RunRegistry.INSTANCE.drinkReturnFont(player);
                            System.out.println("FONT_VISUAL return=" + result + " player=" + player.getGameProfile().getName());
                            return result.startsWith("Drinking") ? 1 : 0;
                        })))
                .then(Commands.literal("charge").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("state", StringArgumentType.word())
                                .executes(context -> charge(EntityArgument.getPlayer(context, "player"),
                                        StringArgumentType.getString(context, "state"))))))
                .then(Commands.literal("quit").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> quitClient(EntityArgument.getPlayer(context, "player")))))
                .then(Commands.literal("capture").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(context -> capture(EntityArgument.getPlayer(context, "player"),
                                        StringArgumentType.getString(context, "name")))))));
    }

    // Inspect actual worldgen, including vegetation generated after the structure stage.
    private static int visitGenerated(ServerPlayer player, String font) {
        ServerLevel level = player.serverLevel();
        ChunkPos spawn = new ChunkPos(level.getSharedSpawnPos());
        var chunks = new ArrayList<ChunkPos>();
        for (int radius = 0; radius <= 18; radius++) {
            for (int i = -radius; i <= radius; i++) for (int j = -radius; j <= radius; j++) {
                if (Math.max(Math.abs(i), Math.abs(j)) == radius) chunks.add(new ChunkPos(spawn.x + i, spawn.z + j));
            }
        }
        var positions = chunks.iterator();
        ready = null;
        building = new Job(level, player, () -> {
            if (!positions.hasNext()) throw new IllegalStateException("No generated " + font + " near spawn");
            ChunkPos candidate = positions.next();
            var chunk = level.getChunk(candidate.x, candidate.z, net.minecraft.world.level.chunk.ChunkStatus.STRUCTURE_STARTS, true);
            for (var start : chunk.getAllStarts().values()) for (var piece : start.getPieces()) {
                if (!(piece instanceof DimensionalFontStructurePiece site) || !font.equals(site.getFontDefinitionId())) continue;
                BlockPos center = site.getFontCenter();
                publish(player, level, center, "approach");
                System.out.println("FONT_VISUAL generated=" + font + " center=" + center + " biome="
                        + level.getBiome(center).unwrapKey().orElseThrow().location());
                return true;
            }
            return false;
        });
        System.out.println("FONT_VISUAL searching=" + font);
        return 1;
    }

    private static int prepare(final ServerPlayer player, final String font, final String biome) {
        ServerLevel level = player.serverLevel();
        if (level.dimension() != Level.OVERWORLD) {
            player.sendSystemMessage(Component.literal("Font visual scenes must be prepared in the Overworld."));
            return 0;
        }
        if (!canView(player) || building != null) {
            player.sendSystemMessage(Component.literal("Use an idle Spectator or Creative observer; only one visual scene can build at a time."));
            return 0;
        }
        if (FONTS.contains(font) && biome.equals("generated")) return visitGenerated(player, font);
        if (!FONTS.contains(font) || !(biome.equals("forest") || biome.equals("desert"))) {
            player.sendSystemMessage(Component.literal("Use nether/aether/bumblezone and forest/desert/generated."));
            return 0;
        }
        int x = Math.floorDiv(player.blockPosition().getX() + 80, 16) * 16 + 8;
        int z = Math.floorDiv(player.blockPosition().getZ() - 80, 16) * 16 + 8;
        boolean landmark = !net.minecraftforge.fml.ModList.get().isLoaded("better_celestial_events");
        int y = landmark ? level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1 : 80;
        BlockPos center = new BlockPos(x, y, z);
        if (ObeliskDataManager.INSTANCE.getObelisk(font) == null) {
            player.sendSystemMessage(Component.literal("Font definition unavailable in the visual runtime: " + font));
            return 0;
        }
        int cleared = landmark ? 22 : 13;
        if (!VisualSceneBudget.fitsHeight(y, cleared, level.getMinBuildHeight(), level.getMaxBuildHeight())
                || !level.getWorldBorder().isWithinBounds(center.offset(-33, 0, -33))
                || !level.getWorldBorder().isWithinBounds(center.offset(33, 0, 33))) {
            player.sendSystemMessage(Component.literal("Font pad and biome volume must fit fully in the world bounds."));
            return 0;
        }
        ready = null;
        building = new Job(level, player, new PadBuilder(level, player, center, cleared, font, biome, landmark));
        System.out.println("FONT_VISUAL preparing=" + font);
        return 1;
    }

    private static final class PadBuilder implements SceneWork {
        private final ServerLevel level;
        private final ServerPlayer player;
        private final BlockPos center;
        private final int columns;
        private final String font, biome;
        private final boolean landmark;
        private final VisualSceneBudget terrain, pieces = new VisualSceneBudget(25);
        private DimensionalFontStructurePiece piece;

        PadBuilder(ServerLevel level, ServerPlayer player, BlockPos center, int clearedHeight, String font, String biome, boolean landmark) {
            this.level = level; this.player = player; this.center = center;
            columns = clearedHeight + 1; this.font = font; this.biome = biome; this.landmark = landmark;
            terrain = new VisualSceneBudget(67 * 67 * columns);
        }

        @Override public boolean advance() {
            if (piece == null) {
                if (!terrain.advance(2048, this::editCell)) return false;
                tintBiome(player, level, center, biome);
                piece = new DimensionalFontStructurePiece(center, 0x464f4e5456495355L, font, 22500.0, DimensionalFontSiteGenerator.LAYOUT_VERSION);
                return false;
            }
            if (!pieces.advance(1, this::placeSlice)) return false;
            if (!landmark) placeReturnControl(level, center);
            publish(player, level, center, landmark ? "approach" : "overview");
            return true;
        }

        private void editCell(int index) {
            int column = index / columns, height = index % columns;
            BlockPos pos = center.offset(column / 67 - 33, height, column % 67 - 33);
            var target = height == 0 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState();
            if (level.getBlockState(pos) != target) level.setBlock(pos, target, net.minecraft.world.level.block.Block.UPDATE_CLIENTS
                    | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
        }

        private void placeSlice(int index) {
            ChunkPos origin = new ChunkPos(center);
            ChunkPos slice = new ChunkPos(origin.x - 2 + index / 5, origin.z - 2 + index % 5);
            BoundingBox box = new BoundingBox(slice.getMinBlockX(), level.getMinBuildHeight(), slice.getMinBlockZ(),
                    slice.getMaxBlockX(), level.getMaxBuildHeight() - 1, slice.getMaxBlockZ());
            if (landmark) Heightmap.primeHeightmaps(level.getChunk(slice.x, slice.z), java.util.EnumSet.of(Heightmap.Types.WORLD_SURFACE_WG));
            piece.postProcess(level, level.structureManager(), level.getChunkSource().getGenerator(),
                    RandomSource.create(0x464f4e5456495355L), box, slice, BlockPos.ZERO);
        }
    }

    private static void tintBiome(ServerPlayer player, ServerLevel level, BlockPos center, String biome) {
        int x = center.getX(), y = center.getY(), z = center.getZ();
        String fillBiome = "fillbiome " + (x - 8) + " " + (y - 4) + " " + (z - 8) + " "
                + (x + 8) + " " + (y + 8) + " " + (z + 8) + " minecraft:" + biome;
        int changed = level.getServer().getCommands().performPrefixedCommand(
                player.createCommandSourceStack().withPermission(4), fillBiome);
        System.out.println("FONT_VISUAL biome=" + level.getBiome(center).unwrapKey().orElseThrow().location()
                + " changed=" + changed + " center=" + center);

    }

    private static void placeReturnControl(ServerLevel level, BlockPos center) {
        BlockPos returnControl = center.offset(3, 3, 0);
        level.setBlock(returnControl.below(), Blocks.OXIDIZED_COPPER.defaultBlockState(), 3);
        level.setBlock(returnControl, com.goodcontent.timedexpeditions.registry.ModBlocks.INSTANCE.getRETURN_FONT().get().defaultBlockState(), 3);
        if (level.getBlockEntity(returnControl) instanceof com.goodcontent.timedexpeditions.content.ObeliskBlockEntity seal)
            seal.setChargeStoredForDebug(0);
        System.out.println("FONT_VISUAL return_seal_control=" + returnControl);
    }

    private static int enter(final ServerPlayer player) {
        Scene scene = sceneFor(player);
        if (scene == null) return 0;
        BlockPos pos = scene.center().above(3);
        var state = scene.level().getBlockState(pos);
        if (!state.is(com.goodcontent.timedexpeditions.registry.ModBlocks.INSTANCE.getOBELISK().get())
                || !(scene.level().getBlockEntity(pos) instanceof com.goodcontent.timedexpeditions.content.ObeliskBlockEntity font)
                || !scene.fontId().equals(font.getObeliskId())) return 0;
        if (!player.getMainHandItem().isEmpty()) {
            player.sendSystemMessage(Component.literal("Select an empty main-hand slot before entering the Font."));
            return 0;
        }
        player.connection.teleport(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 2.5, 180.0f, 0.0f);
        player.connection.resetPosition();
        state.getBlock().use(state, scene.level(), pos, player, net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.core.Direction.UP, pos, false));
        boolean bound = com.goodcontent.timedexpeditions.runtime.run.RunRegistry.INSTANCE.getRun(player.getUUID()) != null;
        System.out.println("FONT_VISUAL entered=" + bound + " player=" + player.getGameProfile().getName()
                + " dimension=" + player.serverLevel().dimension().location());
        return bound ? 1 : 0;
    }

    /** Pair with /celestial force open_ways; empty reservoirs must stay empty beneath the particles. */
    private static int charge(final ServerPlayer player, final String state) {
        Scene scene = sceneFor(player);
        if (scene == null || !List.of("empty", "half", "full").contains(state)) return 0;
        BlockPos pos = scene.center().above(3);
        if (!(scene.level().getBlockEntity(pos) instanceof com.goodcontent.timedexpeditions.content.ObeliskBlockEntity font)
                || !font.getBlockState().is(com.goodcontent.timedexpeditions.registry.ModBlocks.INSTANCE.getOBELISK().get())
                || !scene.fontId().equals(font.getObeliskId()) || font.getActiveRunId() != null
                || com.goodcontent.timedexpeditions.runtime.run.RunRegistry.INSTANCE.protectsOrigin(font)) return 0;
        font.setChargeStoredForDebug(state.equals("empty") ? 0 : state.equals("half") ? font.getMaxChargeStored() / 2 : font.getMaxChargeStored());
        System.out.println("FONT_VISUAL readiness=" + font.isReadyToOpen() + " free=" + font.isOpenWaysAvailable()
                + " stored=" + font.saveWithoutMetadata().getInt("charge_stored") + " at=" + pos);
        System.out.println("FONT_VISUAL charge=" + state + " count=1");
        return 1;
    }

    private static int view(final ServerPlayer player, final String angle) {
        Scene scene = sceneFor(player);
        if (scene == null || !canView(player)) return 0;
        BlockPos center = scene.center();
        double x; double y; double z; float yaw; float pitch;
        switch (angle) {
            case "approach" -> {
                x = center.getX() + 0.5; y = center.getY() + 1.1; z = center.getZ() + 25.5;
                yaw = 180; pitch = -14;
            }
            case "ridge" -> {
                x = center.getX() - 17.5; y = center.getY() + 13; z = center.getZ() + 22.5;
                yaw = -141; pitch = 17;
            }
            case "distant" -> {
                x = center.getX() + 30.5; y = center.getY() + 2; z = center.getZ() - 39.5;
                yaw = 36.87f; pitch = -5;
            }
            case "close" -> {
                // Separate real Creative observers so neither camera sits inside the other's head.
                boolean secondObserver = player.getGameProfile().getName().equals("FontB");
                x = center.getX() + (secondObserver ? -1.5 : 0.5);
                y = center.getY() + 3.6; z = center.getZ() + 5.5;
                yaw = secondObserver ? 202.0f : 180.0f; pitch = 18.0f;
            }
            case "control" -> {
                boolean secondObserver = player.getGameProfile().getName().equals("FontB");
                x = center.getX() + (secondObserver ? 7.5 : 6.5);
                y = center.getY() + 3.6; z = center.getZ() + 3.0;
                yaw = secondObserver ? 122.0f : 130.0f; pitch = secondObserver ? 20.0f : 24.0f;
            }
            case "sky" -> {
                x = center.getX() + 0.5; y = center.getY() + 8.5; z = center.getZ() + 0.5;
                yaw = 0.0f; pitch = -82.0f;
            }
            case "detail" -> {
                x = center.getX() + 7.5; y = center.getY() + 8.5; z = center.getZ() + 13.5;
                yaw = 150.0f; pitch = 22.0f;
            }
            case "plan" -> {
                x = center.getX() + 0.5; y = center.getY() + 41; z = center.getZ() + 0.5;
                yaw = 180; pitch = 90;
            }
            case "overhead" -> {
                x = center.getX() + 0.5; y = center.getY() + 24.5; z = center.getZ() + 13.5;
                yaw = 180.0f; pitch = 59.0f;
            }
            case "overview" -> {
                x = center.getX() + 0.5; y = center.getY() + 17.5; z = center.getZ() + 29.5;
                yaw = 180.0f; pitch = 28.0f;
            }
            default -> { return 0; }
        }
        if (angle.equals("approach") || angle.equals("distant") || angle.equals("ridge")) {
            double floor = player.serverLevel().getHeight(Heightmap.Types.WORLD_SURFACE,
                    (int)Math.floor(x), (int)Math.floor(z));
            y = Math.max(y, floor + (angle.equals("ridge") ? 5 : 0.1));
            double distance = Math.hypot(x - center.getX() - 0.5, z - center.getZ() - 0.5);
            pitch = (float) Math.toDegrees(Math.atan2(y + 1.62 - center.getY() - 8, distance));
        }
        player.connection.teleport(x, y, z, yaw, pitch);
        // Fixture camera teleports can be acknowledged inside the same local server tick.
        // Keep the native movement baseline coherent; never disable speed validation.
        player.connection.resetPosition();
        if (player.isCreative() && !player.getAbilities().flying) {
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
        }
        return 1;
    }

    private static int capture(final ServerPlayer player, final String name) {
        if (!FontVisualCaptureName.isScreenshot(name)) return 0;
        if (ready == null || ready.level().getServer() != player.getServer()) {
            player.sendSystemMessage(Component.literal("Wait for FONT_VISUAL ready before capture."));
            return 0;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new CapturePacket(name));
        return 1;
    }

    private static int quitClient(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new CapturePacket(FontVisualCaptureName.SHUTDOWN));
        return 1;
    }

    private record CapturePacket(String name) {
        private static void encode(final CapturePacket packet, final FriendlyByteBuf buffer) { buffer.writeUtf(packet.name(), 64); }
        private static CapturePacket decode(final FriendlyByteBuf buffer) { return new CapturePacket(buffer.readUtf(64)); }
        private static void handle(final CapturePacket packet,
                                   final java.util.function.Supplier<net.minecraftforge.network.NetworkEvent.Context> context) {
            context.get().setPacketHandled(true);
            FontVisualScreenshot.request(packet.name());
        }
    }
}
