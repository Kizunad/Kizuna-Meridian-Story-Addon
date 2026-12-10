package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.peddler.PeddlerVisits;
import dev.kizuna.meridian.story.server.MerchantStanding;
import dev.kizuna.meridian.story.server.MerchantStanding.Leaning;
import dev.kizuna.meridian.story.server.MerchantStanding.Tone;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.HashSet;
import java.util.Optional;
import java.util.OptionalInt;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.gossip.GossipType;

/**
 * 声望价码的公开入口读的是本人真实的江湖进度：选过出身的玩家，品德写进身体以后，
 * 侠义在正派店打折、在邪派店被拒；邪极反过来。另核村子口碑从原版村民身上读得出来。
 * 另核行脚货郎开摊第一句按品德段换。
 */
public final class MerchantStandingGameTest {
    private static final int LIMIT = 1200;
    private static final int CHIVALROUS = 75;
    private static final int RUTHLESS = -80;
    private static final int BASE = 100;
    private static final int RADIUS = 16;
    private static final int HERO_GOSSIP = 20;

    private static boolean set(ServerPlayer player, int morality) {
        return StoryChat.wuxia.records.change(player, (journey, day) ->
                Optional.of(journey.toBuilder().setMorality(morality).build()));
    }

    @GameTest(maxTicks = LIMIT)
    public void chivalrousIsFavouredUprightAndRefusedCrookedRuthlessTheReverse(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.records.read(person.player()).isPresent(),
                        "等待剧情进度"))
                .thenExecute(() -> {
                    var player = person.player();
                    test.assertTrue(set(player, CHIVALROUS), "侠义品德没写进身体");
                    test.assertTrue(MerchantStandings.morality(player) == CHIVALROUS,
                            "公开入口读到的品德不对 " + MerchantStandings.morality(player));
                    var upright = MerchantStandings.judge(player, Leaning.UPRIGHT);
                    test.assertTrue(upright.serves() && upright.tone() == Tone.KINDRED
                            && upright.ask(BASE) < BASE, "侠义在正派店没打折 " + upright);
                    var crooked = MerchantStandings.judge(player, Leaning.CROOKED);
                    test.assertTrue(!crooked.serves() && crooked.tone() == Tone.REFUSE, "侠义在邪派店没被拒 " + crooked);

                    test.assertTrue(set(player, RUTHLESS), "邪极品德没写进身体");
                    var shunned = MerchantStandings.judge(player, Leaning.UPRIGHT);
                    test.assertTrue(!shunned.serves(), "邪极在正派店没被拒 " + shunned);
                    var kin = MerchantStandings.judge(player, Leaning.CROOKED);
                    test.assertTrue(kin.serves() && kin.tone() == Tone.KINDRED && kin.ask(BASE) < BASE,
                            "邪极在邪派店没打折 " + kin);
                    var neutral = MerchantStandings.judge(player, Leaning.NEUTRAL);
                    test.assertTrue(neutral.serves() && neutral.ask(BASE) > BASE, "中立店对邪极没加价 " + neutral);
                    person.close();
                }).thenSucceed();
    }

    /** 货郎开摊第一句：五个品德段五句不同的话，中立用他自己那句，中英文都有字。 */
    @GameTest(maxTicks = LIMIT)
    public void peddlerGreetsEachBandDifferently(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(StoryChat.wuxia.records.read(person.player()).isPresent(),
                        "等待剧情进度"))
                .thenExecute(() -> {
                    var player = person.player();
                    var said = new HashSet<String>();
                    for (var band : Band.values()) {
                        if (MerchantStandings.morality(player) != band.floor) {
                            test.assertTrue(set(player, band.floor), band + " 的品德没写进身体");
                        }
                        var line = PeddlerVisits.greeting(player);
                        test.assertTrue(line.getContents() instanceof TranslatableContents text
                                && (band == Band.NEUTRAL ? text.getKey().equals("merchant.meridian_peddler.greeting")
                                : text.getKey().equals(PeddlerGreetings.KEY + band.key)), band + " 的招呼不对 " + line);
                        test.assertTrue(Language.getInstance().has(((TranslatableContents) line.getContents()).getKey()),
                                "招呼没有字 " + line);
                        test.assertTrue(said.add(line.getString()), "两个品德段说同一句 " + line.getString());
                    }
                    person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void villageGossipIsReadFromNearbyVillagers(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test));
        var player = person.player();
        var center = test.absolutePos(new BlockPos(1, 1, 1));
        player.setPos(center.getX(), center.getY(), center.getZ());
        test.assertTrue(MerchantStandings.gossip(player, center, RADIUS).isEmpty(), "附近没有村民也算了口碑");
        var villager = EntityTypes.VILLAGER.create(test.getLevel(), EntitySpawnReason.COMMAND);
        villager.setPos(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
        test.getLevel().addFreshEntity(villager);
        villager.getGossips().add(player.getUUID(), GossipType.MINOR_POSITIVE, HERO_GOSSIP);
        var gossip = MerchantStandings.gossip(player, center, RADIUS);
        test.assertTrue(gossip.isPresent() && gossip.getAsInt() == HERO_GOSSIP, "村民口碑没读出来 " + gossip);
        var verdict = MerchantStandings.judge(player, Leaning.NEUTRAL, gossip, OptionalInt.empty());
        test.assertTrue(verdict.permille() < MerchantStanding.PAR, "好口碑没让价 " + verdict);
        villager.discard();
        person.close();
        test.succeed();
    }
}
