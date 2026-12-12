package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.RumorRules;
import dev.kizuna.meridian.story.server.RumorRules.Cadence;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 城镇地上的传言纸：有名气才刷、只刷在村子里、视线外、同城上限和冷却、走近只提示一次、纸上的词来自词池。
 * 村子用剧情验收现成的村口布景（钟加登记），名气直接写进本人的品德账。
 */
public final class RumorPapersGameTest {
    private static final int LIMIT = 2400;
    /** 强行重掷的次数：每次掷中的机会至少 15%，这么多次还不刷就是规则拦住了。 */
    private static final int TRIES = 200;
    private static final int AWAY = 6;
    private static final int OUT_OF_TOWN = 400;
    private static final long SEED = 20261207L;

    /** 一份名满江湖的账：取向问剑，五案善行，品德到侠义。 */
    static WuxiaJourney famous(WuxiaJourney journey) {
        var builder = journey.toBuilder();
        int morality = journey.getMorality();
        for (int i = 0; i < 5; i++) {
            int delta = 15;
            builder.putLedger("rumor_test" + i + "/good", WuxiaEntry.newBuilder().setDelta(delta)
                    .setReason("rumor_test.good").setNominal(delta).build());
            morality += delta;
        }
        return builder.setMorality(Math.min(WuxiaRules.MORALITY_MAX, morality)).build();
    }

