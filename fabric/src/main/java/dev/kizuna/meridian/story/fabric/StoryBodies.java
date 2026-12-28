package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.server.StoryProgress;
import com.google.protobuf.Any;
import dev.kizuna.meridian.protocol.ActivityHostProtobuf;
import dev.kizuna.meridian.protocol.HealthHostProtobuf;
import dev.kizuna.meridian.protocol.MeridianProtocol;
import dev.kizuna.meridian.protocol.pb.ActivityHostMessages.ActivityHostRequest;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.BodyActivity;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.HealthTarget;
import dev.kizuna.meridian.protocol.pb.HealthHostMessages.HealthHostRequest;
import dev.kizuna.meridian.protocol.pb.HealthHostMessages.HealthHostResponse;
import dev.kizuna.meridian.protocol.pb.HealthMessages.FatigueRelief;
import dev.kizuna.meridian.protocol.pb.HealthMessages.HealBody;
import dev.kizuna.meridian.protocol.pb.HealthMessages.Healing;
import dev.kizuna.meridian.protocol.pb.HealthMessages.RestoreFatigue;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.BodyCommand;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.RequestEnvelope;
import dev.kizuna.meridian.server.BodyActivityHost;
import dev.kizuna.meridian.server.BodyHealthHost;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 剧情记录经 Framework 的两个身体宿主入口读写：健康宿主读身体，活动宿主原子地改附属进度。
 * 服务端先读修订号，写入冲突由调用方重新取身体和章节做判断。
 */
final class StoryBodies {
    /** 一条治疗命令最多几个目标（健康协议的上限）。 */
    private static final int MAX_DOSES = 256;
    private final List<BodyHealthHost> healthHosts;
    private final List<BodyActivityHost> activityHosts;

    StoryBodies() {
        // 身体宿主是必装的；没有就启动失败，不退回别的存法。
        healthHosts = FabricLoader.getInstance().getEntrypoints("meridian_health_host", BodyHealthHost.class);
        activityHosts = FabricLoader.getInstance().getEntrypoints("meridian_activity_host", BodyActivityHost.class);
        if (healthHosts.isEmpty() || activityHosts.isEmpty()) {
            throw new IllegalStateException("剧情缺少必需的身体宿主");
        }
    }

    Optional<BodySnapshot> read(LivingEntity player) {
        // 身体还没建好、宿主暂停、宿主拒绝，都当成「这一刻读不到」，调用方下一 tick 再来。
        // 走宿主的进程内查询：同样结清到当前世界时钟、同一份身体，只是不再自己编字节、逐字段校验、再解回来
        // （12-17 JFR：这一来一回占每次读的八成，剧情每秒每名玩家要读好几次）。
        String subject = player.getStringUUID();
        for (BodyHealthHost host : healthHosts) {
            try {
                Optional<BodySnapshot> body = host.inspect(subject);
                if (body.isPresent()) {
                    return body;
                }
            } catch (BodyHealthHost.Rejected refused) {
                // 和原来收到 failure 回复一样：这个宿主这一刻不给，问下一个。
            }
        }
        return Optional.empty();
    }

    boolean restore(ServerPlayer player, BodySnapshot body, String source, List<FatigueRelief> doses) {
        // 主动卸疲劳走健康宿主的 RestoreFatigue：固定读到的身体版本，宿主拒绝就是失败，不换宿主重发。
        if (doses.isEmpty()) {
            return true;
        }
        return submit(player, body, BodyCommand.newBuilder()
                .setRestoreFatigue(RestoreFatigue.newBuilder().setSourceId(source).addAllDoses(doses)));
    }

