package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.FameRules.Visitor;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/**
 * 名声访客的动作接线：24 段剪辑都在 PA 索引里；标签打对；行商的货担按卸担、挑担手势起播后第 38、21 tick 换手；
 * 赏金客掂钱入怀播完往后挪 1.4 px。标签怎么变成动作归 PA-Mobs 的 MobIdlePosesGameTest 管。
 */
public final class FameActsGameTest {
    private static final BlockPos STAND = new BlockPos(1, 1, 1);
    private static final int TIMEOUT = 900;
    private static final double CLOSE = 1.0E-3;
    /**
     * 测试的每刻回调在关卡 tick 里跑，FameActs 在 END_SERVER_TICK 跑：同一刻里测试先看、FameActs 后换手，
     * 所以测试总是晚一刻看见。il 那轮实测起播 7、换手那刻测试记成 46 = 7 + 38 + 1。
     */
    private static final int SEEN_LATE = 1;
    /** 卸完担到开始掸货最多这么久（orch 12-11：不许干站，3 秒以内）。 */
    private static final int STAND_LIMIT = 60;

    @GameTest
    public void everyClipIsInTheIndex(GameTestHelper test) {
        for (String clip : FameActs.clips()) {
            test.assertTrue(MobClipIndex.has(clip), "PA 索引里没有 " + clip);
        }
        test.assertTrue(FameActs.clips().size() == 24, "剪辑不是 24 段：" + FameActs.clips().size());
        test.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void admirerSwapsThePackOnTheClipTicks(GameTestHelper test) {
        Mob peddler = still(test, EntityTypes.VILLAGER);
        FameActs.cast(peddler, Visitor.ADMIRER);
        var farewellWithoutWork = new AtomicBoolean();
        test.assertTrue(peddler.entityTags().contains(FameActs.SKELETON), "没打玩家骨架");
        test.assertTrue(peddler.getMainHandItem().is(FamePack.PACK), "走来时手里没挑担");
        test.assertTrue(started(peddler, FameActs.CARRY) >= 0, "走来时没挂扶担走");
        FameActs.arrive(peddler, Visitor.ADMIRER);
        test.assertTrue(peddler.entityTags().contains(FameActs.IDLE + "fame_admirer"), "到了没摆活计");

        var arrived = new AtomicLong(-1);
        var downAt = new AtomicLong(-1);
        var farewell = new AtomicLong(-1);
        var upAt = new AtomicLong(-1);
        var gone = new AtomicBoolean();
        var left = new AtomicBoolean();
        test.onEachTick(() -> {
            long now = test.getLevel().getGameTime();
            if (arrived.get() < 0) {
                arrived.set(started(peddler, FameActs.gestureClip(Visitor.ADMIRER, "arrive")));
                test.assertTrue(started(peddler, FameActs.CARRY) >= 0, "卸担还没起播，扶担的手先垂下了");
            }
            if (arrived.get() >= 0 && now > arrived.get() + FameActs.CARRY_OVERLAP + SEEN_LATE && !left.get()) {
                test.assertTrue(started(peddler, FameActs.CARRY) < 0, "卸担了还挂着扶担走");
            }
            if (downAt.get() < 0 && FamePack.isDown(peddler)) {
                downAt.set(now);
                test.assertTrue(peddler.getMainHandItem().isEmpty(), "落担后手里还拿着");
            }
            if (downAt.get() >= 0 && !left.get() && !FameActs.busy(peddler)) {
                // 卸完担、回到活计：告辞。
                left.set(true);
                FameActs.leave(peddler, Visitor.ADMIRER, false /* yielded */, mob -> gone.set(true));
            }
            if (left.get() && farewell.get() < 0) {
                farewell.set(started(peddler, FameActs.gestureClip(Visitor.ADMIRER, "farewell")));
                farewellWithoutWork.set(!peddler.entityTags().contains(FameActs.IDLE + "fame_admirer"));
            }
            if (left.get() && upAt.get() < 0 && !FamePack.isDown(peddler)) {
                upAt.set(now);
                test.assertTrue(peddler.getMainHandItem().is(FamePack.PACK), "挑起后手里没货担");
            }
        });
        test.succeedWhen(() -> {
            test.assertTrue(gone.get(), "告辞手势还没播完");
            test.assertTrue(arrived.get() >= 0, "卸担手势没起播");
            test.assertTrue(downAt.get() == arrived.get() + FameActs.ARRIVE_RELEASE + SEEN_LATE,
                    "落担不在卸担第 38 tick：起播 " + arrived.get() + "，落担 " + downAt.get());
            test.assertTrue(farewell.get() >= 0, "挑担作别没起播");
            test.assertTrue(farewellWithoutWork.get(), "挑担作别时活计还摆着，播完会闪回活计");
            test.assertTrue(upAt.get() == farewell.get() + FameActs.FAREWELL_GRAB + SEEN_LATE,
                    "挑起不在作别第 21 tick：起播 " + farewell.get() + "，挑起 " + upAt.get());
            test.assertTrue(started(peddler, FameActs.CARRY) > farewell.get(), "走远时没再挂扶担走");
            test.assertFalse(peddler.entityTags().contains(FameActs.IDLE + "fame_admirer"), "走远前没撤活计");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void bountyHunterStepsBackAfterPocketing(GameTestHelper test) {
        Mob hunter = still(test, EntityTypes.VINDICATOR);
        FameActs.cast(hunter, Visitor.BOUNTY_HUNTER);
        test.assertTrue(hunter.entityTags().contains(FameActs.CALM), "卫道士没打平和待机");
        test.assertTrue(hunter.getMainHandItem().is(TownSabers.STEEL_SABER), "赏金客手里没刀");
        test.assertTrue(hunter.entityTags().contains("meridian_humanoid.react.raise=" + FameActs.HUNTER_RAISE)
                && MobClipIndex.ticks(FameActs.HUNTER_RAISE).isPresent(), "赏金客转敌对没有提刀起架");
        FameActs.arrive(hunter, Visitor.BOUNTY_HUNTER);
        var before = new AtomicReference<Vec3>();
        var gone = new AtomicBoolean();
        var worked = new AtomicLong(-1);
        var arrived = new AtomicLong(-1);
        var pocketed = new AtomicLong(-1);
        var poster = new Span();
        var cash = new Span();
        test.onEachTick(() -> {
            poster.see(test, hunter.getOffhandItem().is(TownBoard.POSTER));
            cash.see(test, net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(
                    hunter.getOffhandItem().getItem()).toString().equals("meridian_currency:cash_string"));
            if (pocketed.get() < 0) {
                pocketed.set(started(hunter, FameActs.gestureClip(Visitor.BOUNTY_HUNTER, "pocket")));
            }
            // 活计循环在手势播完会重新起播：只记头一次。
            if (worked.get() < 0) {
                worked.set(started(hunter, "idle_fame_bounty_hunter"));
            }
            if (arrived.get() < 0) {
                arrived.set(started(hunter, FameActs.gestureClip(Visitor.BOUNTY_HUNTER, "arrive")));
            }
            if (before.get() == null && !FameActs.busy(hunter)
                    && started(hunter, FameActs.gestureClip(Visitor.BOUNTY_HUNTER, "arrive")) >= 0) {
                before.set(hunter.position());
                FameActs.pocket(hunter);
                FameActs.leave(hunter, Visitor.BOUNTY_HUNTER, false /* yielded */, mob -> gone.set(true));
            }
        });
        test.succeedWhen(() -> {
            test.assertTrue(gone.get(), "掂钱、回头一瞥还没播完");
            test.assertTrue(worked.get() >= 0 && worked.get() < arrived.get(),
                    "到场那一下没从活计里起：活计 " + worked.get() + "，到场 " + arrived.get());
            poster.check(test, "榜文", arrived.get(), FameActs.POSTER_SHOW, FameActs.POSTER_STOW);
            cash.check(test, "铜钱串", pocketed.get(), FameActs.CASH_SHOW, FameActs.CASH_STOW);
            test.assertTrue(hunter.getOffhandItem().isEmpty(), "走的时候左手还拿着道具");
            var back = Vec3.directionFromRotation(0, hunter.getYRot()).scale(-FameActs.POCKET_BACK);
            var expected = before.get().add(back.x, 0, back.z);
            test.assertTrue(hunter.position().distanceTo(expected) < CLOSE,
                    "掂钱入怀播完没往后挪 1.4 px：" + before.get() + " → " + hunter.position());
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void admirerGoesStraightToWorkAfterUnloading(GameTestHelper test) {
        // 卸完担不许干站：手势播完 3 秒内要在掸货（走 PA-Mobs 的 work_after_gesture）。
        Mob peddler = still(test, EntityTypes.VILLAGER);
        FameActs.cast(peddler, Visitor.ADMIRER);
        FameActs.arrive(peddler, Visitor.ADMIRER);
        var unloaded = new AtomicLong(-1);
        test.succeedWhen(() -> {
            long arrive = started(peddler, FameActs.gestureClip(Visitor.ADMIRER, "arrive"));
            test.assertTrue(arrive >= 0 || unloaded.get() >= 0, "卸担没起播");
            if (unloaded.get() < 0) {
                unloaded.set(arrive + MobClipIndex.ticks(FameActs.gestureClip(Visitor.ADMIRER, "arrive")).orElseThrow());
            }
            long work = started(peddler, "idle_fame_admirer");
            test.assertTrue(work >= 0, "还没摆上活计");
            test.assertTrue(work - unloaded.get() <= STAND_LIMIT, "卸完担干站了 " + (work - unloaded.get()) + " 刻");
        });
    }

    @GameTest
    public void everyVisitorWearsAnOwnSkin(GameTestHelper test) {
        var skins = new java.util.HashSet<String>();
        for (Visitor visitor : Visitor.values()) {
            Mob guest = still(test, visitor == Visitor.BOUNTY_HUNTER ? EntityTypes.VINDICATOR : EntityTypes.VILLAGER);
            FameActs.cast(guest, visitor);
            String skin = guest.getAttached(StorySkins.SKIN);
            test.assertTrue(skin != null && skins.add(skin), visitor + " 没有自己的皮肤：" + skin);
            String texture = "/assets/meridian_story/textures/entity/npc/" + skin + ".png";
            test.assertTrue(FameActs.class.getResource(texture) != null, "缺贴图 " + texture);
        }
        test.succeed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void posterGoesAwayWhenTheFightStartsMidway(GameTestHelper test) {
        Mob hunter = still(test, EntityTypes.VINDICATOR);
        FameActs.cast(hunter, Visitor.BOUNTY_HUNTER);
        FameActs.arrive(hunter, Visitor.BOUNTY_HUNTER);
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(hunter.getOffhandItem().is(TownBoard.POSTER), "还没亮榜"))
                .thenExecute(() -> {
                    FameActs.unsettle(hunter, Visitor.BOUNTY_HUNTER);
                    test.assertTrue(hunter.getOffhandItem().isEmpty(), "动手了榜文还举着");
                    test.assertTrue(hunter.getMainHandItem().is(TownSabers.STEEL_SABER), "动手时刀没了");
                })
                .thenIdle(FameActs.POSTER_STOW)
                .thenExecute(() -> test.assertTrue(hunter.getOffhandItem().isEmpty(), "动手后又掏出榜文"))
                .thenSucceed();
    }

    /** 左手里某样道具头一次出现和收掉的世界时间。 */
    private static final class Span {
        private long from = -1;
        private long to = -1;

        void see(GameTestHelper test, boolean held) {
            long now = test.getLevel().getGameTime();
            if (held && from < 0) {
                from = now;
            } else if (!held && from >= 0 && to < 0) {
                to = now;
            }
        }

        void check(GameTestHelper test, String what, long start, int show, int stow) {
            test.assertTrue(from == start + show + SEEN_LATE && to == start + stow + SEEN_LATE, what
                    + " 不在第 " + show + "～" + stow + " tick：起播 " + start + "，拿出 " + from + "，收掉 " + to);
        }
    }

    private static Mob still(GameTestHelper test, net.minecraft.world.entity.EntityType<? extends Mob> type) {
        Mob mob = test.spawn(type, STAND);
        mob.setNoAi(true /* noAi */);
        mob.setYRot(0F);
        mob.setYBodyRot(0F);
        mob.setYHeadRot(0F);
        return mob;
    }

    /** 这段剪辑最近一次起播的世界时间；没播过为 -1。 */
    private static long started(Mob mob, String clip) {
        long found = -1;
        for (var request : MobAnimationServer.snapshot(mob)) {
            if (request.hasPlay() && request.getPlay().getAnimationId().equals(clip)) {
                found = Math.max(found, request.getPlay().getStartTick());
            }
        }
        return found;
    }
}
