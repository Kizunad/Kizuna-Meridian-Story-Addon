package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.notables.server.NotableProfile;
import dev.kizuna.meridian.notables.server.Temperament;
import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.server.TechniquePractice;
import dev.kizuna.meridian.technique.server.TechniqueState;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;

/**
 * 入册的人物到场时带着江湖人物账本里的成长：两口村钟各有一组三位当事人，身体各是各的，落的是同一份账本；
 * 剑客的身体接得住账本里五级的剑式和新学成的一式；凡人档的身体学不了要开脉的剑式时那一式跳过，不出错。
 *
 * <p>这里不拨世界日：账本是全世界一份，拨了以后别的用例里的席主也跟着变强。成长以后再到场的整条链在江湖人物仓自己的用例里验。</p>
 */
public final class StoryNotablesGameTest {
    private static final int LIMIT = 2400;
    private static final String BELLS = "meridian_story_test:notables_bells";
    private static final String BLADE = "meridian_story_test:notables_blade";
    private static final int FIRST_LANE = 70;
    private static final int SECOND_LANE = 71;
    private static final String SIDE_STEP = "meridian_story:side_step";
    private static final String GROWN = "meridian_story_test:grown_blade";
    private static final String UNOPENED = "meridian_story_test:unopened_blade";
    private static final int SEASONED = 4;
    private static final int TOP_LEVEL = 5;

