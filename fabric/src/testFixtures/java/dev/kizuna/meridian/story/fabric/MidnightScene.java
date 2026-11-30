package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.TempleMarkets.Site;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.MarketVisit;
import dev.kizuna.meridian.story.server.RoadsideRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

final class MidnightScene {
    // 第一版破庙只在测试资源里留着，用来测老档已登记的庙照旧开市。
    static final net.minecraft.resources.Identifier LEGACY_TEMPLE =
            net.minecraft.resources.Identifier.parse("meridian_story:deserted_temple_v1");
    private static final int MARGIN = 12;
    private static final int LIFT = 2;
    private static final int TEMPLE_REACH = 36;
    private final ServerPlayer player;
    final StoryStore store = new StoryStore();
    private final MidnightMarket tracker = new MidnightMarket(store);
    final BlockPos altar;
    Site site;

    enum Source { REGISTERED, LEGACY }
    private static final int HALF_TEMPLE = 6;
    private static final int LEGACY_OFFSET = 42;

    MidnightScene(ServerPlayer player, BlockPos column) {
        this(player, column, Source.REGISTERED);
    }

    MidnightScene(ServerPlayer player, BlockPos column, Source source) {
        this.player = player;
        store.ready(player, "");
        var ground = new RoadScene(player);
        ground.ground(column);
        var level = player.level();
        var origin = player.blockPosition();
        if (source == Source.LEGACY) {
            var target = origin.east(LEGACY_OFFSET).above(LIFT);
            for (var feet : BlockPos.betweenClosed(target.offset(-MARGIN, 0, -MARGIN),
                    target.offset(MARGIN, 0, MARGIN * 2))) {
                level.getChunkAt(feet);
                level.setBlockAndUpdate(feet.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            }
            var base = target.offset(-HALF_TEMPLE, 0, -HALF_TEMPLE);
            altar = legacy(base);
            site = new Site(TempleMarkets.Layout.fromAltar(altar, TempleMarkets.LEGACY), Long.MIN_VALUE,
                    TempleMarkets.Phase.CLOSED, java.util.List.of(), java.util.List.of());
        } else {
            loadTempleGround(player);
            altar = FateSites.placeTemple(player)
                    .orElseThrow(() -> new IllegalStateException("测试场地未能放庙 " + origin));
            site = TempleMarkets.get(level).site(altar);
        }
        move(site.yard());
        player.getInventory().add(new ItemStack(Items.AMETHYST_SHARD));
    }

    private BlockPos legacy(BlockPos base) {
        var level = player.level();
        var template = level.getStructureManager().get(LEGACY_TEMPLE).orElseThrow();
        var accessor = (dev.kizuna.meridian.story.fabric.mixin.GraveTemplateAccessor) template;
        for (var cell : accessor.meridianStory$palettes().getFirst().blocks()) {
            level.setBlockAndUpdate(base.offset(cell.pos()), cell.state());
        }
        var old = base.offset(FateSites.LEGACY_ALTAR);
        store.change(player, view -> {
            var fate = view.progress().getFate().toBuilder().setTemple(old.asLong()).build();
            return view.progress().toBuilder().setFate(fate).build();
        });
        return old;
    }

    /** 新庙连坡脚半宽约 30：把玩家东边候选那片区块载上，像真玩家视距里那样；放庙只量已载入的地。 */
    static void loadTempleGround(ServerPlayer player) {
        var center = player.blockPosition().east(FateSites.TEMPLE_DISTANCE);
        for (int x = (center.getX() - TEMPLE_REACH) >> 4; x <= (center.getX() + TEMPLE_REACH) >> 4; x++) {
            for (int z = (center.getZ() - TEMPLE_REACH) >> 4; z <= (center.getZ() + TEMPLE_REACH) >> 4; z++) {
                player.level().getChunk(x, z);
            }
        }
    }

    void move(BlockPos pos) {
        var feet = Vec3.atBottomCenterOf(pos);
        player.teleportTo(feet.x, feet.y, feet.z);
        player.level().getChunkSource().move(player);
        player.setOnGround(true /* onGround */);
    }

    void clock(long ticks) {
        var server = player.level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set " + ticks);
    }

    void midnight(MarketOutcome outcome) {
        long dawn = MidnightMarket.DAY;
        while (!matches(dawn, outcome)) {
            dawn += MidnightMarket.DAY;
        }
        clock(dawn - MidnightMarket.DAY + MidnightMarket.MIDNIGHT);
    }

    enum MarketOutcome { SILVER, PAPER, CURSED }

    private boolean matches(long dawn, MarketOutcome outcome) {
        var night = new Site(site.layout(), dawn, TempleMarkets.Phase.OPEN, java.util.List.of(), java.util.List.of());
        var key = java.util.UUID.fromString(MidnightMarket.key(player, night));
        var seed = FallenCultivator.seed(player);
        if (outcome == MarketOutcome.CURSED) {
            return RoadsideRules.roll(seed, key.getMostSignificantBits()) >= MidnightMarket.TRUE_RELIC;
        }
        boolean paper = RoadsideRules.roll(seed, key.getLeastSignificantBits()) >= MidnightMarket.TRUE_SEAL;
        return paper == (outcome == MarketOutcome.PAPER);
    }

    void invite() {
        var markets = TempleMarkets.get(player.level());
        site = markets.open(player, markets.site(altar));
        if (site == null) {
            throw new IllegalStateException("庙前未能开市 " + altar);
        }
        StoryChat.market.invite(player, store.read(player).orElseThrow(), site);
    }

    void approach(Stall stall) {
        move(site.front(stall));
    }

    MarketVisit record() {
        return store.read(player).orElseThrow().progress().getMarketVisitsOrThrow(MidnightMarket.key(player, site));
    }

    boolean click(int option, long revision) {
        var choice = new StoryChat.Selection(MidnightMarket.key(player, site), revision, option);
        return StoryChat.market.choose(player, choice).isPresent();
    }

    void tick() {
        tracker.tick(player, store.read(player).orElseThrow());
    }
}
