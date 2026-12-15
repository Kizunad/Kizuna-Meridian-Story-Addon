package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.server.StoryProgress;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.Blocks;

record FateScene(ServerPlayer player) {
    private static final int GATE = 22;
    private static final int SITE_RADIUS = 49;

    BlockPos prepare(BlockPos column) {
        var trail = new RoadScene(player);
        trail.ground(column);
        var feet = player.blockPosition();
        var level = player.level();
        for (int x = -SITE_RADIUS; x <= SITE_RADIUS; x++) {
            for (int z = -SITE_RADIUS; z <= SITE_RADIUS; z++) {
                level.setBlockAndUpdate(feet.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            }
        }
        var gate = feet.east(GATE);
        level.setBlockAndUpdate(gate.below(), Blocks.COBBLESTONE.defaultBlockState());
        level.setBlockAndUpdate(gate, Blocks.BELL.defaultBlockState());
        // 算命人自己带火（12-04），场地上不预先放篝火。
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set day");
        return gate;
    }

    boolean registered(BlockPos gate) {
        return occupied(player.level(), gate);
    }

    /**
     * 让这口钟自己算村心：原版只把有人占号的聚会点当村心，测试里没有村民，替它占一个号。看的是这口钟自己占没占，
     * 不看 isVillage——整仓跑时场地复用，附近前面批次留下的旧钟（有村民占着）也会让这里「算村子」，从前就因此
     * 不占号，等用例把旧钟拆掉，这口钟没人占，站在钟边也不算村子（12-14、12-15 三次「站的地方不算村子」）。
     */
    static boolean occupied(ServerLevel level, BlockPos gate) {
        var poi = level.getPoiManager();
        if (!poi.existsAtPosition(PoiTypes.MEETING, gate)) {
            return false;
        }
        if (!ownTicket(level, gate)) {
            poi.take(type -> type.is(PoiTypes.MEETING), (t, p) -> p.equals(gate), gate, 1);
        }
        return ownTicket(level, gate) && level.isVillage(gate);
    }

    private static boolean ownTicket(ServerLevel level, BlockPos gate) {
        return level.getPoiManager().getInRange(type -> type.is(PoiTypes.MEETING), gate, 0,
                PoiManager.Occupancy.IS_OCCUPIED).anyMatch(record -> record.getPos().equals(gate));
    }

    Progress progress() {
        return StoryProgress.read(new StoryBodies().read(player).orElseThrow());
    }

    Mob actor() {
        return FateScenes.actor(player, progress().getFate());
    }

    String chapter() {
        return FateRoad.state(progress()).getChapter();
    }

    void strike(Mob mob) {
        player.setPos(mob.position());
        AttackEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, mob, null);
    }

    void read(String reward) {
        var claim = FateRoad.state(progress()).getClaimsOrThrow(reward);
        var item = new StoryLetters(player.getStringUUID(), FateRoad.LINE, reward, claim);
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (item.matches(inventory.getItem(slot))) {
                var previous = player.getMainHandItem();
                var found = inventory.getItem(slot);
                inventory.setItem(slot, previous);
                player.setItemInHand(InteractionHand.MAIN_HAND, found);
                UseItemCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND);
                return;
            }
        }
        throw new IllegalStateException("背包没有本人的 " + reward);
    }

    void fallSite(String reward) {
        var claim = FateRoad.state(progress()).getClaimsOrThrow(reward);
        player.setPos(claim.getX(), claim.getY(), claim.getZ());
        if (reward.equals("slip")) {
            // 庙在剧情里只落在视距外的新地上，要几刻选址；测试里在落命帖处旁边直接起好，命帖照常签发。
            MidnightScene.raiseTemple(player)
                    .orElseThrow(() -> new IllegalStateException("命帖落处四周放不下庙 " + player.blockPosition()));
        } else {
            MidnightScene.loadTempleGround(player);
        }
    }
}
