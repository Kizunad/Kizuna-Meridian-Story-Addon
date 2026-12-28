package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.labels;
import static dev.kizuna.meridian.story.fabric.WuxiaHallGameTest.arrive;
import static dev.kizuna.meridian.story.fabric.WuxiaHallGameTest.center;
import static dev.kizuna.meridian.story.fabric.WuxiaHallGameTest.guan;
import static dev.kizuna.meridian.story.fabric.WuxiaHallGameTest.master;
import static dev.kizuna.meridian.story.fabric.WuxiaHallGameTest.spoke;
import static dev.kizuna.meridian.story.fabric.WuxiaHallGameTest.talk;

import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.SectRecord;
import dev.kizuna.meridian.story.server.SectRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItem;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.SignBlockEntity;

/** 白苇馆拜师：递帖收人、逐式教、最后一遍使到他身上不伤他、守式靠架住他一掌、外传排执事、看见他家的剑说一句。 */
public final class SectGameTest {
    private static final int LIMIT = 2400;
    private static final String P = WuxiaRoad.PREFIX;
    private static final String FIRST = "meridian_story:reed_thrust";
    private static final int LANE = 12;
    /** 一次施放连收势至多这么久，再加冷却的余量。 */
    private static final int ROUND = 80;
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static SectRecord record(Visit v) {
        return StoryChat.wuxia.sect.read(v.person.player()).orElseThrow().record();
    }

    private static void morality(Visit v, int morality) {
        StoryChat.wuxia.records.change(v.person.player(), (journey, day) ->
                Optional.of(journey.toBuilder().setMorality(morality).build()));
    }

    private static GameTestSequence inYard(Visit v, int lane) {
        return arrive(v, LANE + lane).thenExecute(() -> {
            v.meet(Path.SWORD);
            v.scene.move(center(v).east(2));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(master(v).isPresent(), "他没到场")));
    }

    private static void give(Visit v, ItemStack stack) {
        v.person.player().setItemInHand(InteractionHand.MAIN_HAND, stack);
    }

