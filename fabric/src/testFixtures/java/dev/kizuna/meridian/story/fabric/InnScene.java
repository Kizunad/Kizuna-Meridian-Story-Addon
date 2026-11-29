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
    final ServerPlayer player;
    final StoryStore store = new StoryStore();
    final MountainEncounters events = new MountainEncounters(store);
    final RoadInns.Site site;

    InnScene(ServerPlayer player, BlockPos column) {
        this.player = player;
        player.setGameMode(GameType.SURVIVAL);
        store.ready(player, "");
        new RoadScene(player).ground(column);
        var level = player.level();
        site = RoadInns.get(level).search(level, player.blockPosition())
                .orElseThrow(() -> new IllegalStateException("超平坦上放不下客栈"));
        clock(LastRequest.DUSK);
        move(site.at(RoadInns.SEAT));
    }

    /** 第二名玩家走进同一座客栈。 */
    InnScene(ServerPlayer player, InnScene host) {
        this.player = player;
        player.setGameMode(GameType.SURVIVAL);
        store.ready(player, "");
        site = host.site;
        move(site.at(RoadInns.SEAT).east());
    }

    void clock(int time) {
        var server = player.level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                "time set " + time);
    }

    boolean meet() {
        clock(LastRequest.DUSK);
        return events.inn.approach(player, view());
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