    @GameTest(maxTicks = LIMIT)
    public void papersFollowRenownTownCapAndCooldown(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var scene = new FateScene(person.player());
        var column = test.absolutePos(BlockPos.ZERO).offset(AWAY, 0, AWAY);
        var gate = new BlockPos[1];
        var papers = new ArrayList<ItemEntity>();
        var random = new SplittableRandom(SEED);
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.records.read(person.player()).isPresent(),
                        "等待剧情进度"))
                .thenExecute(() -> guard(test, () -> {
                    var player = person.player();
                    StoryChat.wuxia.records.change(player, (journey, day) ->
                            WuxiaRules.start(journey, WuxiaRules.Path.SWORD, WuxiaRules.Path.SWORD.aptitude));
                    gate[0] = scene.prepare(column);
                }))
                .thenWaitUntil(() -> test.assertTrue(scene.registered(gate[0]), "村口尚未登记"))
                .thenExecute(() -> guard(test, () -> {
                    var player = person.player();
                    var level = player.level();
                    player.setPos(Vec3.atBottomCenterOf(gate[0].west(2)));
                    test.assertTrue(level.isVillage(player.blockPosition()), "站的地方不算村子");
                    clear(level, player.position());
                    var log = RumorPapers.Log.get(level.getServer());
                    var papers1 = StoryFabric.papers;

                    // 选了路、账上没有一笔：没名气，不刷。
                    var quiet = RumorRules.renown(StoryChat.wuxia.records.read(player).orElseThrow());
                    test.assertTrue(quiet.fame() == 0, "刚选路就有了名气 " + quiet);
                    test.assertTrue(force(papers1, player, log, random).isEmpty(), "没名气也刷了传言纸");

                    // 名满江湖：在村子里、视线外、离本人不远不近的地上刷一张，写的是本人。
                    StoryChat.wuxia.records.change(player, (journey, day) -> Optional.of(famous(journey)));
                    var renown = RumorRules.renown(StoryChat.wuxia.records.read(player).orElseThrow());
                    test.assertTrue(renown.fame() == 2, "五案善行还没名满江湖 " + renown);
                    var first = force(papers1, player, log, random);
                    test.assertTrue(first.isPresent(), "有名气在村子里也没刷出传言纸");
                    var paper = first.get();
                    papers.add(paper);
                    var spot = paper.blockPosition();
                    test.assertTrue(level.isVillage(spot), "纸刷在了村子外 " + spot);
                    double distance = Math.sqrt(spot.distToCenterSqr(player.getX(), spot.getY() + 0.5,
                            player.getZ()));
                    test.assertTrue(distance >= RumorPapers.NEAR - 1 && distance <= RumorPapers.FAR + 1,
                            "纸离本人太近或太远 " + distance);
                    test.assertTrue(RumorPapers.hidden(player, spot), "纸刷在了本人眼前");
                    test.assertTrue(RumorPapers.subject(paper.getItem()).equals(Optional.of(player.getUUID())),
                            "纸上写的不是本人");
                    expectPoolWords(test, paper);

                    // 同城上限：名满江湖时同时最多两张，再怎么掷也不刷第三张。
                    for (int i = 0; i < Cadence.FAMOUS.perTown
                            && RumorPapers.lying(level, player.position()) < Cadence.FAMOUS.perTown; i++) {
                        force(papers1, player, log, random).ifPresent(papers::add);
                    }
                    test.assertTrue(RumorPapers.lying(level, player.position()) == Cadence.FAMOUS.perTown,
                            "名满江湖时同城刷不满两张");
                    test.assertTrue(force(papers1, player, log, random).isEmpty(), "同城超过上限还在刷");

                    // 冷却：纸都没了、但刚刷过，冷却里不刷。
                    clear(level, player.position());
                    log.spawned(player.getUUID(), level.getGameTime());
                    for (int i = 0; i < TRIES; i++) {
                        test.assertTrue(papers1.tick(player, random).isEmpty(), "冷却里又刷了传言纸");
                    }

                    // 村子外：冷却清掉也不刷。
                    var outside = gate[0].offset(OUT_OF_TOWN, 0, 0);
                    new RoadScene(player).ground(outside);
                    test.assertTrue(!level.isVillage(player.blockPosition()), "四百格外还算村子");
                    test.assertTrue(force(papers1, player, log, random).isEmpty(), "村子外刷了传言纸");
                    player.setPos(Vec3.atBottomCenterOf(gate[0].west(2)));
                    level.getChunkSource().move(player);
                }))
                .thenExecute(() -> guard(test, () -> {
                    // 走近提示：同一张纸对同一人只提示一次；换一张新纸再提示一次。
                    var player = person.player();
                    var level = player.level();
                    clear(level, player.position());
                    var paper = RumorRules.compose(RumorRules.words(
                            StoryChat.wuxia.records.read(player).orElseThrow(), RumorPapers.seed(player.getUUID())),
                            random).orElseThrow();
                    var near = RumorPapers.place(level, player.blockPosition().east(2),
                            RumorPapers.create(player, paper));
                    RumorPapers.notice(player);
                    RumorPapers.notice(player);
                    RumorPapers.notice(player);
                    test.assertTrue(notices(person) == 1, "同一张纸提示了 " + notices(person) + " 次");
                    test.assertTrue(RumorPapers.noticed(near.getItem()).equals(List.of(player.getStringUUID())),
                            "纸上没记下提示过谁");
                    test.assertTrue(near.getItem().has(DataComponents.WRITTEN_BOOK_CONTENT), "纸不能翻读");
                    near.discard();
                    RumorPapers.place(level, player.blockPosition().west(2), RumorPapers.create(player, paper));
                    RumorPapers.notice(player);
                    test.assertTrue(notices(person) == 2, "新的一张没有提示");
                    clear(level, player.position());
                    person.close();
                }))
                .thenSucceed();
    }

    /** 清掉冷却，一直重掷到刷出一张或者掷满次数；返回刷出的那张。 */
    private static Optional<ItemEntity> force(RumorPapers papers, net.minecraft.server.level.ServerPlayer player,
                                              RumorPapers.Log log, SplittableRandom random) {
        for (int i = 0; i < TRIES; i++) {
            log.forget(player.getUUID());
            var spawned = papers.tick(player, random);
            if (spawned.isPresent()) {
                return spawned;
            }
        }
        return Optional.empty();
    }

    private static void clear(net.minecraft.server.level.ServerLevel level, Vec3 around) {
        level.getEntitiesOfClass(ItemEntity.class, new net.minecraft.world.phys.AABB(around, around)
                .inflate(RumorPapers.TOWN_RADIUS), entity -> entity.getItem().is(RumorPapers.ITEM))
                .forEach(Entity::discard);
    }

    private static long notices(StoryPlayer person) {
        return person.chat().stream().filter(line -> line.getContents() instanceof TranslatableContents text
                && text.getKey().equals(RumorPapers.KEY + "notice")).count();
    }

    /** 纸上存的词、翻开那一页说法里的词，都在褒贬词池里。 */
    private static void expectPoolWords(GameTestHelper test, ItemEntity entity) {
        var paper = RumorPapers.paper(entity.getItem()).orElseThrow();
        for (String word : paper.words()) {
            test.assertTrue(RumorRules.PRAISE.contains(word) || RumorRules.BLAME.contains(word),
                    "纸上的词不在词池里：" + word);
        }
        var content = entity.getItem().get(DataComponents.WRITTEN_BOOK_CONTENT);
        test.assertTrue(content != null && content.pages().size() == 1, "传言纸应只有一页");
        test.assertTrue(content.title().raw().isEmpty() && content.author().isEmpty(),
                "标题或作者在服务端写死了一种语言：" + content.title().raw() + " / " + content.author());
        test.assertTrue(entity.getItem().getHoverName().equals(Component.translatable(RumorPapers.KEY + "paper.title")),
                "显示名不走语言键 " + entity.getItem().getHoverName());
        var lines = new ArrayList<String>();
        entity.getItem().get(DataComponents.LORE).lines().forEach(line -> collect(line, lines));
        test.assertTrue(lines.equals(List.of("book.byAuthor",
                        RumorPapers.KEY + "paper.author." + paper.voice().key, "item.meridian_story.rumor_paper.lore")),
                "说明里的作者和物品说明不对 " + lines);
        var keys = new ArrayList<String>();
        collect(content.pages().getFirst().raw(), keys);
        for (String word : paper.words()) {
            test.assertTrue(keys.contains(RumorPapers.KEY + "word." + word), "页面上没有词 " + word + " " + keys);
        }
    }

    private static void collect(Component component, List<String> keys) {
        if (component.getContents() instanceof TranslatableContents text) {
            keys.add(text.getKey());
            for (Object arg : text.getArgs()) {
                if (arg instanceof Component inner) {
                    collect(inner, keys);
                }
            }
        }
        component.getSiblings().forEach(sibling -> collect(sibling, keys));
    }

    private static void guard(GameTestHelper test, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException error) {
            test.fail(error.toString());
        }
    }
}
