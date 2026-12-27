package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** 黑店测试现场：在超平坦远处放一座客栈，把玩家领进前厅，选项、出手和取物都走正式入口。 */
final class InnScene {
    /** 掌柜、柴房里被绑的旅人、邻座客人三处人位。 */
    private static final java.util.List<BlockPos> POSTS = java.util.List.of(RoadInns.KEEPER, RoadInns.CAPTIVE,
            RoadInns.WITNESS);
    final ServerPlayer player;
    final StoryStore store = new StoryStore();
    final MountainEncounters events = new MountainEncounters(store);
    final RoadInns.Site site;

    InnScene(ServerPlayer player, BlockPos column) {
        this(player, column, RoadInns.GREY);
    }

    /** 放指定的那一栋（灰模，或 {@link RoadInns#VARIANTS} 里的一栋）。 */
    InnScene(ServerPlayer player, BlockPos column, RoadInns.Layout layout) {
        this.player = player;
        player.setGameMode(GameType.SURVIVAL);
        store.ready(player, "");
        new RoadScene(player).ground(column);
        var level = player.level();
        site = RoadInns.get(level).placeAt(level, player.blockPosition(), layout)
                .orElseThrow(() -> new IllegalStateException("超平坦上放不下客栈"));
        clock(LastRequest.DUSK);
        move(site.at(RoadInns.SEAT));
        lookUp();
    }

    /** 抬头望着房梁：三处人位都在同一层，一处也不在视野里，店里的人照「本来就在」当场就位。 */
    void lookUp() {
        player.setXRot(OutOfView.SKY);
    }

    /** 低头看着柜台：掌柜不能当面冒出来，得从门外走进来。 */
    void faceCounter() {
        var delta = Vec3.atBottomCenterOf(site.at(RoadInns.KEEPER)).subtract(player.position());
        float yaw = (float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90;
        player.setYRot(yaw);
        // 看不看得见按头的朝向算，只转身子不算看过去。
        player.setYHeadRot(yaw);
        player.setXRot(0);
    }

    /** 第二名玩家走进同一座客栈。 */
    InnScene(ServerPlayer player, InnScene host) {
        this.player = player;
        player.setGameMode(GameType.SURVIVAL);
        store.ready(player, "");
        site = host.site;
        move(site.at(RoadInns.SEAT).east());
        lookUp();
    }

    void clock(int time) {
        var server = player.level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                "time set " + time);
    }

    /** 开不了场时说清楚：玩家脚下、是否在前厅、最近的客栈、人位是否在跑。 */
    String why() {
        var feet = player.blockPosition();
        var near = RoadInns.get(player.level()).nearby(feet);
        return "脚 " + feet.toShortString() + " 原点 " + site.origin().toShortString() + " 变体 " + site.variant()
                + " 最近 " + near.map(n -> n.origin().toShortString()).orElse("无") + " 在前厅 " + site.inFrontRoom(feet)
                + " 活着 " + player.isAlive() + " " + posts();
    }

    boolean meet() {
        lookUp();
        return enter();
    }

    /** 同 {@link #meet}，但照现在的朝向进门。 */
    boolean enter() {
        clock(LastRequest.DUSK);
        return events.inn.approach(player, view());
    }

    /**
     * 店里三处人位的区块都在跑实体：刚传进来要等几刻，正式逻辑在这之前不开场。夹具自己判，不借正式逻辑的那一份，
     * 这样改坏正式判断时用例仍能认出「还没载好」的情形。
     */
    boolean loaded() {
        var level = player.level();
        return POSTS.stream().allMatch(post -> level.isPositionEntityTicking(site.at(post)));
    }

    /**
     * 把店里三处人位和座位所在的区块强制载入。GameTest 服务端的模拟距离是 0，只有玩家脚下那一块跑实体，柴房那一处落在
     * 隔壁区块就一直不跑；真服和客户端的模拟距离都有好几块，人站在前厅里三处人位都在跑。只给 GameTest 用，同批次跑完由
     * GameTest 收回。
     */
    void holdSite() {
        var level = player.level();
        for (var post : java.util.List.of(RoadInns.KEEPER, RoadInns.CAPTIVE, RoadInns.WITNESS, RoadInns.SEAT)) {
            var chunk = net.minecraft.world.level.ChunkPos.containing(site.at(post));
            level.setChunkForced(chunk.x(), chunk.z(), true /* forced */);
        }
    }

    /** 没载好时说清楚是哪一处：各人位相对玩家所在区块的偏移，区块载没载、实体跑没跑。 */
    String posts() {
        var level = player.level();
        var here = net.minecraft.world.level.ChunkPos.containing(player.blockPosition());
        var out = new StringBuilder("模拟距离 ").append(level.getServer().getPlayerList().getSimulationDistance())
                .append(" 玩家区块 ").append(here);
        for (var post : POSTS) {
            var pos = site.at(post);
            var chunk = net.minecraft.world.level.ChunkPos.containing(pos);
            out.append("；").append(pos.toShortString()).append(" 偏移 ").append(chunk.x() - here.x()).append(',')
                    .append(chunk.z() - here.z()).append(" 区块 ").append(level.hasChunkAt(pos))
                    .append(" 在跑 ").append(level.isPositionEntityTicking(pos));
        }
        return out.toString();
    }

    void move(BlockPos pos) {
        var feet = Vec3.atBottomCenterOf(pos);
        player.teleportTo(feet.x, feet.y, feet.z);
        player.level().getChunkSource().move(player);
        player.setOnGround(true /* onGround */);
    }

    StoryStore.View view() {
        return store.read(player).orElseThrow();
    }

    RoadsideCase current() {
        return view().progress().getRoadside().getCurrent();
    }

    Optional<RoadsideCase> closed(String id) {
        return Optional.ofNullable(view().progress().getRoadside().getMountainHistoryMap().get(id));
    }

    void roll(int signature) {
        var c = current();
        if (c.getRoll() == signature) {
            // 抽到的恰好就是要的那一支：改了也是原样，写档会当没改报失败（约百分之一的用例因此偶发挂）。
            return;
        }
        if (!events.update(player, c, c.toBuilder().setRoll(signature).build())) {
            throw new IllegalStateException("未能固定分支签");
        }
    }

    boolean choose(int option) {
        var c = current();
        return events.choose(player, new StoryChat.Selection(c.getActor(), c.getNumber(), option)).isPresent();
    }

    void tick() {
        var c = current();
        if (c.hasInn()) {
            events.inn.tick(player, c);
        }
    }

    Optional<Mob> actor(String id) {
        return MountainEncounters.actor(player, id);
    }

    Mob keeper() {
        return actor(current().getActor()).orElseThrow(() -> new IllegalStateException("掌柜不在"));
    }

    InteractionResult attack(Mob mob) {
        return AttackEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, mob,
                null);
    }

    void talk(Mob mob) {
        player.setShiftKeyDown(true /* sneaking */);
        UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, mob, null);
        player.setShiftKeyDown(false /* sneaking */);
    }

    InteractionResult use(BlockPos pos) {
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false /* inside */);
        return UseBlockCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, hit);
    }

    BlockPos cacheAt(BlockPos local) {
        return RoadInns.get(player.level()).cache(current().getInn().getCache()).orElseThrow().at(local);
    }

    UUID id() {
        return player.getUUID();
    }
}
