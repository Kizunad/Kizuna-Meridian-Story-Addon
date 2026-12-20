package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Roadside;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;

abstract class RoadShow {
    static final String OPEN = MountainEncounters.OPEN;
    static final long REST = 5 * MountainEncounters.DAY;
    static final int DAYLIGHT = 12000;
    final MountainEncounters events;
    final String kind;

    record Role(String name, BlockPos offset, EntityType<? extends Mob> type, HumanoidTier tier) { }

    RoadShow(MountainEncounters events, String kind) {
        this.events = events;
        this.kind = kind;
    }

    abstract List<Role> cast();

    /** 这个角色的专属皮肤；没有就当群演，从江湖常见人物里固定挑一张（同场不撞脸）。 */
    java.util.Optional<String> skin(String role) {
        return java.util.Optional.empty();
    }
    abstract void offer(ServerPlayer player, RoadsideCase c);
    abstract boolean choose(ServerPlayer player, RoadsideCase c, int option);
    abstract void strike(ServerPlayer player, RoadsideCase c, Mob mob);
    abstract void tick(ServerPlayer player, RoadsideCase c);
    abstract void leave(ServerPlayer player, RoadsideCase c);

    boolean open(ServerPlayer player, Roadside drawn, BlockPos center) {
        var level = player.level();
        var venue = RoadVenue.get(level);
        var scene = MountainEncounters.scene(player, drawn, kind, center);
        scene.setArrivedAt(level.getGameTime());
        scene.setBanner(kind);
        String id = scene.getActor();
        if (!venue.place(level, center, kind, id, player.blockPosition())) {
            return false;
        }
        for (var role : cast()) {
            UUID visit = UUID.randomUUID();
            var name = Component.translatable(key(title(role.name())));
            var form = new HumanoidVisitors.Guest<>(role.type(), role.tier());
            // 不在玩家眼前冒出来：站位没人看得见就当场在，看得见就从远处走来，到了再摆朝向（arrivals）。
            var actor = HumanoidVisitors.enter(player, visit, name, form, spot(level, center, role));
            if (actor.isEmpty()) {
                dismiss(player, scene.build());
                return false;
            }
            StoryReactions.assign(actor.get(), reaction(role.name()), side(kind + ":" + scene.getNumber(), role.name()));
            if (HumanoidVisitors.ready(actor.get())) {
                stand(level, center, role, actor.get());
                actor.get().addTag(STOOD);
            }
            // 绑给来客的角色由来客演；没绑的照人物志穿，无名的从群演池（含登记进池的来客）挑。
            if (!StoryCast.cast(actor.get(), kind, role.name())) {
                skin(role.name()).ifPresentOrElse(skin -> StorySkins.dress(actor.get(), skin),
                        () -> StoryCast.dressExtra(actor.get(), null, null));
            }
            scene.putCast(role.name(), visit.toString());
            MountainEncounters.mark(player, actor.get());
        }
        var c = scene.build();
        var purse = new ScenePurse(player, c);
        var patron = actor(player, c, "patron").orElseThrow();
        var account = purse.money.merchant(patron);
        if (!purse.move("reserve_prize", account, purse.till("prize"), purse.prize())) {
            dismiss(player, c);
            return false;
        }
        if (!reserveDeposits(player, c) || !events.open(player, drawn, c)) {
            returnDeposits(player, c);
            refund(player, c);
            dismiss(player, c);
            return false;
        }
        opened(player, c);
        if (HumanoidVisitors.ready(patron) && !gathering(player, c)) {
            patron.addTag(OFFERED);
            offer(player, c);
        }
        return true;
    }

    /** 同场还有人在走来的路上：这时不报选项、不开打（不然没到的人被拉进战圈，或被挪到台上当面冒出来）。 */
    static boolean gathering(ServerPlayer player, RoadsideCase c) {
        return c.getCastMap().keySet().stream().anyMatch(role ->
                actor(player, c, role).filter(HumanoidApproaches::onTheWay).isPresent());
    }

    /** 到了站位、已摆好朝向的人带这个标签。 */
    static final String STOOD = "meridian_story.show_stood";
    /** 全场到齐、发赏人已报过开场选项。 */
    static final String OFFERED = "meridian_story.show_offered";

    /** 这个角色挨打怎么办（{@link StoryReactions} 的键）；默认会武还手。 */
    String reaction(String role) {
        return StoryReactions.FIGHTER;
    }

