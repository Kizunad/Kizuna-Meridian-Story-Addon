package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.api.AccessoryAppearance;
import dev.kizuna.backpack3d.api.WornAccessories;
import dev.kizuna.backpack3d.item.AccessoryItems;
import dev.kizuna.backpack3d.protocol.StackCodec;
import dev.kizuna.backpack3d.protocol.Volumes;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.MoveRequest;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.Placement;
import dev.kizuna.backpack3d.server.PlayerAccount;
import dev.kizuna.backpack3d.server.PlayerStorage;
import dev.kizuna.backpack3d.server.VolumeServer;
import dev.kizuna.backpack3d.service.TransferService;
import dev.kizuna.meridian.origin.fabric.OriginNetworking;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.server.GraveScabbardRules;
import dev.kizuna.meridian.story.server.StoryProgress;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/**
 * 剑鞘（用户 12-07）：本人旧剑收在鞘里、战斗中血到三成以下自动触发一次，十五秒爆发 +25%、恢复 +50%、回三成耐力，
 * 一个在线日冷却，每次扣五分之一耐久；扣到底留 1 点记「将断」，效果过后下一次交手在鞘里崩断成同号断剑。
 * 挂件走 BS3D 正式转移穿上，交手直接调 AFTER_DAMAGE（Healing 接管了原版扣血）。
 */
public final class GraveScabbardGameTest {
    private static final int TIMEOUT = 2400;
    private static final String LAYER = "acc_back_right";
    private static final int SOURCE_SLOT = 9;
    // 几成血（玩家血条是身体 HP 的投影，setHealth 被 Vanilla-Healing 拦下，见 GraveScabbard.testHealthRatio）。
    private static final float LOW = 0.2f;
    private static final float HIGH = 1f;
    private static final BlockPos FOE = new BlockPos(2, 1, 2);
    private static final String MODIFIER_PREFIX = StoryProgress.KEY + "/scabbard/";

