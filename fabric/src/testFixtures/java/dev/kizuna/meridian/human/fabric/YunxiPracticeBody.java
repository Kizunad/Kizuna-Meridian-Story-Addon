package dev.kizuna.meridian.human.fabric;

import dev.kizuna.meridian.core.MeridianOpening;
import dev.kizuna.meridian.core.Qi;
import dev.kizuna.meridian.core.QiInventory;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.BodyActivity;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.QiAccountChange;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.DebugQi;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.DebugQiMode;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.FailureCode;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueHostRequest;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

/** 通过人体宿主的开脉、升境和库存入口准备试剑者。 */
public final class YunxiPracticeBody {
    private static final int TICK_MILLIS = 50;
    private static final double STORED_QI = 100;
    private static final double GAS_DENSITY = 0.1;
    public static final String FOOT = "left_stomach_meridian";
    public static final List<String> HANDS = List.of("left_lung_meridian", "right_large_intestine_meridian");

    private YunxiPracticeBody() { }

    public static void practitioner(ServerPlayer player) {
        // 只开需要的两手一足，其他经脉保持出生状态。
        ascend(player);
        HANDS.forEach(id -> open(player, id));
        open(player, FOOT);
        fill(player);
    }

    public static void ascend(ServerPlayer player) {
        HumanTechniqueHost.state().find(player.getUUID()).ascend(now(player));
    }

    public static void open(ServerPlayer player, String meridian) {
        var body = HumanTechniqueHost.state().find(player.getUUID());
        if (body.completeOpening(now(player), meridian) != FailureCode.FAILURE_CODE_UNSPECIFIED) {
            throw new IllegalStateException("未能开脉 " + meridian);
        }
    }

    public static void openAll(ServerPlayer player, List<String> meridians) {
        // 内功式要开本行两经；试剑者已开的（如土行的左胃经）跳过，不重复开。
        var body = HumanTechniqueHost.state().find(player.getUUID());
        for (String id : meridians) {
            boolean opened = body.snapshot().meridianStates().stream()
                    .anyMatch(m -> m.id().value().equals(id) && m.opening().stage() == MeridianOpening.Stage.OPENED);
            if (!opened) {
                open(player, id);
            }
        }
    }

    public static void empty(ServerPlayer player) {
        inventory(player, 0);
    }

    public static void fill(ServerPlayer player) {
        inventory(player, STORED_QI);
    }

    public static void attune(ServerPlayer player, List<String> meridians, Qi.QiAttribute attribute) {
        // 内功式付本行真元：管理员入口只写无属性真元，这里把这几条经的内腔原量原密度换成该属性（同唤魔者测试夹具，等同已炼好）。
        var body = HumanTechniqueHost.state().find(player.getUUID());
        long now = HumanTechniqueHost.nowMillis();
        body.settle(now);
        var activity = BodyActivity.newBuilder();
        for (var meridian : body.snapshot().meridianStates()) {
            if (!meridians.contains(meridian.id().value())) {
                continue;
            }
            QiInventory lumen = meridian.lumenQi();
            var entries = lumen.entries().stream().map(qi -> new Qi(attribute, qi.amount(), qi.density())).toList();
            activity.addAccounts(QiAccountChange.newBuilder()
                    .setLumenId(meridian.id().value())
                    .setExpected(BodyProtobuf.toInventory(lumen))
                    .setReplacement(BodyProtobuf.toInventory(new QiInventory(entries))));
        }
        var request = TechniqueHostRequest.newBuilder()
                .setRequestId(UUID.randomUUID().toString())
                .setExpectedRevision(body.snapshot().revision())
                .setActivity(activity)
                .build();
        var response = body.applyTechnique(now, request);
        if (response.hasFailure()) {
            throw new IllegalStateException("未能把真元换成 " + attribute + "：" + response.getFailure());
        }
    }

    private static void inventory(ServerPlayer player, double amount) {
        var request = DebugQi.newBuilder()
                .setMode(DebugQiMode.SET_INVENTORY)
                .setDensity(GAS_DENSITY)
                .setAmount(amount)
                .build();
        if (HumanDebugHost.debugQi(player, request) != FailureCode.FAILURE_CODE_UNSPECIFIED) {
            throw new IllegalStateException("未能填充试剑者的真元");
        }
    }

    private static long now(ServerPlayer player) {
        return player.level().getServer().overworld().getGameTime() * TICK_MILLIS;
    }
}
