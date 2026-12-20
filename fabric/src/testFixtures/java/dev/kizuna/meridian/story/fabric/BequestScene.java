package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;

final class BequestScene {
    final ServerPlayer player;
    final StoryStore store = new StoryStore();
    final MountainEncounters events = new MountainEncounters(store);
    final MountainRetreats.Site site;
    final BlockPos bell;
    /** 村口在洞口东边（洞口朝东）的山脚外，离榻边四十来格。 */
    private static final int GATE = 22;
    private static final int PATH_WIDTH = 2;
    /** 测试用第二版山洞落在人西边：洞口在人西 GAP 格。 */
    private static final int GAP = 6;
    private static final int LOAD = 6;
    final BlockPos origin;

    BequestScene(ServerPlayer player, BlockPos column) {
        this.player = player;
        store.ready(player, "");
        new RoadScene(player).ground(column);
        var feet = player.blockPosition();
        var level = player.level();
        int chunkX = net.minecraft.core.SectionPos.blockToSectionCoord(feet.getX());
        int chunkZ = net.minecraft.core.SectionPos.blockToSectionCoord(feet.getZ());
        for (int dx = -LOAD; dx <= LOAD; dx++) {
            for (int dz = -LOAD; dz <= LOAD; dz++) {
                level.getChunk(chunkX + dx, chunkZ + dz);
            }
        }
        // 按真放法量出山脚那一层的高度。
        int west = feet.getX() - MountainRetreats.MOUTH.getX() - GAP;
        int north = feet.getZ() - MountainRetreats.MOUTH.getZ();
        origin = PropSites.survey(level, MountainRetreats.TEMPLATE, west, north, EmbeddedTemplate.GRADE_LIMIT)
                .orElseThrow(() -> new IllegalStateException("测试地块量不过"));
        site = new MountainRetreats.Site(origin.offset(MountainRetreats.MOUTH), Rotation.NONE,
                MountainRetreats.VERSION, "");
        bell = new BlockPos(site.mouth().getX() + GATE, feet.getY(), site.mouth().getZ());
        markGate();
        move(site.bedside());
        clock();
    }

    private void markGate() {
        var level = player.level();
        for (int x = -PATH_WIDTH; x <= PATH_WIDTH; x++) {
            for (int z = -PATH_WIDTH * 4; z <= PATH_WIDTH * 4; z++) {
                level.setBlockAndUpdate(bell.offset(x, -1, z), Blocks.GRAVEL.defaultBlockState());
            }
        }
        level.setBlockAndUpdate(bell.below(), Blocks.COBBLESTONE.defaultBlockState());
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        for (var post : java.util.List.of(bell.north(PATH_WIDTH), bell.south(PATH_WIDTH))) {
            level.setBlockAndUpdate(post, Blocks.OAK_FENCE.defaultBlockState());
            level.setBlockAndUpdate(post.above(), Blocks.LANTERN.defaultBlockState());
        }
    }

    void clock() {
        var server = player.level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                "time set " + LastRequest.DUSK);
    }

    /** 按真放法（量地、整地、落模板）把第二版山洞落在 origin，登记，挂空展示框。 */
    boolean place() {
        var level = player.level();
        var retreats = MountainRetreats.get(level);
        if (retreats.site(site.mouth().asLong()) != null) {
            return true;
        }
        if (!PropSites.build(level, MountainRetreats.TEMPLATE, origin)) {
            return false;
        }
        retreats.register(level, origin);
        return true;
    }

    boolean gate() {
        return new FateScene(player).registered(bell);
    }

    boolean meet() {
        clock();
        turnAway();
        return events.bequest.approach(player, view());
    }

    /** 站到榻边东一格、背朝石榻面向洞口：老人本来就在洞里，榻边看得见时不开场（用户 12-15）。 */
    void turnAway() {
        move(site.bedside().east());
        player.setYRot(-90);
        player.setYHeadRot(-90);
        player.setXRot(0);
    }

    /** 走路那样挪到 feet，脸朝 target（眼睛对着那一处）。 */
    void walkToward(Vec3 feet, Vec3 target) {
        player.teleportTo(feet.x, feet.y, feet.z);
        player.level().getChunkSource().move(player);
        player.setOnGround(true /* onGround */);
        var delta = target.add(0, 1, 0).subtract(player.getEyePosition());
        float yaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90);
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, Math.sqrt(delta.x * delta.x + delta.z * delta.z)));
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setXRot(pitch);
    }

    /** 站到榻边东一格、面朝石榻。 */
    void faceBed() {
        move(site.bedside().east());
        player.setYRot(90);
        player.setYHeadRot(90);
        player.setXRot(0);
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

    RoadsideCase history(String id) {
        return view().progress().getRoadside().getMountainHistoryOrThrow(id);
    }

    void roll(int signature) {
        var c = current();
        if (!events.update(player, c, c.toBuilder().setRoll(signature).build())) {
            throw new IllegalStateException("未能固定分支签");
        }
    }

    void advance(long tick) {
        StoryRaidFixture.roadClock(player, tick);
        events.bequest.promise.tick(player, view());
    }

    boolean choose(RoadsideCase c, int index) {
        long revision = c.getNumber();
        if (index >= LastRequest.DELIVER) {
            revision = c.getBequest().getSerial();
        }
        return events.choose(player, new StoryChat.Selection(c.getActor(), revision, index)).isPresent();
    }
}