    @GameTest(maxTicks = LIMIT, environment = BELLS)
    public void twoBellsHoldDifferentBodiesOfTheSameThreeNotables(GameTestHelper test) {
        // 两名玩家各到一口钟前点钟：两边各站齐三位，贺灯草、叶停桨、账房各有两具身体，各自带着同一个人物键的账本。
        var first = new Visit(test);
        var second = new Visit(test);
        var firstReady = new AtomicBoolean();
        first.arrive(FIRST_LANE).thenExecute(() -> first.scene.ringBell())
                .thenWaitUntil(() -> first.expect(first.scene.assembled(), "第一口钟边三人没有站齐"))
                .thenExecute(() -> firstReady.set(true));
        second.arrive(SECOND_LANE).thenExecute(() -> second.scene.ringBell())
                .thenWaitUntil(() -> second.expect(second.scene.assembled(), "第二口钟边三人没有站齐"))
                .thenWaitUntil(() -> test.assertTrue(firstReady.get(), "等第一口钟"))
                .thenExecute(() -> {
                    for (Contact contact : Contact.values()) {
                        Mob here = first.scene.actor(contact);
                        Mob there = second.scene.actor(contact);
                        var key = Optional.of(StoryNotables.key(contact.key));
                        test.assertTrue(!here.getUUID().equals(there.getUUID()), "两口钟的 " + contact.key + " 是同一具身体");
                        test.assertTrue(Notables.embodied(here).equals(key), "第一口钟的 " + contact.key + " 到场没带上账本");
                        test.assertTrue(Notables.embodied(there).equals(key), "第二口钟的 " + contact.key + " 到场没带上账本");
                    }
                    first.person.close();
                    second.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = BLADE)
    public void aSwordsmanBodyTakesFifthLevelFormsFromTheLedger(GameTestHelper test) {
        // 账本里顿剑直刺、撤步回撩都到五级，错步避锋刚学成：落到真炁剑客（费听潮那种身体）上，
        // 两式经验是五级门槛 4,200、打击倍率 1.22，错步避锋已经学会、经验为零。
        Notables.register(new NotableProfile(GROWN, NotableProfile.KEEN, Temperament.YIELDING,
                Map.of(WuxiaRiver.THRUST, TOP_LEVEL, WuxiaRiver.LIFT, TOP_LEVEL, SIDE_STEP, 1), List.of()));
        BlockPos floor = new BlockPos(1, 1, 1);
        test.setBlock(floor, Blocks.STONE);
        var form = new HumanoidVisitors.Guest<>(RivalSwordsman.type(), HumanoidTier.TRUE_QI);
        Mob swordsman = HumanoidVisitors.arrive(test.getLevel(), test.absolutePos(floor.above()), UUID.randomUUID(),
                Component.literal("剑客"), form).orElseThrow();
        List<String> born = TechniqueFabric.service().known(swordsman.getUUID()).stream()
                .map(entry -> entry.technique().getId())
                .toList();
        test.assertTrue(!born.contains(WuxiaRiver.THRUST) && !born.contains(SIDE_STEP), "剑客生来就会这几式 " + born);
        test.assertTrue(Notables.embody(swordsman, GROWN), "没落成");
        for (String sword : List.of(WuxiaRiver.THRUST, WuxiaRiver.LIFT)) {
            long experience = PracticeGameTest.experience(swordsman, sword);
            test.assertTrue(experience == 4_200, sword + " 的经验应当是五级门槛 4200，实际 " + experience);
            double multiplier = multiplier(swordsman, sword);
            test.assertTrue(multiplier == 1.22, sword + " 的打击倍率应当是 1.22，实际 " + multiplier);
        }
        // 没学会的式读出来的经验也是零，所以先核「学会了」，再核经验。
        test.assertTrue(knows(swordsman, SIDE_STEP), "错步避锋没学上去");
        long step = PracticeGameTest.experience(swordsman, SIDE_STEP);
        test.assertTrue(step == 0, "错步避锋应当刚学会、经验为零，实际 " + step);
        swordsman.discard();
        test.succeed();
    }

    @GameTest(maxTicks = LIMIT, environment = BLADE)
    public void aMortalBodySkipsTheSwordFormThatNeedsOpenMeridians(GameTestHelper test) {
        // 账本里顿剑直刺到四级，这一式要开了脉才能学；凡人档的剑客一条脉都没开：
        // 落的时候不出错、仍然算落成，这一式没有学上去，查得到他是哪位人物；再落一次也一样。
        Notables.register(new NotableProfile(UNOPENED, NotableProfile.KEEN, Temperament.YIELDING,
                Map.of(WuxiaRiver.THRUST, SEASONED), List.of()));
        BlockPos floor = new BlockPos(1, 1, 1);
        test.setBlock(floor, Blocks.STONE);
        var form = new HumanoidVisitors.Guest<>(RivalSwordsman.type(), HumanoidTier.MORTAL);
        Mob mortal = HumanoidVisitors.arrive(test.getLevel(), test.absolutePos(floor.above()), UUID.randomUUID(),
                Component.literal("没开脉的剑客"), form).orElseThrow();
        test.assertTrue(!knows(mortal, WuxiaRiver.THRUST), "凡人档的剑客生来就会顿剑直刺，用例什么都没验");
        test.assertTrue(Notables.embody(mortal, UNOPENED), "有一式学不了，整个人就没落成");
        test.assertTrue(!knows(mortal, WuxiaRiver.THRUST), "没开脉的身体却学会了要开脉的式");
        test.assertTrue(Notables.embodied(mortal).equals(Optional.of(UNOPENED)), "落成以后查不到是哪位人物");
        test.assertTrue(Notables.embody(mortal, UNOPENED), "再落一次没成");
        mortal.discard();
        test.succeed();
    }

    private static boolean knows(Mob mob, String form) {
        return TechniqueFabric.service().known(mob.getUUID()).stream()
                .anyMatch(entry -> entry.technique().getId().equals(form));
    }

    private static double multiplier(Mob mob, String form) {
        // 照功法库的读数：这具身体此刻使这一式的练招倍率。
        var service = TechniqueFabric.service();
        var reference = TechniqueReference.newBuilder().setId(form).setVersion(1).build();
        var definition = service.registry().find(reference).orElseThrow();
        var progress = TechniqueState.read(service.observe(mob.getUUID()).orElseThrow().body());
        return TechniquePractice.standing(progress, definition).orElseThrow().multiplier();
    }
}
