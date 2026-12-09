package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;

/** 走查 4M（12-04）：孤星线拦路的掠夺者会袖手拳上卷、拿它打人；打死他掉一卷，已经会了的不掉。 */
public final class RoadScrollsGameTest {
    private static final int TIMEOUT = 600;
    private static final int SETTLE = 40;

    @GameTest(maxTicks = TIMEOUT)
    public void roadScoutKnowsTheSleeveFistAndDropsItsScroll(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.LONE));
        var leader = StoryRaidFixture.raider(test, 1, 1, 1);
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.LONE)
                .thenWaitUntil(() -> engaged(test, owner))
                .thenExecute(() -> {
                    test.assertFalse(RoadScrolls.knows(owner.player().getUUID()), "孤星开局就白给了上卷");
                    arrive(test, owner, leader, LoneStarRoad.SCOUT);
                })
                // 出生时可能已经从功法池里学过这一卷（12-09 整仓 ol）：会了不算数，要等到场那一刻的拦路手势也出来。
                .thenWaitUntil(() -> test.assertTrue(RoadScrolls.knows(leader.getUUID())
                                && !StoryPoses.acted(leader).isEmpty(),
                        "拦路散兵到场后不会袖手拳上卷或还没拦路 " + state(owner, leader)))
                .thenExecute(() -> {
                    test.assertTrue(StoryPoses.acted(leader).equals(List.of(RoadScrolls.BLOCK)),
                            "拦路散兵到场没拦路：" + StoryPoses.acted(leader));
                    leader.die(owner.player().damageSources().playerAttack(owner.player()));
                    test.assertTrue(scrolls(test, leader) == 1, "打死拦路散兵没有掉一卷上卷");
                    owner.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void strayLeavesNoScrollForAPlayerWhoKnowsIt(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.LONE));
        var leader = StoryRaidFixture.raider(test, 1, 1, 1);
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.LONE)
                .thenWaitUntil(() -> engaged(test, owner))
                .thenExecute(() -> {
                    TechniqueFabric.service().learn(owner.player().getUUID(), RoadScrolls.VOLUME);
                    arrive(test, owner, leader, FateRoad.STRAY);
                })
                .thenWaitUntil(() -> test.assertTrue(RoadScrolls.knows(leader.getUUID()),
                        "路上的散兵到场后不会袖手拳上卷 " + state(owner, leader)))
                .thenExecuteAfter(SETTLE, () -> {
                    test.assertTrue(StoryPoses.acted(leader).equals(List.of(RoadScrolls.KNUCKLE)),
                            "路上的散兵到场没磕拳：" + StoryPoses.acted(leader));
                    leader.die(owner.player().damageSources().playerAttack(owner.player()));
                    test.assertTrue(scrolls(test, leader) == 0, "已经会了上卷，打死散兵还掉卷");
                    owner.close();
                }).thenSucceed();
    }

    /** 招敌引擎要等身体读到才接上这名玩家；接上以前改记录会被丢掉，之后读档又拿空的那一场盖回来（12-06 整仓 zc）。 */
    private static void engaged(GameTestHelper test, StoryPlayer owner) {
        test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待招敌引擎接上");
    }

    private static void arrive(GameTestHelper test, StoryPlayer owner, Mob leader, String party) {
        StoryRaidFixture.arrive(owner.player(), leader, "", party);
        test.assertTrue(CrisisEncounters.current(owner.player())
                .filter(record -> record.getPending().getLeader().equals(leader.getStringUUID()))
                .isPresent(), "拦路那一场没记上 " + state(owner, leader));
    }

    /** 没教会时看一眼：那一场还挂着没有、头目对不对、他活着到场多久、会几式。 */
    private static String state(StoryPlayer owner, Mob leader) {
        var pending = CrisisEncounters.current(owner.player()).map(record -> record.getPending()).orElse(null);
        String raid = pending == null ? "无招敌记录" : "队伍 " + pending.getParty() + " 到场 " + pending.getArrived()
                + " 头目对得上 " + pending.getLeader().equals(leader.getStringUUID());
        return raid + " 头目活着 " + leader.isAlive() + " 到场刻数 " + leader.tickCount + " 会的式 "
                + TechniqueFabric.service().known(leader.getUUID()).size();
    }

    private static int scrolls(GameTestHelper test, Mob leader) {
        var scroll = BuiltInRegistries.ITEM.getValue(RoadScrolls.SCROLL);
        return test.getLevel().getEntitiesOfClass(ItemEntity.class, leader.getBoundingBox().inflate(2),
                item -> item.getItem().is(scroll)).stream().mapToInt(item -> item.getItem().getCount()).sum();
    }
}