    @GameTest(maxTicks = TIMEOUT)
    public void lowHealthInFightTriggersOnceAndCostsAFifth(GameTestHelper test) {
        var owner = keeper(test);
        var sword = new ItemStack[1];
        ready(test, owner).thenExecute(() -> {
            var player = owner.player();
            sword[0] = GraveItems.gift(GraveItems.SWORD, record(owner).getSwordSerial());
            wear(player, sword[0]);
            int max = sword[0].getMaxDamage();
            // 满血挨打不触发。
            GraveScabbard.testHealthRatio(player, HIGH);
            hit(test, player);
            test.assertTrue(sheathed(player).getDamageValue() == 0, "满血也触发了");
            // 残血挨打：触发，扣五分之一耐久，挂上效果和身体修正。
            GraveScabbard.testHealthRatio(player, LOW);
            hit(test, player);
            int cost = GraveScabbardRules.configured().durabilityCost(max);
            test.assertTrue(sheathed(player).getDamageValue() == cost, "触发没扣五分之一：" + sheathed(player).getDamageValue());
            test.assertTrue(player.hasEffect(GraveResolve.EFFECT), "触发没挂状态");
            test.assertTrue(new PhysiqueScene(player).body().getModifiersList().stream()
                    .anyMatch(modifier -> modifier.getId().startsWith(MODIFIER_PREFIX)
                            && modifier.getBurstPeak() == 1.25 && modifier.getRecoveryPeak() == 1.5),
                    "运动肌没挂爆发、恢复倍率");
            test.assertTrue(record(owner).hasScabbardTriggered(), "没记触发时刻");
            test.assertTrue(owner.chat().stream().anyMatch(line -> line.getContents().toString()
                    .contains("story.meridian_story.scabbard.surge")), "触发没有旁白");
            // 同一个在线日里再残血挨打：不再触发。
            player.removeEffect(GraveResolve.EFFECT);
            hit(test, player);
            test.assertTrue(sheathed(player).getDamageValue() == cost, "冷却中又触发了");
            test.assertFalse(player.hasEffect(GraveResolve.EFFECT), "冷却中又挂了状态");
        }).thenExecute(owner::close).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void outOfFightOrForeignSwordDoesNotTrigger(GameTestHelper test) {
        var owner = keeper(test);
        ready(test, owner).thenExecute(() -> {
            var player = owner.player();
            // 别人的剑（剑号不同）收在鞘里：不触发。
            wear(player, GraveItems.gift(GraveItems.SWORD, UUID.randomUUID().toString()));
            GraveScabbard.testHealthRatio(player, LOW);
            hit(test, player);
            test.assertFalse(player.hasEffect(GraveResolve.EFFECT), "别人的旧剑也触发了");
        }).thenExecute(owner::close).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void wornOutSwordSnapsInScabbardAfterTheSurge(GameTestHelper test) {
        var owner = keeper(test);
        var serial = new String[1];
        ready(test, owner).thenExecute(() -> {
            var player = owner.player();
            serial[0] = record(owner).getSwordSerial();
            var sword = GraveItems.gift(GraveItems.SWORD, serial[0]);
            int max = sword.getMaxDamage();
            int cost = GraveScabbardRules.configured().durabilityCost(max);
            sword.setDamageValue(4 * cost);
            // 剩不到两成：鞘里画带裂口的剑柄。
            test.assertTrue(AccessoryAppearance.segments(GraveScabbard.TYPE, List.of(sword))
                    .equals(List.of("sheath", "sword_cracked")), "裂口外观不对");
            wear(player, sword);
            test.assertTrue(GraveScabbard.cracked(player, serial[0]), "鞘里的剑剩不到两成却没算裂口");
            GraveScabbard.testHealthRatio(player, LOW);
            hit(test, player);
            test.assertTrue(sheathed(player).getDamageValue() == max - 1, "第五次没停在剩 1 点");
            test.assertTrue(record(owner).getSwordBreaking(), "没记将断");
            // 效果期间再交手：剑撑着不断。
            hit(test, player);
            test.assertTrue(sheathed(player).is(GraveItems.SWORD), "效果期间剑就断了");
        }).thenExecuteAfter(GraveScabbardRules.configured().durationTicks() + 5, () -> {
            var player = owner.player();
            GraveScabbard.testHealthRatio(player, HIGH);
            hit(test, player);
            var piece = sheathed(player);
            test.assertTrue(GraveItems.bound(piece, GraveItems.BROKEN_SWORD, serial[0]),
                    "效果过后交手没断成同号断剑：" + piece.getItem());
            test.assertFalse(record(owner).getSwordBreaking(), "断了还记着将断");
            test.assertTrue(AccessoryAppearance.segments(GraveScabbard.TYPE, List.of(piece))
                    .equals(List.of("sheath", "broken")), "断剑外观不对");
            test.assertTrue(owner.chat().stream().anyMatch(line -> line.getContents().toString()
                    .contains("story.meridian_story.scabbard.snapped")), "断剑没有旁白");
        }).thenExecute(owner::close).thenSucceed();
    }

    private static StoryPlayer keeper(GameTestHelper test) {
        return StoryPlayer.join(test, StoryPlayer.offered(test, GraveVisits.ORIGIN));
    }

    private static GameTestSequence ready(GameTestHelper test, StoryPlayer owner) {
        return test.startSequence().thenWaitUntil(() -> test.assertTrue(owner.packets()
                .anyMatch(packet -> packet.type().equals(OriginNetworking.OFFER.type())), "等待出身卡"))
                .thenExecute(() -> owner.chooseOrigin(GraveVisits.ORIGIN))
                .thenWaitUntil(() -> test.assertTrue(!record(owner).getSwordSerial().isEmpty(), "等待剑号"))
                .thenExecute(() -> owner.player().setGameMode(GameType.SURVIVAL));
    }

    private static GraveKeeper record(StoryPlayer owner) {
        return StoryProgress.read(new PhysiqueScene(owner.player()).body()).getGrave();
    }

    private static void hit(GameTestHelper test, ServerPlayer player) {
        // 一头僵尸打了玩家一下：AFTER_DAMAGE 是剑鞘认的「交手」。
        LivingEntity foe = test.spawn(EntityTypes.ZOMBIE, FOE);
        var source = player.level().damageSources().mobAttack(foe);
        ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(player, source, 1, 1, false);
        foe.discard();
    }

    private static ItemStack sheathed(ServerPlayer player) {
        return WornAccessories.slots(player).stream().filter(slot -> slot.type().equals(GraveScabbard.TYPE))
                .findFirst().orElseThrow(() -> new IllegalStateException("身上没有剑鞘")).stack();
    }

    /** 剑收进鞘里，鞘走 BS3D 正式转移斜背到右肩后。 */
    private static void wear(ServerPlayer player, ItemStack sword) {
        var scabbard = AccessoryItems.create(GraveScabbard.TYPE);
        AccessoryItems.setContents(scabbard, List.of(sword), player.registryAccess());
        player.getInventory().setItem(SOURCE_SLOT, scabbard);
        var data = ((PlayerStorage) player).bs3d$getInventory();
        var request = MoveRequest.newBuilder().setOperation(UUID.randomUUID().toString())
                .setRevision(data.getRevision()).setPlayerSlot(SOURCE_SLOT)
                .setStackFingerprint(StackCodec.fingerprint(scabbard, player.registryAccess()))
                .setTarget(Volumes.WORN).setWornTarget(Placement.newBuilder().setWearableLayer(LAYER)).build();
        try {
            new TransferService(stack -> VolumeServer.RULES.material(stack).size())
                    .commit(new PlayerAccount(player), request);
        } catch (IOException failure) {
            throw new IllegalStateException("BS3D 保存失败", failure);
        }
    }
}