    /**
     * 伤全养好：部位、组织、器官都补到上限，打残的部位也接回来。原版 heal 一点血只抵一点部位血，也不救打残的部位，
     * 补不满一具身体；没有身体的生物照原版补满血条。返回补完以后是不是满血。
     */
    boolean mend(LivingEntity entity, String source) {
        read(entity).ifPresent(body -> {
            var doses = new ArrayList<Healing>();
            for (var part : body.getStructure().getPartsList()) {
                doses.add(dose(HealthTarget.newBuilder().setPartId(part.getId()), part.getMaxHp()));
            }
            for (var tissue : body.getStructure().getTissuesList()) {
                doses.add(dose(HealthTarget.newBuilder().setTissueId(tissue.getId()), tissue.getMaxHp()));
            }
            for (var organ : body.getStructure().getOrgansList()) {
                doses.add(dose(HealthTarget.newBuilder().setOrganId(organ.getId()), organ.getMaxHp()));
            }
            // 一条命令最多带这么多目标，分批交；每批带上最新的修订号。
            for (int from = 0; from < doses.size(); from += MAX_DOSES) {
                var batch = doses.subList(from, Math.min(doses.size(), from + MAX_DOSES));
                read(entity).ifPresent(now -> submit(entity, now, BodyCommand.newBuilder()
                        .setHealBody(HealBody.newBuilder().setSourceId(source).addAllDoses(batch))));
            }
        });
        // 有身体的，这一下只把血条对齐到身体；没有身体的由原版补满。
        entity.heal(entity.getMaxHealth());
        return entity.getHealth() >= entity.getMaxHealth() * 0.99F;
    }

    private static Healing dose(HealthTarget.Builder target, double hp) {
        return Healing.newBuilder().setTarget(target).setHp(hp).build();
    }

    /** 一条命令交给认这具身体的健康宿主：带上读到的修订号，宿主拒绝就是失败。 */
    private boolean submit(LivingEntity entity, BodySnapshot body, BodyCommand.Builder intent) {
        String requestId = UUID.randomUUID().toString();
        var command = intent.setBodyId(body.getId())
                .setExpectedRevision(body.getRevision())
                .build();
        RequestEnvelope envelope = RequestEnvelope.newBuilder()
                .setProtocolVersion(MeridianProtocol.VERSION)
                .setRequestId(requestId)
                .setBodyCommand(command)
                .build();
        byte[] payload = HealthHostProtobuf.encodeRequest(HealthHostRequest.newBuilder()
                .setProtocolVersion(MeridianProtocol.VERSION)
                .setRequestId(requestId)
                .setSubjectId(entity.getStringUUID())
                .setEffect(envelope)
                .build());
        for (BodyHealthHost host : healthHosts) {
            HealthHostResponse response = HealthHostProtobuf.decodeResponse(host.exchange(payload));
            if (response.hasUnbound()) {
                continue;
            }
            return response.getRequestId().equals(requestId) && !response.hasFailure() && response.hasBody();
        }
        return false;
    }

    boolean write(ServerPlayer player, BodySnapshot body, Progress record) {
        // 带上读到的修订号提交：中间身体被别人改过就失败，不拿旧记录盖新身体。
        return write(player, body, StoryProgress.KEY, Any.pack(record));
    }

    boolean write(ServerPlayer player, BodySnapshot body, String key, Any state) {
        // 只替换所属字段，章节推进和体质触发可各自重读冲突的修订号。
        var activity = BodyActivity.newBuilder().putProgress(key, state).build();
        return apply(player, body, key, activity);
    }

    boolean apply(ServerPlayer player, BodySnapshot body, String key, BodyActivity activity) {
        // 调用身份和身体修订号一起交给活动宿主。
        var command = BodyCommand.newBuilder()
                .setBodyId(body.getId())
                .setExpectedRevision(body.getRevision())
                .setExecuteActivity(activity)
                .build();
        RequestEnvelope envelope = RequestEnvelope.newBuilder()
                .setProtocolVersion(MeridianProtocol.VERSION)
                .setRequestId(UUID.randomUUID().toString())
                .setBodyCommand(command)
                .build();
        byte[] payload = ActivityHostProtobuf.encodeRequest(ActivityHostRequest.newBuilder()
                .setProtocolVersion(MeridianProtocol.VERSION)
                .setRequestId(envelope.getRequestId())
                .setSubjectId(player.getStringUUID())
                .setActivity(envelope)
                .build());
        for (BodyActivityHost host : activityHosts) {
            HealthHostResponse response = HealthHostProtobuf.decodeResponse(host.exchange(key, payload));
            if (!response.getRequestId().equals(envelope.getRequestId())) {
                throw new IllegalStateException("身体宿主响应身份不匹配");
            }
            if (response.hasFailure()) {
                return false;
            }
            if (response.hasBody()) {
                return true;
            }
        }
        throw new IllegalStateException("已绑定身体没有对应的活动宿主");
    }
}
