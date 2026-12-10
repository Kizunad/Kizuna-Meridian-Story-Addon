package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadTravel;
import dev.kizuna.meridian.story.server.StoryProgress;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;

/**
 * 来客登记（{@link StoryCast}）和场合「夜里的篝火」（{@link NightCampfire}）：错数据当场拒；入夜在野外宿地火边坐满半分钟，
 * 按几率抽一位从暗处走来坐下、记一次见面；间隔天数没到的不抽。剧情这边的测试来客借池里的皮，只为验流程。
 */
public final class NightCampfireGameTest {
    private static final int SECOND = LoneStarRoad.SECOND;
    private static final int AWAY = 160;
    /** 比这条测试里会问到的任何一夜都晚。 */
    private static final int FAR_NIGHTS = 1000;
    static final String WANDERER = "meridian_story_test:wanderer";
    static final String RESTING = "meridian_story_test:resting";

    static void register() {
        var groups = List.of(new StoryCast.Group(1, 2), new StoryCast.Group(3, 1));
        StoryCast.walkOn(new StoryCast.WalkOn(WANDERER, "story.meridian_story_test.wanderer", "fisherman", "男", "老",
                List.of(new StoryCast.Occasion(StoryCast.NIGHT_CAMPFIRE, 100, 0, "story.meridian_story_test.wanderer",
                        groups)), 0, List.of(), StoryCast.Actions.NONE));
        StoryCast.walkOn(new StoryCast.WalkOn(RESTING, "story.meridian_story_test.resting", "hunter", "男", "壮",
                List.of(new StoryCast.Occasion(StoryCast.NIGHT_CAMPFIRE, 100, 3, "story.meridian_story_test.resting",
                        groups)), 0, List.of(), StoryCast.Actions.NONE));
    }

