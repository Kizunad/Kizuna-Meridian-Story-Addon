package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EndActiveRequest;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 江湖路首段的实景：一块垫高的平地，南边一口登记成村庄的钟，北边留出村外擂台的地方。
 * 交互都走正式回调：潜行右键钟和人，擂上的来拳用他名下的原版近战伤害，还手是玩家原版攻击。
 */
final class WuxiaScene {
    /** 原版盾举起 5 刻后才挡得住，多走 1 刻。 */
    static final int SHIELD_READY = 6;
    /** 村外擂台中心在钟北边这么远，正是村钟找台的第一站。 */
    static final int FROM_RING = 12;
    private static final int HALF_WIDTH = 14;
    private static final int BELL_SIDE = 6;
    private static final int LIFT = 4;
    private static final float PUNCH = 2.0F;
    final ServerPlayer player;
    final WuxiaVillage village;
    final BlockPos ring;

    WuxiaScene(ServerPlayer player, BlockPos column) {
        this.player = player;
        var level = player.level();
        level.getChunkAt(column);
        ring = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column).above(LIFT);
        var bell = ring.south(FROM_RING);
        for (var pos : BlockPos.betweenClosed(ring.offset(-HALF_WIDTH, -1, -HALF_WIDTH),
                bell.offset(HALF_WIDTH, -1, BELL_SIDE))) {
            level.getChunkAt(pos);
            level.setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState());
            for (int y = 1; y <= LIFT; y++) {
                level.setBlockAndUpdate(pos.above(y), Blocks.AIR.defaultBlockState());
            }
        }
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        village = new WuxiaVillage(bell);
        player.setGameMode(GameType.SURVIVAL);
        move(bell.west());
    }

    private WuxiaScene(ServerPlayer player, WuxiaVillage village, BlockPos ring) {
        this.player = player;
        this.village = village;
        this.ring = ring;
        player.setGameMode(GameType.SURVIVAL);
        move(village.bell().west());
    }

    /** 同一口钟换一名玩家来：重登后的本人，或同村的另一个人。 */
    WuxiaScene with(ServerPlayer other) {
        return new WuxiaScene(other, village, ring);
    }

    /** 钟已登记成村庄，本人的剧情进度读得到。 */
    boolean ready() {
        return new FateScene(player).registered(village.bell()) && StoryChat.wuxia.records.read(player).isPresent();
    }

    void move(BlockPos feet) {
        WuxiaBout.place(player, feet);
        player.level().getChunkSource().move(player);
        player.setOnGround(true /* onGround */);
    }

    void ringBell() {
        var bell = village.bell();
        move(bell.west());
        var hit = new BlockHitResult(Vec3.atCenterOf(bell), Direction.WEST, bell, false /* inside */);
        player.setShiftKeyDown(true /* sneaking */);
        UseBlockCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, hit);
        player.setShiftKeyDown(false /* sneaking */);
    }

    /** 钟边三人都已载入；重登后区块和实体要过几刻才回来。 */
    boolean assembled() {
        for (Contact contact : Contact.values()) {
            if (village.actor(player.level(), contact).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    Mob actor(Contact contact) {
        return village.actor(player.level(), contact).orElseThrow();
    }

    void talk(Contact contact) {
        var actor = actor(contact);
        move(actor.blockPosition().west());
        player.lookAt(Anchor.EYES, actor.getEyePosition());
        player.setShiftKeyDown(true /* sneaking */);
        UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, actor, null);
        player.setShiftKeyDown(false /* sneaking */);
    }

    /** 副手举原版盾；测试连接没有移动包驱动举盾计时，按刻补走到举稳为止。 */
    void raiseShield() {
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        player.lookAt(Anchor.EYES, actor(Contact.FIGHTER).getEyePosition());
        player.startUsingItem(InteractionHand.OFF_HAND);
        for (int tick = 0; tick < SHIELD_READY; tick++) {
            player.doTick();
        }
        if (!player.isBlocking()) {
            throw new IllegalStateException("原版盾没有举稳");
        }
    }

    /** 收起通用守式：持守期间人体宿主不放行挥击，还手前要先收架。 */
    void lowerGuard() {
        var service = TechniqueFabric.service();
        service.activeGuard(player.getUUID()).ifPresent(guard -> {
            var request = EndActiveRequest.newBuilder()
                    .setBodyId(guard.bodyId())
                    .setCastId(guard.castId())
                    .build();
            service.endActive(player.getUUID(), request);
        });
    }

    /** 贺灯草打出一拳：和生人来客出手同一来源与伤害。 */
    void punch() {
        var fighter = actor(Contact.FIGHTER);
        var level = player.level();
        fighter.swing(InteractionHand.MAIN_HAND);
        player.hurtServer(level, level.damageSources().mobAttack(fighter), PUNCH);
    }

    /** 收盾，当面还他一下原版近战。 */
    void counter() {
        player.stopUsingItem();
        var fighter = actor(Contact.FIGHTER);
        player.lookAt(Anchor.EYES, fighter.getEyePosition());
        player.attack(fighter);
    }
}