    /** 挨打时和谁算一伙（同一记号的来帮忙）；默认同场都算一伙。 */
    String side(String scene, String role) {
        return scene;
    }

    /** 每刻先看走来的人到了没有：到了摆朝向；全场到齐由发赏人报开场选项。 */
    void arrivals(ServerPlayer player, RoadsideCase c) {
        var level = player.level();
        var center = site(c);
        for (var role : cast()) {
            actor(player, c, role.name()).filter(mob -> HumanoidVisitors.ready(mob) && !mob.entityTags().contains(STOOD)
                    && !dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.busy(mob)).ifPresent(mob -> {
                        stand(level, center, role, mob);
                        mob.addTag(STOOD);
                    });
        }
        if (gathering(player, c)) {
            return;
        }
        actor(player, c, "patron").filter(mob -> HumanoidVisitors.ready(mob)
                && !mob.entityTags().contains(OFFERED)).ifPresent(mob -> {
                    mob.addTag(OFFERED);
                    offer(player, c);
                });
    }

    void opened(ServerPlayer player, RoadsideCase c) { }

    /** 同一种角色有几个时记作 guard、guard_2、guard_3……，名牌都用 guard 那一条。 */
    static String title(String role) {
        return role.replaceFirst("_\\d+$", "");
    }

    /** 角色落脚以后摆朝向；场地另有布局时由它定。 */
    void stand(ServerLevel level, BlockPos center, Role role, Mob actor) { }

    /** 角色的落脚处；场地另有布局时由它定。 */
    BlockPos spot(ServerLevel level, BlockPos center, Role role) {
        return center.offset(role.offset());
    }

    boolean reserveDeposits(ServerPlayer player, RoadsideCase c) {
        return true;
    }

    boolean returnDeposits(ServerPlayer player, RoadsideCase c) {
        return true;
    }

    static Optional<Mob> actor(ServerPlayer player, RoadsideCase c, String role) {
        return MountainEncounters.actor(player, c.getCastOrDefault(role, ""));
    }

    static boolean nearby(ServerPlayer player, RoadsideCase c, String role) {
        return actor(player, c, role).filter(mob -> MountainEncounters.near(player, mob)).isPresent();
    }

    String key(String suffix) {
        return MountainEncounters.PREFIX + kind + "." + suffix;
    }

    void button(ServerPlayer player, RoadsideCase c, int index, String label, Component hint) {
        player.sendSystemMessage(Component.empty().append(MountainEncounters.button(c, key(label), index, hint)));
    }

    static BlockPos site(RoadsideCase c) {
        return BlockPos.of(c.getSite());
    }

    /** 收场写进存档才返回 true；押金、赏银没退清或别处已收场返回 false，下一刻再试。 */
    boolean end(ServerPlayer player, RoadsideCase c, String ending) {
        if (!returnDeposits(player, c) || !refund(player, c)) {
            return false;
        }
        boolean ended = events.end(player, c, ending, c.getReturnParty(), 0);
        if (ended) {
            for (String id : c.getCastMap().values()) {
                MountainEncounters.actor(player, id).ifPresent(mob -> {
                    mob.removeTag(MountainEncounters.GUEST);
                    HumanoidVisitors.withdraw(mob, player.getUUID());
                });
            }
            var level = player.level().getServer().overworld();
            RoadVenue.get(level).release(level, site(c), kind, c.getActor());
        }
        return ended;
    }

    private static boolean refund(ServerPlayer player, RoadsideCase c) {
        var purse = new ScenePurse(player, c);
        if (purse.paid("award") || !purse.paid("reserve_prize")) {
            return true;
        }
        var patron = actor(player, c, "patron");
        if (patron.isEmpty()) {
            // 已故发赏人的预存实物仍留在案号钱匣。
            return true;
        }
        return purse.move("refund_prize", purse.till("prize"), purse.money.merchant(patron.get()), purse.prize());
    }

    static boolean award(ServerPlayer player, RoadsideCase c) {
        var purse = new ScenePurse(player, c);
        return purse.move("award", purse.till("prize"), purse.money.player(player), purse.prize());
    }

    private void dismiss(ServerPlayer player, RoadsideCase c) {
        var level = player.level().getServer().overworld();
        for (String id : c.getCastMap().values()) {
            HumanoidVisitors.depart(level, UUID.fromString(id));
        }
        RoadVenue.get(level).release(level, site(c), kind, c.getActor());
    }
}
