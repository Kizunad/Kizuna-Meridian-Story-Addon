package dev.kizuna.meridian.humanoid.fabric;

import dev.kizuna.meridian.human.server.HumanOpening;
import dev.kizuna.meridian.humanoid.server.CrisisParty;
import dev.kizuna.meridian.humanoid.server.HumanoidSpecies;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.MeridianOpening;
import dev.kizuna.meridian.protocol.pb.BodyMessages.MeridianOpeningStage;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/** 查生人仓合好的学卷表，照招敌的精锐头目那样教卷；表和教法都是正式那一份。 */
public final class ZhenqiLearnerFixture {
    private static final MeridianOpening OPENED = MeridianOpening.newBuilder()
            .setStage(MeridianOpeningStage.OPENED).setProgress(1).build();

    private ZhenqiLearnerFixture() { }

    /** 学卷表里，这个物种的真炁档写没写这一卷。 */
    public static boolean listed(String species, String volume) {
        return HumanoidBrain.config().volumes().listed(species, HumanoidTier.TRUE_QI).contains(volume);
    }

    /** 真元充足的地方，这个物种出生就是真炁档的比例；取正式的出生参数。 */
    public static double trueQiShare(String species) {
        return HumanoidFabric.config().profile(kind(species)).trueQiBaseProbability();
    }

    /** 这个物种、这个 UUID 的真炁生人出生会哪几卷；抽法就是正式那一份。 */
    public static List<String> bornKnowing(String species, UUID entity) {
        var registry = TechniqueFabric.service().registry();
        return HumanoidBrain.config().volumes().volumes(species, HumanoidTier.TRUE_QI, entity,
                volume -> registry.findVolume(volume).orElseThrow().getPrerequisiteVolumeIdsList());
    }

    /** 这一卷在招敌战利品里算不算稀有卷：算，打赢精锐头目时才会挑到它。 */
    public static boolean rare(String volume) {
        return CrisisVolumes.rare(volume, CrisisFabric.engine().rules());
    }

    /** 生一个真炁档的生人，把给出的经脉都开好（出生开哪几条是随机的），停住 AI。 */
    public static Mob spawn(ServerLevel level, String species, Vec3 position, List<String> meridians) {
        var selection = new HumanoidSpawns.Selection(kind(species), HumanoidTier.TRUE_QI);
        Mob mob = HumanoidSpawns.spawn(level, selection, position, EntitySpawnReason.COMMAND);
        mob.setNoAi(true /* noAi */);
        mob.setPersistenceRequired();
        var snapshot = HumanoidTechniqueHost.prepare(mob).body().snapshot().toBuilder();
        meridians.forEach(id -> open(snapshot, id));
        restore(mob, snapshot.build());
        return mob;
    }

    /** 招敌的精锐头目怎么学卷，就怎么教。 */
    public static void teachAsElite(Mob mob, String species) {
        var member = new CrisisParty.Member(species, HumanoidTier.TRUE_QI, true /* elite */);
        CrisisArrivals.teach(mob, member, Optional.empty(), List.of());
    }

    private static HumanoidSpecies kind(String species) {
        // 实体 ID 换成生人仓登记的物种。
        return HumanoidSpecies.values().stream().filter(known -> known.entityId().equals(species))
                .findFirst().orElseThrow();
    }

    private static void open(BodySnapshot.Builder snapshot, String id) {
        // 容量增量和正式开脉一样；本来就开着的不再加。
        var state = snapshot.getMeridianStatesBuilderList().stream()
                .filter(meridian -> meridian.getId().equals(id)).findFirst().orElseThrow();
        if (state.getOpening().getStage() == MeridianOpeningStage.OPENED) {
            return;
        }
        var definition = snapshot.getStructureBuilder().getMeridiansBuilderList().stream()
                .filter(meridian -> meridian.getId().equals(id)).findFirst().orElseThrow();
        definition.setLumenVolume(definition.getLumenVolume() + HumanOpening.LUMEN_VOLUME_GAIN);
        state.setOpening(OPENED);
    }

    private static void restore(Mob mob, BodySnapshot snapshot) {
        // 走正式的读档入口换上开好脉的身体，再认领一次功法宿主。
        HumanoidTechniqueHost.removed(mob);
        var saved = new HumanoidBodyState.SavedBody(mob.getUUID(), snapshot.toByteArray(), new byte[0][],
                HumanoidFabric.region(mob).sourceId());
        var species = HumanoidSpeciesHooks.claimed(mob).orElseThrow();
        ((HumanoidEntityAccess) mob).meridian$humanoidBody(
                HumanoidBodyState.restore(mob.getUUID(), saved, HumanoidFabric.now(), species));
        HumanoidTechniqueHost.prepare(mob);
    }
}