    @GameTest
    public void walkOnRejectsBadDataAndGroupsVisits(GameTestHelper test) {
        // 只用不进场合抽签的 ID 查错数据，不和下面那条自然抽签抢测试来客。
        var probe = "meridian_story_test:checker";
        StoryCast.walkOn(new StoryCast.WalkOn(probe, "x.name", "fisherman", "男", "老", List.of(
                new StoryCast.Occasion(StoryCast.NIGHT_CAMPFIRE, 1, 0, "story.meridian_story_test.wanderer",
                        List.of(new StoryCast.Group(1, 2), new StoryCast.Group(3, 1)))), 0, List.of(), StoryCast.Actions.NONE));
        var groups = List.of(new StoryCast.Group(1, 1));
        var good = new StoryCast.Occasion(StoryCast.NIGHT_CAMPFIRE, 10, 0, "x.lines", groups);
        record Bad(String why, StoryCast.WalkOn entry) { }
        for (var bad : List.of(
                new Bad("皮肤没登记", new StoryCast.WalkOn("t:a", "x.name", "nobody_skin", "男", "壮", List.of(good), 0,
                        List.of(), StoryCast.Actions.NONE)),
                new Bad("场合不认得", new StoryCast.WalkOn("t:b", "x.name", "fisherman", "男", "壮", List.of(
                        new StoryCast.Occasion("meridian_story:nowhere", 10, 0, "x", groups)), 0, List.of(), StoryCast.Actions.NONE)),
                new Bad("几率出界", new StoryCast.WalkOn("t:c", "x.name", "fisherman", "男", "壮", List.of(
                        new StoryCast.Occasion(StoryCast.NIGHT_CAMPFIRE, 0, 0, "x", groups)), 0, List.of(), StoryCast.Actions.NONE)),
                new Bad("分组不从 1 起", new StoryCast.WalkOn("t:d", "x.name", "fisherman", "男", "壮", List.of(
                        new StoryCast.Occasion(StoryCast.NIGHT_CAMPFIRE, 10, 0, "x", List.of(new StoryCast.Group(2, 1)))),
                        0, List.of(), StoryCast.Actions.NONE)),
                new Bad("身份不认得", new StoryCast.WalkOn("t:e", "x.name", "fisherman", "male", "壮", List.of(good), 0,
                        List.of(), StoryCast.Actions.NONE)),
                new Bad("动作名不合规", new StoryCast.WalkOn("t:f", "x.name", "fisherman", "男", "壮", List.of(good), 0,
                        List.of(), new StoryCast.Actions("Bad Name", List.of(), List.of(), "", "", "", ""))),
                new Bad("手里的物品没注册", new StoryCast.WalkOn("t:g", "x.name", "fisherman", "男", "壮", List.of(good), 0,
                        List.of(), new StoryCast.Actions("", List.of(), List.of(), "", "", "", "nowhere:no_item"))),
                new Bad("同 ID 换数据", new StoryCast.WalkOn(probe, "x.other", "fisherman", "男", "老", List.of(good), 0,
                        List.of(), StoryCast.Actions.NONE)))) {
            boolean rejected = false;
            try {
                StoryCast.walkOn(bad.entry());
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            test.assertTrue(rejected, bad.why() + " 没被拒");
            test.assertTrue(bad.entry().id().equals(probe) || StoryCast.walkOn(bad.entry().id()).isEmpty(),
                    bad.why() + " 被拒了还登记上");
        }
        var occasion = StoryCast.walkOn(probe).orElseThrow().at(StoryCast.NIGHT_CAMPFIRE).orElseThrow();
        test.assertTrue(occasion.group(1) == 1 && occasion.group(2) == 1 && occasion.group(3) == 2
                && occasion.group(40) == 2, "见面分组算错");
        // 两组：各 arrive、greet、leave、gone，搭话二加一，再加 any 三句。
        test.assertTrue(occasion.keys().size() == 4 * 2 + 3 + 3, "台词键数不对：" + occasion.keys());
        test.assertTrue(occasion.keys().contains("story.meridian_story_test.wanderer.2.talk.1")
                && occasion.keys().contains("story.meridian_story_test.wanderer.any.flee_narr"), "台词键名不对");
        // 角色没绑的照原样；群演池里权重为 0 的来客不进。
        var mob = EntityTypes.VILLAGER.create(test.getLevel(), EntitySpawnReason.COMMAND);
        test.assertTrue(!StoryCast.cast(mob, "meridian_story:escort_cart", "patron"), "没绑的角色被换了");
        test.assertTrue(java.util.stream.LongStream.range(0, 200).noneMatch(n -> StoryCast.extra(
                new java.util.UUID(n * 2654435761L, n), List.of(), null, null).filter(w -> w.id().equals(probe)).isPresent()),
                "权重 0 的进了群演池");
        StoryCast.forget(probe);
        test.succeed();
    }

    /** 这位玩家的见面记录：{@code own} 之外的登记者（整包里的贡献者人物也在册）一律记成「日后才来过」，间隔天数没到，抽不着。 */
    private static Map<String, NightCampfire.Seen> onlyTestGuests(long night, Map<String, NightCampfire.Seen> own) {
        var seen = new java.util.HashMap<>(own);
        StoryCast.at(StoryCast.NIGHT_CAMPFIRE).stream().map(StoryCast.WalkOn::id)
                .filter(id -> !id.equals(RESTING) && !id.equals(WANDERER))
                .forEach(id -> seen.put(id, new NightCampfire.Seen(1, night + FAR_NIGHTS)));
        return Map.copyOf(seen);
    }

    private static RoadTravel road(StoryPlayer owner) {
        return new StoryBodies().read(owner.player()).map(StoryProgress::read).map(Progress::getRoad).orElseThrow();
    }

    /** 没来人时说清卡在哪一条：宿地、火、距离、离出生点远近、村子。 */
    private static String why(StoryPlayer owner) {
        var player = owner.player();
        var road = road(owner);
        if (!road.hasCamp()) {
            return "没有宿地";
        }
        var fire = BlockPos.of(road.getCamp());
        return "火点着 " + net.minecraft.world.level.block.CampfireBlock.isLitCampfire(player.level().getBlockState(fire))
                + "，离火 " + Math.sqrt(player.blockPosition().distSqr(fire))
                + "，在野外 " + LoneStarRoad.outside(player, RoadTravel.getDefaultInstance())
                + "，村里 " + player.level().isVillage(fire)
                + "，路人在 " + (RoadFootman.visitor(player) != null);
    }

    @GameTest(maxTicks = 90 * SECOND)
    public void settledAtNightCampfireDrawsAWalkOn(GameTestHelper test) {
        register();
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.LONE));
        var scene = new RoadScene(owner.player());
        // 选完出身后等剧情第一次跑过这名玩家（孤星批命线开章），宿地才写得进进度。
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.LONE)
                .thenWaitUntil(() -> test.assertTrue(owner.state(FateRoad.LINE).getChapter().equals("reading"),
                        "等待剧情就绪"))
                .thenExecute(() -> {
                    scene.ground(test.absolutePos(BlockPos.ZERO).offset(AWAY, 0, AWAY));
                    NightCampfire.NIGHT_FOR_TESTS.add(owner.player().getUUID());
                    owner.player().setAttached(NightCampfire.SEEN, onlyTestGuests(
                            NightCampfire.night(owner.player().level().getOverworldClockTime()), Map.of()));
                    scene.camp();
                    test.assertTrue(road(owner).hasCamp(), "自己放的篝火没认作宿地");
                })
                .thenWaitUntil(() -> test.assertTrue(StoryCast.visitor(owner.player()).isPresent(),
                        "等火边来人（坐满三十秒抽签）：" + why(owner)))
                .thenExecute(() -> {
                    var mob = StoryCast.visitor(owner.player()).orElseThrow();
                    var who = StoryCast.of(mob).orElseThrow().id();
                    test.assertTrue(who.equals(RESTING) || who.equals(WANDERER), "来的不是测试来客：" + who);
                })
                .thenWaitUntil(() -> test.assertTrue(StoryCast.seen(owner.player(), RESTING)
                        + StoryCast.seen(owner.player(), WANDERER) == 1, "等他坐下记一次见面"))
                .thenExecute(() -> {
                    // 间隔天数：歇着的那位上一夜才来过就不抽他，轮到下一位；隔满三夜再抽他。
                    long night = NightCampfire.night(owner.player().level().getOverworldClockTime());
                    owner.player().setAttached(NightCampfire.SEEN,
                            onlyTestGuests(night, Map.of(RESTING, new NightCampfire.Seen(1, night))));
                    var soon = NightCampfire.pick(owner.player(), night + 1).map(StoryCast.WalkOn::id).orElse("");
                    var later = NightCampfire.pick(owner.player(), night + 3).map(StoryCast.WalkOn::id).orElse("");
                    test.assertTrue(soon.equals(WANDERER) && later.equals(RESTING),
                            "间隔天数没管住：次夜 " + soon + "，三夜后 " + later);
                    owner.close();
                    test.assertTrue(StoryCast.visitor(owner.player()).isEmpty(), "玩家下线来客还在");
                    NightCampfire.NIGHT_FOR_TESTS.remove(owner.player().getUUID());
                    StoryCast.forget(WANDERER);
                    StoryCast.forget(RESTING);
                })
                .thenSucceed();
    }
}