    private static void hand(Visit v) {
        var player = v.person.player();
        v.scene.move(guan(v).blockPosition().east());
        player.lookAt(Anchor.EYES, guan(v).getEyePosition());
        UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, guan(v), null);
    }

    private static void pick(Visit v, String option) {
        talk(v);
        var offer = v.latest();
        int index = labels(offer).indexOf(P + option);
        v.expect(index >= 0, "没有这一项 " + option + "：" + labels(offer));
        v.person.choose(offer, index);
    }

    private static void enter(Visit v, SectRecord.Builder record) {
        StoryChat.wuxia.sect.change(v.person.player(), (old, now) ->
                Optional.of(record.setSect(SectRules.BAIWEI).build()));
    }

    /** 站到离他这么远、面朝他。 */
    private static void stand(Visit v, int away) {
        v.scene.move(guan(v).blockPosition().east(away));
        v.person.player().lookAt(Anchor.EYES, guan(v).getEyePosition());
    }

    /** 站好再使一遍。 */
    private static void cast(Visit v, String form, int away) {
        var player = v.person.player();
        stand(v, away);
        var body = TechniqueFabric.service().observe(player.getUUID()).orElseThrow().body();
        var outcome = TechniqueFabric.service().cast(player.getUUID(), CastRequest.newBuilder()
                .setBodyId(body.id().value())
                .setTechnique(TechniqueReference.newBuilder().setId(form).setVersion(1))
                .setCastId(UUID.randomUUID().toString()).build());
        v.expect(outcome.hasBinding(), "施放没受理 " + form + " " + outcome);
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:sect_join")
    public void cardIsTakenOnlyFromSomeoneHeTrusts(GameTestHelper test) {
        // 没上榜也能请教；品德不够帖子不收；够了收帖入门、帖子收走；辞别以后七日内不再收。
        var v = new Visit(test);
        inYard(v, 0).thenExecute(() -> {
            morality(v, SectRules.MORALITY - 1);
            pick(v, SectHouse.ASK);
            v.expect(spoke(v, guan(v), "sect.refuse.morality").isPresent(), "品德不够没说看不准");
            give(v, new ItemStack(SectItems.CARD));
            hand(v);
            v.expect(record(v).getSect().isEmpty() && v.person.player().getMainHandItem().is(SectItems.CARD),
                    "品德不够也收了帖");
            morality(v, SectRules.MORALITY);
            hand(v);
            v.expect(SectRules.member(record(v), SectRules.BAIWEI), "品德够了没收帖：" + record(v));
            v.expect(v.person.player().getMainHandItem().is(SectItems.CARD), "还没递出去，帖子就不在手里了");
        }).thenWaitUntil(() -> test.assertTrue(guan(v).getMainHandItem().is(SectItems.CARD), "帖子没到他手里"))
                .thenExecute(() -> {
            v.expect(v.person.player().getMainHandItem().isEmpty(), "他接过去了，弟子手里还有");
            v.expect(spoke(v, guan(v), "sect.joined.say").isPresent(), "收了帖没说规矩");
        }).thenWaitUntil(() -> test.assertTrue(guan(v).getMainHandItem().isEmpty(), "帖子没收进袖里"))
                .thenWaitUntil(() -> test.assertTrue(!StoryChat.wuxia.hall.house.welcoming(), "礼没行完")).thenExecute(() -> {
            pick(v, SectHouse.LEAVE);
            v.expect(SectRules.member(record(v), SectRules.BAIWEI), "没确认就辞了师门");
            v.person.choose(v.latest(), 0);
            v.expect(record(v).getSect().isEmpty() && record(v).hasLeftDay(), "确认了没辞成");
            give(v, new ItemStack(SectItems.CARD));
            hand(v);
            v.expect(spoke(v, guan(v), "sect.refuse.recent").isPresent() && record(v).getSect().isEmpty(),
                    "刚辞又收了");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:sect_lesson")
    public void aFormIsPractisedThenProvedAgainstHim(GameTestHelper test) {
        // 资质五十，一式练三遍：前两遍完整使完就算；第三遍没碰到他不算，使到他身上才过，他不受伤；过了才教下一式。
        var v = new Visit(test);
        float[] health = new float[1];
        inYard(v, 1).thenExecute(() -> {
            morality(v, SectRules.MORALITY);
            enter(v, SectRecord.newBuilder());
            give(v, new ItemStack(Items.IRON_SWORD));
            pick(v, SectHouse.LEARN);
            v.expect(record(v).getLesson().equals(FIRST) && SectRules.taught(record(v), FIRST)
                    && TechniqueFabric.service().known(v.id).stream()
                            .anyMatch(entry -> entry.technique().getId().equals(FIRST)), "没教第一式：" + record(v));
            v.expect(guan(v).getMainHandItem().is(Items.IRON_SWORD), "教剑他手里没剑");
            health[0] = guan(v).getHealth();
            cast(v, FIRST, 5);
        }).thenWaitUntil(() -> v.expect(record(v).getInsight() == 100, "第一遍没算 " + record(v).getInsight()))
                .thenExecuteAfter(ROUND, () -> cast(v, FIRST, 5))
                .thenWaitUntil(() -> v.expect(record(v).getInsight() == 200, "第二遍没算 " + record(v).getInsight()))
                .thenExecuteAfter(ROUND, () -> cast(v, FIRST, 5))
                .thenExecuteAfter(ROUND, () -> {
                    v.expect(record(v).getPassedCount() == 0, "最后一遍没碰到他也过了");
                    cast(v, FIRST, 1);
                })
                .thenWaitUntil(() -> v.expect(record(v).getPassedList().contains(FIRST), "使到他身上没过"))
                .thenExecute(() -> {
                    v.expect(guan(v).getHealth() == health[0], "喂招伤了他");
                    v.expect(guan(v).getMainHandItem().isEmpty(), "下课没收剑");
                    v.expect(spoke(v, guan(v), "sect.passed.reed_thrust").isPresent(), "过了没点头");
                    pick(v, SectHouse.LEARN);
                    v.expect(record(v).getLesson().equals("meridian_story:wave_lunge"), "没接着教第二式");
                    leak(v);
                    StoryChat.wuxia.hall.house.dismiss(test.getLevel().getServer());
                    v.person.close();
                }).thenSucceed();
    }

    /** 抄本自己读不算外传；别人读了、教给后辈都排上执事；鬼市认得抄本，普通苇间卷不算。 */
    private static void leak(Visit v) {
        var player = v.person.player();
        var copy = SectItems.copy(player, SectHouse.VOLUMES.getFirst()).orElseThrow();
        v.expect(GhostCounter.want(copy).equals(Optional.of(GhostCounter.Want.SECT_COPY)), "鬼市不认抄本");
        v.expect(SectItems.pupil(new ItemStack(copy.getItem())).isEmpty(), "普通苇间卷被当成抄本");
        TechniqueScrollItem.READ.invoker().onRead(player, copy);
        v.expect(record(v).getStewardAt() == 0, "自己读抄本也算外传");
        v.expect(!StoryChat.wuxia.sect.passedOn(player, "meridian_story:reed_cleave"), "没教过的式也算外传");
        v.expect(StoryChat.wuxia.sect.passedOn(player, FIRST) && record(v).getStewardAt() > 0, "教给别人没排执事");
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:sect_channel")
    public void onlyTheChannelsAFormUsesHoldItBack(GameTestHelper test) {
        // 凡人学不用经脉的式不拦；用经脉的式说清哪里没通，通了一条就点出那一条，全是语言键、没有写死的字和数字；
        // 手臂、腿部都通了就教，境界不拦。
        var v = new Visit(test);
        String cleave = "meridian_story:reed_cleave";
        inYard(v, 5).thenExecute(() -> {
            var player = v.person.player();
            morality(v, SectRules.MORALITY);
            for (String form : SectHouse.forms().subList(0, 6)) {
                v.expect(SectHouse.lacking(player, form).isEmpty(), "不用经脉的式也拦 " + form);
            }
            v.expect(SectHouse.lacking(player, SectHouse.GUARD).isEmpty(), "守式不用经脉也拦");
            v.expect(keys(player, cleave).equals(List.of("closed", "closed")), "手臂腿部都没通没说全 " + keys(player, cleave));
            enter(v, SectRecord.newBuilder().addAllPassed(SectHouse.forms().subList(0,
                    SectHouse.forms().indexOf(cleave))).addAllCopies(SectHouse.VOLUMES));
            pick(v, SectHouse.LEARN);
            v.expect(spoke(v, guan(v), "sect.not_ready").isPresent() && record(v).getLesson().isEmpty(),
                    "经脉没通也教了");
            open(player, "left_lung_meridian");
            v.expect(keys(player, cleave).equals(List.of("partial", "closed")), "通了一条没点出来 " + keys(player, cleave));
            open(player, "left_large_intestine_meridian");
            v.expect(keys(player, cleave).equals(List.of("closed")), "手臂够用了还在说 " + keys(player, cleave));
            open(player, "left_stomach_meridian");
            v.expect(SectHouse.lacking(player, cleave).isEmpty(), "要用的都通了还拦");
            pick(v, SectHouse.LEARN);
            v.expect(record(v).getLesson().equals(cleave), "经脉通了没教：" + record(v));
            StoryChat.wuxia.hall.house.dismiss(test.getLevel().getServer());
            v.person.close();
        }).thenSucceed();
    }

    private static void open(net.minecraft.server.level.ServerPlayer player, String meridian) {
        player.level().getServer().getCommands().performPrefixedCommand(
                player.level().getServer().createCommandSourceStack().withSuppressedOutput(),
                "meridian opening complete " + player.getScoreboardName() + " " + meridian);
    }

    /** 拦下这一式的每句话用的是哪个语言键；不是语言键、或中文里写了数字就直接报错。 */
    private static List<String> keys(net.minecraft.server.level.ServerPlayer player, String form) {
        return SectHouse.lacking(player, form).orElse(List.of()).stream().map(line -> {
            if (!(line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents said)
                    || line.getString().matches(".*\\d.*")) {
                throw new IllegalStateException("写死的字或露了数字：" + line.getString());
            }
            return said.getKey().substring(said.getKey().lastIndexOf('.') + 1);
        }).toList();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:sect_guard")
    public void theGuardIsLearnedByStoppingHisPalm(GameTestHelper test) {
        // 守式：头一掌没架，停在身前不伤人、不算；第二掌等他收掌再起架，算一遍；同一课里第三掌再算一遍。
        var v = new Visit(test);
        var house = StoryChat.wuxia.hall.house;
        float[] health = new float[1];
        inYard(v, 2).thenExecute(() -> {
            morality(v, SectRules.MORALITY);
            enter(v, SectRecord.newBuilder().addAllPassed(SectHouse.forms().subList(0,
                    SectHouse.forms().indexOf(SectHouse.GUARD))).addAllCopies(SectHouse.VOLUMES));
            give(v, new ItemStack(Items.IRON_SWORD));
            pick(v, SectHouse.LEARN);
            v.expect(record(v).getLesson().equals(SectHouse.GUARD), "没轮到守式：" + record(v));
            stand(v, 3);
            health[0] = v.person.player().getHealth();
        }).thenWaitUntil(() -> v.expect(spoke(v, guan(v), "sect.palm.closer").isPresent(), "站远了他没叫人近些"))
                .thenExecute(() -> {
                    v.expect(house.palm() == 0, "够不着也推了掌");
                    stand(v, 1);
                }).thenWaitUntil(() -> v.expect(house.palm() > 0, "他没推掌")).thenWaitUntil(() -> v.expect(house.palm() < 0, "头一掌没收"))
                .thenExecute(() -> {
                    v.expect(guan(v).getMainHandItem().isEmpty(), "推掌时他还拿着剑");
                    v.expect(record(v).getInsight() == 0 && v.person.player().getHealth() == health[0],
                            "没架住也算了，或伤了弟子");
                    stand(v, 1);
                })
                .thenWaitUntil(() -> v.expect(house.palm() >= SectHouse.PALM_CHAMBER, "等第二掌收到腰侧"))
                .thenExecute(() -> cast(v, SectHouse.GUARD, 1))
                .thenWaitUntil(() -> v.expect(record(v).getInsight() == 100, "架住一掌没算 " + record(v).getInsight()))
                .thenWaitUntil(() -> v.expect(house.palm() < 0, "第二掌没收")).thenExecute(() -> stand(v, 1))
                .thenWaitUntil(() -> v.expect(house.palm() >= SectHouse.PALM_CHAMBER, "等第三掌收到腰侧"))
                .thenExecute(() -> cast(v, SectHouse.GUARD, 1))
                .thenWaitUntil(() -> v.expect(record(v).getInsight() == 200, "再架一掌没算 " + record(v).getInsight()))
                .thenExecute(() -> {
                    house.dismiss(test.getLevel().getServer());
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:sect_copy")
    public void theCopyIsInHisHandBeforeItIsYours(GameTestHelper test) {
        // 学完上卷：书先在他右手、再到左手，松手才记账、才到弟子背包；递到一半人走开不算给过，回来再说学剑就补上，只给一册。
        var v = new Visit(test);
        String upper = SectHouse.VOLUMES.getFirst();
        inYard(v, 4).thenExecute(() -> {
            morality(v, SectRules.MORALITY);
            enter(v, SectRecord.newBuilder().addAllPassed(TechniqueFabric.service().registry().findVolume(upper)
                    .orElseThrow().getTechniquesList().stream().map(TechniqueReference::getId).toList()));
            pick(v, SectHouse.LEARN);
            v.expect(record(v).getLesson().isEmpty(), "还欠着抄本就教下一式");
        }).thenWaitUntil(() -> v.expect(holds(v, InteractionHand.MAIN_HAND), "右手没拿出抄本"))
                .thenExecute(() -> v.expect(copies(v) == 0 && record(v).getCopiesCount() == 0, "还没递就算给了"))
                .thenWaitUntil(() -> v.expect(holds(v, InteractionHand.OFF_HAND), "没换到左手"))
                .thenExecute(() -> {
                    v.expect(!holds(v, InteractionHand.MAIN_HAND), "两只手各有一册");
                    v.scene.move(guan(v).blockPosition().east((int) SectHouse.NOTICE + 4));
                })
                .thenWaitUntil(() -> v.expect(!holds(v, InteractionHand.OFF_HAND), "人走开了他还举着书"))
                .thenExecuteAfter(SectHouse.COPY_GIVEN, () -> {
                    v.expect(copies(v) == 0 && record(v).getCopiesCount() == 0, "走开了也算给过");
                    stand(v, 2);
                    pick(v, SectHouse.LEARN);
                })
                .thenWaitUntil(() -> v.expect(record(v).getCopiesList().contains(upper), "回来没补上"))
                .thenExecute(() -> {
                    v.expect(copies(v) == 1, "抄本册数 " + copies(v));
                    v.expect(guan(v).getMainHandItem().isEmpty() && guan(v).getOffhandItem().isEmpty(), "给完手里还有书");
                    v.person.close();
                }).thenSucceed();
    }

    private static boolean holds(Visit v, InteractionHand hand) {
        return SectItems.pupil(guan(v).getItemInHand(hand)).isPresent();
    }

    private static int copies(Visit v) {
        var bag = v.person.player().getInventory();
        int count = 0;
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            count += SectItems.pupil(bag.getItem(slot)).isPresent() ? bag.getItem(slot).getCount() : 0;
        }
        return count;
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:sect_seen")
    public void heRemarksOnHisOwnSwordOnceADay(GameTestHelper test) {
        // 外人使苇间剑法他问来路；拜了师、没教到的说不急；同一种话一天只说一回。来路按书查。
        var v = new Visit(test);
        inYard(v, 3).thenExecute(() -> {
            v.expect(SectHouse.origin(FIRST).equals(Optional.of(SectRules.BAIWEI)), "苇间剑谱没写来路");
            v.expect(SectHouse.origin("meridian_story:side_step").isEmpty(), "寻隙剑谱不该有来路");
            TechniqueFabric.service().learn(v.id, FIRST);
            give(v, new ItemStack(Items.IRON_SWORD));
            cast(v, FIRST, 5);
        }).thenWaitUntil(() -> v.expect(spoke(v, guan(v), "sect.seen.stranger").isPresent(), "外人使他家的剑他没问"))
                .thenExecuteAfter(ROUND, () -> {
                    enter(v, SectRecord.newBuilder());
                    cast(v, FIRST, 5);
                })
                .thenWaitUntil(() -> v.expect(spoke(v, guan(v), "sect.seen.early").isPresent(), "没教到的他没说"))
                .thenExecute(v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:sect_rooms")
    public void pupilsRoomIsBuiltOnlyOnFreeGroundAndCanBeSleptIn(GameTestHelper test) {
        // 馆转了向也对得上；地上有玩家的箱子不盖，竹子砍了、草皮变样照盖；盖完没有露出屋顶的竹梢；
        // 夜里村民从门外自己走进去上床，玩家也睡得下另一张。
        var level = test.getLevel();
        var rotation = Rotation.CLOCKWISE_90;
        var origin = new BlockPos(24_000, 120, 24_000);
        var area = SectQuarters.area(origin, rotation);
        var bed = new BlockPos[2];
        var sleeper = new Villager[1];
        var player = new ServerPlayer[1];
        WalkInGround.keep(level, area.getCenter());
        test.startSequence().thenWaitUntil(BackgroundWait.until(test, () -> test.assertTrue(
                level.isPositionEntityTicking(area.getCenter()), "等地面载入"))).thenExecute(() -> {
            SectQuarters.yard(level, origin, rotation).forEach((pos, state) -> level.setBlock(pos, state, QUIET));
            var tip = SectQuarters.at(origin, rotation, new BlockPos(11, 12, 12));
            level.setBlock(tip, Blocks.BAMBOO.defaultBlockState(), QUIET);
            test.assertTrue(SectQuarters.clear(level, origin, rotation), "没动过的院子说有人占着");
            var middle = area.getCenter();
            level.setBlock(middle, Blocks.CHEST.defaultBlockState(), QUIET);
            test.assertTrue(!SectQuarters.clear(level, origin, rotation), "有玩家的箱子还要盖");
            level.setBlock(middle, Blocks.AIR.defaultBlockState(), QUIET);
            level.setBlock(SectQuarters.at(origin, rotation, SectQuarters.CORNER), Blocks.DIRT.defaultBlockState(), QUIET);
            test.assertTrue(SectQuarters.clear(level, origin, rotation), "草皮变成泥土就不盖了");
            SectQuarters.build(level, origin, rotation);
            test.assertTrue(level.getBlockState(tip).isAir(), "屋顶上露出竹梢");
            bed[0] = room(origin, rotation, 1, 1, 2);
            bed[1] = room(origin, rotation, 1, 1, 4);
            for (var at : bed) {
                test.assertTrue(level.getBlockState(at).is(BlockTags.BEDS), "床不在 " + at.toShortString());
            }
            var server = level.getServer();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set midnight");
        }).thenIdle(5).thenExecute(() -> {
            var villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            var door = room(origin, rotation, 10, 1, 3);
            villager.snapTo(door.getX() + 0.5, door.getY(), door.getZ() + 0.5);
            level.addFreshEntity(villager);
            villager.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), bed[0]));
            sleeper[0] = villager;
        }).thenWaitUntil(() -> test.assertTrue(sleeper[0].isSleeping(),
                "村民还没睡下：" + sleeper[0].blockPosition().toShortString())).thenExecute(() -> {
            test.assertTrue(bed[0].equals(sleeper[0].getSleepingPos().orElse(null)), "睡的不是给他的床");
            player[0] = test.makeMockServerPlayerInLevel();
            var side = room(origin, rotation, 2, 1, 3);
            player[0].teleportTo(side.getX() + 0.5, side.getY(), side.getZ() + 0.5);
            var result = player[0].startSleepInBed(bed[1]);
            test.assertTrue(player[0].isSleeping(), "玩家睡不下：" + result);
            player[0].stopSleepInBed(true, true);
            level.getServer().getPlayerList().remove(player[0]);
            sleeper[0].discard();
        }).thenSucceed();
    }

    /** 十个区块的视距。 */
    private static final double SIGHT = 160;

    @GameTest(environment = "meridian_story_test:sect_rooms")
    public void lookingForWatchersNeverLoadsChunks(GameTestHelper test) {
        // 看弟子房有没有人看得见：近处面朝着的算，背对着的不算；远处的人、中间有没载入的区块，都不许为此去载入。
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        var near = net.minecraft.world.phys.Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(1, 2, 4)));
        player.snapTo(near.x, near.y, near.z, -90, 0);
        var box = new net.minecraft.world.phys.AABB(test.absolutePos(new BlockPos(6, 3, 4)));
        test.assertTrue(SectQuarters.seen(level, box, 1, SIGHT), "面朝着、中间没东西挡，却说看不见");
        player.snapTo(near.x, near.y, near.z, 90, 0);
        test.assertTrue(!SectQuarters.seen(level, box, 1, SIGHT), "背对着也算看得见");
        // 一片从没去过的地方，高过地形，朝东看过去一路是空的。
        var eye = new BlockPos(-52_000, 250, 52_000);
        player.snapTo(eye.getX() + 0.5, eye.getY(), eye.getZ() + 0.5, -90, 0);
        for (int away : new int[] {80, 1000}) {
            var middle = eye.east(away / 2);
            test.assertTrue(!chunk(level, middle), "前提不成立：中间已经载入了 " + away);
            test.assertTrue(!SectQuarters.seen(level, new net.minecraft.world.phys.AABB(eye.east(away)), 24, SIGHT),
                    "没载入的地方也说看得见 " + away);
            test.assertTrue(!chunk(level, middle), "为了看一眼把区块载入了 " + away);
        }
        level.getServer().getPlayerList().remove(player);
        test.succeed();
    }

    private static boolean chunk(net.minecraft.server.level.ServerLevel level, BlockPos at) {
        return level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) != null;
    }

    @GameTest(environment = "meridian_story_test:sect_rooms")
    public void bedsAndPlatesFollowTheRoster(GameTestHelper test) {
        // 两张床按入门先后分，第三个人没有；头一个辞别，床给第三个人。名牌只摘写着他名字的那块。
        var quarters = new SectQuarters();
        var ids = java.util.stream.Stream.generate(UUID::randomUUID).limit(3).toList();
        for (int i = 0; i < ids.size(); i++) {
            quarters.sync(ids.get(i), "p" + i, true);
            quarters.sync(ids.get(i), "p" + i, true);
        }
        test.assertTrue(quarters.pupil(ids.get(1)).orElseThrow().bed() == 1
                && quarters.pupil(ids.get(2)).orElseThrow().bed() == -1
                && quarters.pupil(ids.get(2)).orElseThrow().plate() == 2, "床和名牌没按先后分");
        quarters.sync(ids.get(0), "p0", false);
        var tag = SectQuarters.CODEC.encodeStart(NbtOps.INSTANCE, quarters).getOrThrow();
        var back = SectQuarters.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        test.assertTrue(back.pupil(ids.get(0)).isEmpty() && back.pupil(ids.get(2)).orElseThrow().bed() == 0,
                "空出来的床没给下一个人");
        var level = test.getLevel();
        var at = test.absolutePos(new BlockPos(2, 3, 2));
        test.assertTrue(SectQuarters.hang(level, at, Direction.EAST, "p1")
                && !SectQuarters.hang(level, at, Direction.EAST, "p2"), "名牌没挂上，或挂在了别人的牌上");
        SectQuarters.takeDown(level, at, "p2");
        test.assertTrue(level.getBlockEntity(at) instanceof SignBlockEntity sign
                && sign.getFrontText().getMessage(1, false).getString().equals("p1"), "摘错了别人的名牌");
        SectQuarters.takeDown(level, at, "p1");
        test.assertTrue(level.getBlockState(at).isAir(), "名牌没摘下来");
        test.succeed();
    }

    @GameTest(maxTicks = 1200, environment = "meridian_story_test:sect_rooms")
    public void heWalksToTheWallHangsThePlateAndWalksBack(GameTestHelper test) {
        // 从岗位走到墙前站住，手到的那一刻牌子才上墙，挂完走回岗位；走的时候算离岗。
        var level = test.getLevel();
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                test.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        for (int y = 2; y < 5; y++) {
            test.setBlock(new BlockPos(0, y, 4), Blocks.SPRUCE_PLANKS);
        }
        var post = test.absolutePos(new BlockPos(6, 2, 4));
        var at = test.absolutePos(new BlockPos(1, 3, 4));
        var due = new SectQuarters.Due(UUID.randomUUID(), at, Direction.EAST);
        var plates = new SectPlates();
        var hungAt = new double[] {-1};
        var master = dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.arrive(level, post, UUID.randomUUID(),
                net.minecraft.network.chat.Component.literal("挂牌的人")).orElseThrow();
        dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.halt(master);
        var roster = new SectPlates.Roster() {
            @Override
            public Optional<SectQuarters.Due> waiting(net.minecraft.server.level.ServerLevel where) {
                return hungAt[0] < 0 ? Optional.of(due) : Optional.empty();
            }

            @Override
            public void hangFor(net.minecraft.server.level.ServerLevel where, UUID pupil) {
                hungAt[0] = master.position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(at.below()));
                SectQuarters.hang(where, at, due.facing(), "p0");
            }
        };
        var held = new boolean[1];
        test.onEachTick(() -> {
            plates.tick(master, post, roster);
            held[0] |= hungAt[0] < 0 && master.getMainHandItem().is(net.minecraft.world.item.Items.SPRUCE_SIGN);
        });
        test.startSequence().thenIdle(5).thenExecute(() -> {
            plates.offer(master, roster);
            test.assertTrue(plates.away(), "有牌要挂他没动身");
        }).thenWaitUntil(() -> test.assertTrue(hungAt[0] >= 0,
                "牌子没挂上，人在 " + test.relativeVec(master.position()) + (plates.away() ? "" : "，已经回来了"))).thenExecute(() -> {
            test.assertTrue(held[0] && master.getMainHandItem().isEmpty(), "牌子该先在手里、挂上就不在了");
            test.assertTrue(hungAt[0] < 1.1, "离墙太远就挂上了 " + hungAt[0]);
            test.assertTrue(level.getBlockState(at).is(Blocks.SPRUCE_WALL_SIGN), "墙上没有牌子");
        }).thenWaitUntil(() -> test.assertTrue(!plates.away(), "挂完没回来")).thenExecute(() -> {
            test.assertTrue(post.closerToCenterThan(master.position(), 1.6), "没回到岗位 " + master.position());
            test.assertTrue(master.isNoAi(), "回来以后没站住");
            master.discard();
        }).thenSucceed();
    }

    private static BlockPos room(BlockPos origin, Rotation rotation, int x, int y, int z) {
        return SectQuarters.at(origin, rotation, SectQuarters.CORNER.offset(x, y, z));
    }
}
