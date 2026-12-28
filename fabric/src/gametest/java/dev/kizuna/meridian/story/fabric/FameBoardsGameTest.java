package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 村钟旁的榜文牌：有钟的村子有且只有一块，位置避开路标和当事人；右键各人看到各人的榜文，告示板和手里的东西不动；
 * 走近提示一次；拆了不补；旧告示牌换成告示板。独占一个环境：放牌子看附近的村钟，别的用例的村子会搅进来；
 * 前面批次留在场地外的旧钟先拆掉，存档里别的钟的牌子记录也先抹掉。
 */
public final class FameBoardsGameTest {
    private static final int LIMIT = 2400;
    private static final int AWAY = 6;

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:fame_board")
    public void oneBoardPerVillageShowsEachReaderTheirOwnNotice(GameTestHelper test) {
        var hero = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var villain = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var scene = new FateScene(hero.player());
        var column = test.absolutePos(BlockPos.ZERO).offset(AWAY, 0, AWAY);
        var bell = new BlockPos[1];
        var board = new BlockPos[1];
        PhysiqueGameTest.choose(test, hero, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(!PhysiqueGameTest.cards(villain).isEmpty(), "等待第二位的候选"))
                .thenExecute(() -> villain.chooseOrigin(PhysiqueScene.ORDINARY))
                .thenWaitUntil(() -> {
                    for (var person : List.of(hero, villain)) {
                        test.assertTrue(StoryChat.wuxia.records.read(person.player()).isPresent(), "等待剧情进度");
                    }
                })
                .thenExecute(() -> guard(test, () -> bell[0] = scene.prepare(column)))
                .thenWaitUntil(() -> test.assertTrue(scene.registered(bell[0]), "村口尚未登记"))
                .thenExecute(() -> guard(test, () -> {
                    var player = hero.player();
                    var level = player.level();
                    var boards = StoryFabric.boards;
                    // 整仓跑时场地复用：前面批次的场景把钟放在结构框外，清场地清不掉，钟和它的村子都还在；
                    // 立过的牌子记录存在世界存档里，也不随场地清掉。旧钟离这口钟不到一村远，牌子会立给离人更近的
                    // 那口旧钟，这口就当成同村跳过；旧记录同理。先拆掉别的钟、抹掉别的钟的记录，本钟自己的记录留着
                    // （服务端每秒也会替站在村里的人立一次牌子，可能已经立过了）。
                    var others = level.getPoiManager().findAll(type -> type.is(PoiTypes.MEETING), level::isLoaded,
                            bell[0], 2 * FameBoards.VILLAGE, PoiManager.Occupancy.ANY)
                            .filter(at -> !at.equals(bell[0])).toList();
                    others.forEach(at -> level.removeBlock(at, false));
                    var stale = FameBoards.Posted.get(level).boards;
                    stale.removeIf(one -> !one.bell().equals(bell[0]) && one.bell().closerThan(bell[0], FameBoards.VILLAGE));
                    test.assertTrue(!LeitaiSites.get(level).covers(bell[0]), "旧擂台的占地罩住了这口钟");
                    stand(hero, bell[0].west(10));
                    test.assertTrue(level.isVillage(player.blockPosition()), "站的地方不算村子");
                    boards.raise(player);
                    boards.raise(player);
                    var posted = FameBoards.Posted.get(level).boards.stream()
                            .filter(one -> one.bell().equals(bell[0])).toList();
                    test.assertTrue(posted.size() == 1, "有钟的村子应当有且只有一块 " + posted + "，拆掉的旧钟 " + others
                            + "，候选位置 " + FameBoards.spot(level, bell[0]));
                    board[0] = posted.getFirst().at();
                    int signs = 0;
                    for (var at : BlockPos.betweenClosed(bell[0].offset(-5, -3, -5), bell[0].offset(5, 3, 5))) {
                        var state = level.getBlockState(at);
                        signs += state.is(FameBoards.BOARD)
                                && state.getValue(TownBoardBlock.HALF) == DoubleBlockHalf.LOWER ? 1 : 0;
                    }
                    test.assertTrue(signs == 1, "钟边立了 " + signs + " 块");
                    int dx = board[0].getX() - bell[0].getX();
                    int dz = board[0].getZ() - bell[0].getZ();
                    test.assertTrue(Math.max(Math.abs(dx), Math.abs(dz)) <= 4 && dx <= 0, "牌子的位置不对 " + dx + "," + dz);

                    // 没名气：有一句「没有你的榜文」，走近也不提示。
                    stand(hero, board[0].west(3));
                    boards.leave(player);
                    test.assertTrue(!boards.hint(player), "没名气的人走近也提示了");
                    test.assertTrue(key(read(hero, board[0])).equals(FameBoards.KEY + "none"), "没名气的人看到了榜文");

                    book(hero, 15);
                    book(villain, -20);
                    var held = new ItemStack(Items.STICK, 3);
                    player.setItemInHand(InteractionHand.MAIN_HAND, held);
                    var before = level.getBlockState(board[0]);
                    String good = key(read(hero, board[0]));
                    stand(villain, board[0].west(3));
                    String bad = key(read(villain, board[0]));
                    test.assertTrue(good.startsWith(FameBoards.KEY + "invite."), "侠义的人看到的是 " + good);
                    test.assertTrue(bad.startsWith(FameBoards.KEY + "bounty."), "邪极的人看到的是 " + bad);
                    test.assertTrue(level.getBlockState(board[0]).equals(before), "看榜文把告示板改了");
                    test.assertTrue(key(read(hero, board[0].above())).equals(good), "点上半截翻开的不是同一张");
                    test.assertTrue(ItemStack.matches(player.getMainHandItem(), held), "看榜文把手里的东西换了");
                    var sent = slots(hero);
                    test.assertTrue(ItemStack.matches(sent.getLast(), held), "看完没把那格原样发回去 " + sent.getLast());

                    // 走近提示一次，不走开不再提示，走开再回来又一次。
                    boards.leave(player);
                    test.assertTrue(boards.hint(player), "有榜文的人走近没有提示");
                    test.assertTrue(!boards.hint(player), "没走开又提示了一次");
                    stand(hero, board[0].west(12));
                    test.assertTrue(!boards.hint(player), "离得老远也提示了");
                    stand(hero, board[0].west(3));
                    test.assertTrue(boards.hint(player), "走开再回来没有提示");

                    // 早先立的是告示牌：写着题头的换成告示板，朝向照旧对着钟；题头被人改过的不动。
                    level.removeBlock(board[0], false);
                    test.assertTrue(level.getBlockState(board[0].above()).isAir(), "拆下半格，上半格还在");
                    oldSign(level, board[0], Component.literal("此处有人改过字"));
                    boards.raise(player);
                    test.assertTrue(level.getBlockState(board[0]).is(Blocks.SPRUCE_SIGN), "改过字的告示牌也被换掉了");
                    oldSign(level, board[0], Component.translatable(FameBoards.KEY + "head"));
                    test.assertTrue(key(read(hero, board[0])).equals(good), "没换下来的旧牌子翻不开榜文");
                    boards.raise(player);
                    test.assertTrue(level.getBlockState(board[0]).equals(before)
                            && level.getBlockState(board[0].above()).is(FameBoards.BOARD), "旧告示牌没换成告示板");

                    // 拆上半格，整块都没了，只掉一件；拆了不补；别处同样的牌子右键不出榜文。
                    level.destroyBlock(board[0].above(), true);
                    test.assertTrue(level.getBlockState(board[0]).isAir(), "拆上半格，下半格还在");
                    int dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(board[0]).inflate(2),
                            item -> item.getItem().is(TownBoard.ITEM)).stream().mapToInt(item -> item.getItem().getCount()).sum();
                    test.assertTrue(dropped == 1, "拆一块掉了 " + dropped + " 件");
                    boards.raise(player);
                    test.assertTrue(!level.getBlockState(board[0]).is(FameBoards.BOARD), "拆了又补上了");
                    var other = bell[0].offset(-9, 0, 5);
                    level.setBlockAndUpdate(other, FameBoards.BOARD.defaultBlockState());
                    test.assertTrue(!FameBoards.board(level, other), "别处的告示牌也出榜文");
                    hero.close();
                    villain.close();
                }))
                .thenSucceed();
    }

    /**
     * 「站的地方不算村子」偶发的负对照：钟边有一口前面批次留下、有人占号的旧钟时，isVillage 已经是真，
     * 照旧的写法就不给本钟占号，旧钟一拆村子跟着没了；改成看本钟自己占没占号，旧钟拆了照样算村子。
     */
    @GameTest(maxTicks = 100, environment = "meridian_story_test:village_bell")
    public void leftoverBellDoesNotStandInForTheVillageBell(GameTestHelper test) {
        var level = test.getLevel();
        var bell = test.absolutePos(new BlockPos(1, 1, 1));
        var old = bell.east(3);
        var stand = bell.west(10);
        level.getPoiManager().findAll(type -> type.is(PoiTypes.MEETING), level::isLoaded, bell,
                2 * FameBoards.VILLAGE, PoiManager.Occupancy.ANY).toList().forEach(at -> level.removeBlock(at, false));
        test.assertFalse(level.isVillage(stand), "清掉附近的钟以后还算村子");

        // 照旧的写法：isVillage 已真就不占号。
        leftover(level, old);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        test.assertTrue(level.isVillage(bell), "旧钟没让这里算村子，对照不成立");
        level.removeBlock(old, false);
        test.assertFalse(level.isVillage(stand), "本钟没人占号也算村子，对照不成立");

        // 现在的写法：看本钟自己的号。
        level.removeBlock(bell, false);
        leftover(level, old);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        test.assertTrue(FateScene.occupied(level, bell), "本钟没登记上");
        level.removeBlock(old, false);
        test.assertTrue(level.isVillage(stand), "拆了旧钟，站在本钟边上不算村子");
        level.removeBlock(bell, false);
        test.succeed();
    }

    /** 旧钟：有村民占过号。 */
    private static void leftover(ServerLevel level, BlockPos at) {
        level.setBlockAndUpdate(at, Blocks.BELL.defaultBlockState());
        level.getPoiManager().take(type -> type.is(PoiTypes.MEETING), (t, p) -> p.equals(at), at, 1);
    }

    /**
     * 镇讯：别的仓报来一座新镇，榜文第二页说它在牌子的哪个方向（离牌子最近的那座）；同一编号再报顶掉旧的；
     * 方向和那句话都有字。同步跑完、撤掉自己报的，别的用例翻榜文还是一页。
     */
    @GameTest
    public void townNewsTellsWhichWayTheNewTownLies(GameTestHelper test) {
        var level = test.getLevel();
        var board = test.absolutePos(new BlockPos(1, 1, 1));
        String east = "test_town_east_" + System.nanoTime();
        String north = "test_town_north_" + System.nanoTime();
        try {
            test.assertTrue(dev.kizuna.meridian.story.api.TownNews.announce(level, east, "东测镇", board.offset(3000, 0, 40)), "没报上");
            test.assertFalse(dev.kizuna.meridian.story.api.TownNews.announce(level, east, "东测镇", board.offset(3000, 0, 40)), "一样的又记了一遍");
            test.assertTrue(dev.kizuna.meridian.story.api.TownNews.announce(level, north, "北测镇", board.offset(0, 0, -9000)), "没报上");
            var page = (TranslatableContents) TownNewsData.page(level, board).orElseThrow().getContents();
            test.assertTrue(page.getKey().equals(TownNewsData.KEY + "heard"), "第二页 " + page.getKey());
            var dir = (TranslatableContents) ((Component) page.getArgs()[0]).getContents();
            test.assertTrue(dir.getKey().equals(TownNewsData.KEY + "dir.east") && ((Component) page.getArgs()[1]).getString().equals("东测镇"),
                    "最近的那座该在东边 " + dir.getKey() + " " + ((Component) page.getArgs()[1]).getString());
            // 同一编号改报到西北：最近的还是它，方向跟着变。
            dev.kizuna.meridian.story.api.TownNews.announce(level, east, "东测镇", board.offset(-2000, 0, -2000));
            dir = (TranslatableContents) ((Component) ((TranslatableContents) TownNewsData.page(level, board).orElseThrow()
                    .getContents()).getArgs()[0]).getContents();
            test.assertTrue(dir.getKey().equals(TownNewsData.KEY + "dir.northwest"), "改报以后方向 " + dir.getKey());
            var language = Language.getInstance();
            test.assertTrue(language.has(TownNewsData.KEY + "heard"), "缺镇讯那句");
            for (var way : List.of("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")) {
                test.assertTrue(language.has(TownNewsData.KEY + "dir." + way), "缺方向 " + way);
            }
        } finally {
            TownNewsData.get(level).remove(east);
            TownNewsData.get(level).remove(north);
        }
        test.succeed();
    }

    /** 每种榜文、每种写法、题头和没有榜文那句都有字。 */
    @GameTest
    public void everyNoticeHasText(GameTestHelper test) {
        var language = Language.getInstance();
        for (var key : List.of("head", "none", "words")) {
            test.assertTrue(language.has(FameBoards.KEY + key), "缺 " + key);
        }
        for (var kind : dev.kizuna.meridian.story.server.BoardRules.Kind.values()) {
            for (int i = 1; i <= dev.kizuna.meridian.story.server.BoardRules.VARIANTS; i++) {
                test.assertTrue(language.has(FameBoards.KEY + kind.key + "." + i), "缺 " + kind.key + "." + i);
            }
        }
        test.succeed();
    }

    /** 五案，每案 delta。 */
    private static void book(StoryPlayer person, int delta) {
        StoryChat.wuxia.records.change(person.player(), (journey, day) ->
                WuxiaRules.start(journey, WuxiaRules.Path.SWORD, WuxiaRules.Path.SWORD.aptitude));
        StoryChat.wuxia.records.change(person.player(), (journey, day) -> Optional.of(deeds(journey, delta)));
    }

    private static WuxiaJourney deeds(WuxiaJourney journey, int delta) {
        var builder = journey.toBuilder();
        for (int i = 0; i < 5; i++) {
            builder.putLedger("board_test" + i + "/deed", WuxiaEntry.newBuilder().setDelta(delta)
                    .setReason("board_test.deed").setNominal(delta).build());
        }
        return builder.setMorality(Math.clamp(journey.getMorality() + 5 * delta, WuxiaRules.MORALITY_MIN,
                WuxiaRules.MORALITY_MAX)).build();
    }

    private static void stand(StoryPlayer person, BlockPos at) {
        person.player().setPos(Vec3.atBottomCenterOf(at));
    }

    /** 右键牌子，取客户端收到的那本书的唯一一页。 */
    private static TranslatableContents read(StoryPlayer person, BlockPos at) {
        var player = person.player();
        var result = UseBlockCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(at), Direction.WEST, at, false));
        if (result == InteractionResult.PASS) {
            throw new IllegalStateException("右键牌子没有反应");
        }
        var book = slots(person).stream().map(stack -> stack.get(DataComponents.WRITTEN_BOOK_CONTENT))
                .filter(java.util.Objects::nonNull).reduce((first, second) -> second)
                .orElseThrow(() -> new IllegalStateException("没有翻开榜文"));
        if (book.pages().size() != 1 || !(book.pages().getFirst().raw().getContents() instanceof TranslatableContents text)) {
            throw new IllegalStateException("榜文不是一页语言键 " + book.pages());
        }
        return text;
    }

    private static String key(TranslatableContents text) {
        return text.getKey();
    }

    private static List<ItemStack> slots(StoryPlayer person) {
        return person.inventorySlots();
    }

    /** 早先版本立的那种告示牌。 */
    private static void oldSign(ServerLevel level, BlockPos at, Component head) {
        level.setBlockAndUpdate(at, Blocks.SPRUCE_SIGN.defaultBlockState());
        var sign = (SignBlockEntity) level.getBlockEntity(at);
        sign.setText(sign.getFrontText().setMessage(1, head), true /* front */);
    }

    private static void guard(GameTestHelper test, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException error) {
            test.fail(error.toString());
        }
    }
}
