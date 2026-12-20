package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.TempleMarkets.Site;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.MarketVisit;
import dev.kizuna.meridian.story.server.RoadsideRules;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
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
            altar = raiseTemple(player)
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

    /** 庙心离玩家的格数（夹具用）：庙连坡脚南北半宽 29，近边离玩家还有约 19 格。 */
    static final int TEMPLE_DISTANCE = 48;

    /**
     * 夹具：在玩家东边直接落一座第二版庙、登记（附近已有就用那一座）。剧情里庙只落在视距外的新地上（见 FreshGround），
     * 那一套另有选址测试；这里测的是庙里的事，场地照旧就近搭。
     */
    static java.util.Optional<BlockPos> raiseTemple(ServerPlayer player) {
        var level = player.level();
        var markets = TempleMarkets.get(level);
        // 只认夹具自己落在玩家身旁的那座：正式的复用半径（768 格）会跨过别的用例的场地，抢到人家的庙。
        var nearby = markets.nearby(player.blockPosition())
                .filter(altar -> altar.closerThan(player.blockPosition(), TEMPLE_DISTANCE * 2));
        if (nearby.isPresent() && TempleMarkets.intact(level, markets.site(nearby.get()))) {
            return nearby;
        }
        var shape = EmbeddedTemplate.of(level, FateSites.TEMPLE);
        // 东边先试（老用例都按东边摆），量不下再试南、西、北：夹具场地四周不一定都平。
        for (var side : new net.minecraft.core.Direction[] {net.minecraft.core.Direction.EAST,
                net.minecraft.core.Direction.SOUTH, net.minecraft.core.Direction.WEST,
                net.minecraft.core.Direction.NORTH}) {
            var center = player.blockPosition().relative(side, TEMPLE_DISTANCE);
            load(player, center);
            var origin = PropSites.raiseAt(level, FateSites.TEMPLE, center.getX() - shape.width / 2,
                    center.getZ() - shape.depth / 2, 12);
            if (origin.isPresent()) {
                markets.register(origin.get().offset(FateSites.ALTAR), TempleMarkets.VERSION);
                return origin.map(at -> at.offset(FateSites.ALTAR));
            }
        }
        return java.util.Optional.empty();
    }

    /** 新庙连坡脚半宽约 30：把玩家东边候选那片区块载上。 */
    static void loadTempleGround(ServerPlayer player) {
        load(player, player.blockPosition().east(TEMPLE_DISTANCE));
    }

    private static void load(ServerPlayer player, BlockPos center) {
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

    /** 收货人收紫水晶那一夜封银包的真假；ANY 不挑。 */
    enum MarketOutcome { SILVER, PAPER, ANY }

    private boolean matches(long dawn, MarketOutcome outcome) {
        if (outcome == MarketOutcome.ANY) {
            return true;
        }
        var night = new Site(site.layout(), dawn, TempleMarkets.Phase.OPEN, java.util.List.of(), java.util.List.of());
        var key = MidnightMarket.key(player, night);
        var id = TempleMarkets.id(key + "/paper/" + GhostCounter.Want.AMETHYST.name());
        boolean paper = RoadsideRules.roll(FallenCultivator.seed(player), id.getLeastSignificantBits())
                < GhostCounter.Want.AMETHYST.paper;
        return paper == (outcome == MarketOutcome.PAPER);
    }

    void invite() {
        var markets = TempleMarkets.get(player.level());
        site = open(player, markets.site(altar));
        if (site == null) {
            throw new IllegalStateException("庙前未能开市 " + altar + "：" + TempleMarkets.refusal);
        }
        StoryChat.market.invite(player, store.read(player).orElseThrow(), site);
    }

    /** 夹具开市：附近玩家先抬到看不见的高处，开完放回原地。 */
    static Site open(ServerPlayer opener, Site closed) {
        var level = opener.level();
        return OutOfView.lifted(level, Vec3.atCenterOf(closed.altar()),
                () -> TempleMarkets.get(level).open(opener, closed));
    }

    void approach(Stall stall) {
        move(site.front(stall));
    }

    MarketVisit record() {
        return store.read(player).orElseThrow().progress().getMarketVisitsOrThrow(MidnightMarket.key(player, site));
    }

    boolean click(int option, long revision) {
        var choice = new StoryChat.Selection(MidnightMarket.key(player, site), revision, option);
        return StoryChat.market.choose(player, choice).filter(MidnightScene::accepted).isPresent();
    }

    /** 在这座摊前打招呼（等于走近或潜行右键摊主）。 */
    void greet(Stall stall) {
        approach(stall);
        StoryChat.market.counter.greet(player, MidnightMarket.key(player, site), record(), site, stall);
    }

    /** 点眼下这组按钮里的一项。 */
    boolean act(Stall stall, int action) {
        return click(GhostCounter.option(stall, action), StoryChat.market.counter.step(player.getUUID()));
    }

    int lot() {
        return StoryChat.market.counter.lot(player.getUUID());
    }

    int offer() {
        return StoryChat.market.counter.offer(player.getUUID());
    }

    java.util.List<GhostGoods.Ware> wares(Stall stall) {
        return GhostGoods.listed(site, stall, site.actor(player.level(), stall));
    }

    /** 同 act，但把回话原样交出来，没过时好看是哪一关挡的。 */
    java.util.Optional<Component> answer(Stall stall, int action) {
        var choice = new StoryChat.Selection(MidnightMarket.key(player, site),
                StoryChat.market.counter.step(player.getUUID()), GhostCounter.option(stall, action));
        return StoryChat.market.choose(player, choice);
    }

    static boolean accepted(Component reply) {
        if (!(reply.getContents() instanceof TranslatableContents text)) {
            return true;
        }
        return !text.getKey().startsWith("screen.meridian_story.choice_")
                && !text.getKey().equals("screen.meridian_story.expired");
    }

    void tick() {
        tracker.tick(player, store.read(player).orElseThrow());
    }
}
