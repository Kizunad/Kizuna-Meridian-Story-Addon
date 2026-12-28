package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.notables.protocol.pb.NotableMessages.Event;
import dev.kizuna.meridian.notables.server.NotableMood;
import dev.kizuna.meridian.notables.server.NotableProfile;
import dev.kizuna.meridian.notables.server.Temperament;
import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.server.JianghuGreeting.Line;
import dev.kizuna.meridian.story.server.JianghuRumors;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.server.TechniquePractice;
import dev.kizuna.meridian.technique.server.TechniqueState;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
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
    private static final String COLD = "meridian_story_test:notables_cold";
    private static final String RUMOR = "meridian_story_test:notables_rumor";
    private static final String NEWS = "meridian_story_test:notables_news";
    private static final String CLIPS = "meridian_story_test:notables_clips";
    private static final int COLD_LANE = 73;
    private static final int RUMOR_LANE = 74;
    private static final int NEWS_LANE = 75;
    private static final String TEXT = "story.meridian_story.";
    private static final String CLOUD_CLEAVER = "meridian_story:cloud_cleaver";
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
    public void aMortalBodyLearnsTheSwordFormWithoutOpenMeridians(GameTestHelper test) {
        // 账本里顿剑直刺到四级；学式不查经脉，凡人档的剑客一条脉都没开也照样学上；
        // 落成后查得到他是哪位人物；再落一次也一样。
        Notables.register(new NotableProfile(UNOPENED, NotableProfile.KEEN, Temperament.YIELDING,
                Map.of(WuxiaRiver.THRUST, SEASONED), List.of()));
        BlockPos floor = new BlockPos(1, 1, 1);
        test.setBlock(floor, Blocks.STONE);
        var form = new HumanoidVisitors.Guest<>(RivalSwordsman.type(), HumanoidTier.MORTAL);
        Mob mortal = HumanoidVisitors.arrive(test.getLevel(), test.absolutePos(floor.above()), UUID.randomUUID(),
                Component.literal("没开脉的剑客"), form).orElseThrow();
        test.assertTrue(!knows(mortal, WuxiaRiver.THRUST), "凡人档的剑客生来就会顿剑直刺，用例什么都没验");
        test.assertTrue(Notables.embody(mortal, UNOPENED), "凡人档的剑客没落成");
        test.assertTrue(knows(mortal, WuxiaRiver.THRUST), "学式不查经脉，没开脉的身体也该学会顿剑直刺");
        test.assertTrue(Notables.embodied(mortal).equals(Optional.of(UNOPENED)), "落成以后查不到是哪位人物");
        test.assertTrue(Notables.embody(mortal, UNOPENED), "再落一次没成");
        mortal.discard();
        test.succeed();
    }

    @GameTest(maxTicks = LIMIT, environment = COLD)
    public void aPlayerWhoSpoiledHisBoutHearsItFirstAndOnlyOnceADay(GameTestHelper test) {
        // 这名玩家搅过贺灯草的场（好感 −20）：头一回找他说话，他先说「有疙瘩」那句，再接平常的话；
        // 同一天再找他，这句不重说。别的玩家的账不受影响。
        var v = new Visit(test);
        var server = test.getLevel().getServer();
        String he = Master.HE_DENGCAO.key;
        v.arrive(COLD_LANE).thenExecute(() -> {
            test.assertTrue(Notables.disrupted(server, StoryNotables.key(he), v.id), "搅场没记上");
            v.expect(StoryNotables.manner(server, he, v.id).equals(Optional.of(Line.COLD)),
                    "搅过场的人该先听到有疙瘩那句 " + StoryNotables.manner(server, he, v.id));
            v.expect(!StoryNotables.manner(server, he, UUID.randomUUID()).equals(Optional.of(Line.COLD)),
                    "没搅过场的人也听到了有疙瘩那句");
            v.meet(Path.SWORD);
            Mob fighter = v.scene.actor(Contact.FIGHTER);
            v.expect(bubbles(v, fighter, "notable." + he + ".cold") == 1, "头一回见面他没先说有疙瘩那句，或者说了不止一回："
                    + bubbles(v, fighter, "notable." + he + ".cold"));
            v.scene.talk(Contact.FIGHTER);
            v.expect(bubbles(v, fighter, "notable." + he + ".cold") == 1, "同一天再见面他把那句又说了一遍");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = RUMOR)
    public void theBellPassesOnWhatTheLedgerRemembers(GameTestHelper test) {
        // 账本里近来有事（这里给姜照砚记一笔被人搅场）：选过取向的人点钟，状态行后面多出传闻，至多两条；
        // 每一条说的都是账本里真有的事，说的是入册的人，用的是这一类事写了的说法。别的用例同时在记事，所以不钉是哪一条。
        var v = new Visit(test);
        var server = test.getLevel().getServer();
        v.arrive(RUMOR_LANE).thenExecute(() -> {
            test.assertTrue(Notables.disrupted(server, StoryNotables.key(Master.JIANG_ZHAOYAN.key), UUID.randomUUID()),
                    "搅场没记上");
            v.meet(Path.KIN);
            v.scene.ringBell();
            var rumors = v.person.chat().stream()
                    .filter(message -> message.getContents() instanceof TranslatableContents text
                            && text.getKey().startsWith(TEXT + "wuxia.rumor."))
                    .map(message -> (TranslatableContents) message.getContents()).toList();
            v.expect(!rumors.isEmpty() && rumors.size() <= JianghuRumors.LIMIT, "账本里有事，点钟听到的传闻条数是 "
                    + rumors.size());
            var expected = StoryNotables.rumors(server).stream()
                    .map(rumor -> (TranslatableContents) rumor.getContents()).toList();
            v.expect(rumors.equals(expected), "点钟听到的和今天该传的不是同几条 " + rumors + " / " + expected);
            for (TranslatableContents rumor : rumors) {
                String[] parts = rumor.getKey().substring((TEXT + "wuxia.rumor.").length()).split("\\.");
                var kind = JianghuRumors.Kind.valueOf(parts[0].toUpperCase(java.util.Locale.ROOT));
                int variant = Integer.parseInt(parts[parts.length - 1]);
                v.expect(variant >= 1 && variant <= kind.variants, "这一类事没有第 " + variant + " 种说法 " + rumor.getKey());
                var who = StoryNotables.CAST.stream()
                        .filter(character -> StoryNotables.name(character).equals(rumor.getArgs()[0])).findFirst();
                v.expect(who.isPresent(), "传闻说的不是入册的人 " + rumor);
                v.expect(Notables.recent(server, StoryNotables.key(who.get()), JianghuRumors.FRESH_DAYS).stream()
                        .anyMatch(event -> event.getKind() == Event.Kind.valueOf(kind.name())),
                        "账本里没有这件事，钟边却在传 " + rumor);
            }
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = NEWS)
    public void aSeatMasterLaidUpShowsOnTheStatusLines(GameTestHelper test) {
        // 关泊声败了一场（这里直接往账本报一笔）：他进养伤，点钟的状态行里多出「榜上近况」，里面有他在养伤这一项。
        var v = new Visit(test);
        var server = test.getLevel().getServer();
        String guan = Master.GUAN_BOSHENG.key;
        v.arrive(NEWS_LANE).thenExecute(() -> {
            test.assertTrue(Notables.defeated(server, StoryNotables.key(guan), UUID.randomUUID()), "败场没记上");
            v.expect(Notables.mood(server, StoryNotables.key(guan)).equals(Optional.of(NotableMood.RESTING)),
                    "败了以后没进养伤");
            v.meet(Path.DEBT);
            v.scene.ringBell();
            int left = Notables.restingLeft(server, StoryNotables.key(guan)).orElse(0);
            v.expect(left > 0, "养伤的人问不出还要养几日");
            var resting = Component.translatable(TEXT + "wuxia.status.news.resting", StoryNotables.name(guan), left);
            var news = v.person.chat().stream()
                    .filter(message -> message.getContents() instanceof TranslatableContents text
                            && text.getKey().equals(TEXT + "wuxia.status.news")).toList();
            v.expect(!news.isEmpty(), "有席主在养伤，状态行里却没有榜上近况");
            v.expect(news.getLast().getSiblings().contains(resting), "榜上近况里没有关泊声在养伤、还要几日 "
                    + news.getLast());
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = CLIPS)
    public void onlyAFormWithItsOwnClipIsPractised(GameTestHelper test) {
        // 练新式只播那一式自己的剪辑，不借别的式的。寻隙三式和陈恪守架各有自己的剪辑（12-06 交付），
        // 认得出来、动作库里也有那一段；云溪下卷的裁云斜劈同样。
        var registry = TechniqueFabric.service().registry();
        var expected = Map.of(
                WuxiaRiver.THRUST, List.of("meridian_story:xunxi_held_thrust", "xunxi_held_thrust"),
                WuxiaRiver.LIFT, List.of("meridian_story:xunxi_back_lift", "xunxi_back_lift"),
                SIDE_STEP, List.of("meridian_story:xunxi_side_step", "xunxi_side_step_left"),
                RivalDuel.GUARD, List.of("meridian_story:rival_guard", "rival_guard"));
        expected.forEach((form, clip) -> {
            var own = StoryPractice.own(registry.findLatest(form).orElseThrow());
            test.assertTrue(own.isPresent() && own.get().getId().equals(clip.get(0)),
                    form + " 有自己的剪辑 " + clip.get(0) + "，没认出来 " + own);
            test.assertTrue(MobAnimationServer.hasAnimation(clip.get(1)), "动作库里没有 " + clip.get(1));
        });
        var cleaver = StoryPractice.own(registry.findLatest(CLOUD_CLEAVER).orElseThrow());
        test.assertTrue(cleaver.isPresent() && cleaver.get().getId().equals("meridian_story:yunxi_cloud_cleaver"),
                "裁云斜劈有自己的剪辑，没认出来 " + cleaver);
        test.assertTrue(MobAnimationServer.hasAnimation("yunxi_cloud_cleaver"), "动作库里没有裁云斜劈这一段");
        test.succeed();
    }

    private static long bubbles(Visit v, Mob actor, String key) {
        var line = Component.translatable(TEXT + key);
        return v.person.packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                .filter(bubble -> bubble.entityId() == actor.getId() && bubble.line().equals(line)).count();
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

    @GameTest(maxTicks = LIMIT)
    public void theBellNamesTheWinner(GameTestHelper test) {
        // 只核一句话怎么说，不往账本里记败场：全世界共用一本账，记了席主就去养伤，别的用例约不到人。
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        FameVisitsGameTest.ready(test, person, 19).thenExecute(() -> {
            var server = test.getLevel().getServer();
            var player = person.player();
            String fei = Master.FEI_TINGCHAO.key;
            var won = told(server, fei, JianghuRumors.Kind.DEFEATED, player.getStringUUID());
            test.assertTrue(won.getKey().equals(TEXT + "wuxia.rumor.defeated.named.1"), "赢了却没点名 " + won.getKey());
            test.assertTrue(won.getArgs()[1].equals(player.getName()), "点的不是赢家的名字 " + won.getArgs()[1]);
            // 有了外号，点名时带上外号。
            test.assertTrue(FameVisitsGameTest.deeds(player, 50, 20, 20, 20), "账没写进去");
            String nickname = StoryFabric.nicknames.of(player).orElseThrow();
            test.assertTrue(told(server, fei, JianghuRumors.Kind.DEFEATED, player.getStringUUID()).getArgs()[1]
                    .toString().contains(Nicknames.KEY + nickname), "点名没带外号");
            // 输给席主的、动手伤人的不点名；这个服务器没见过的人仍说「有人」。
            for (var kind : java.util.List.of(JianghuRumors.Kind.PREVAILED, JianghuRumors.Kind.SLAIN)) {
                test.assertFalse(told(server, fei, kind, player.getStringUUID()).getKey().contains("named"),
                        kind + " 也点了名");
            }
            FameVisitsGameTest.leave(test, person);
        }).thenSucceed();
    }

    private static TranslatableContents told(net.minecraft.server.MinecraftServer server, String master,
                                             JianghuRumors.Kind kind, String other) {
        var rumor = new JianghuRumors.Rumor(new JianghuRumors.Item(master, kind, 1, other), 1);
        return (TranslatableContents) StoryNotables.told(server, rumor).getContents();
    }
}
