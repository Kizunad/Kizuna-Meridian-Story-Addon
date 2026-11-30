package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.LeitaiSites.Phase;
import dev.kizuna.meridian.story.server.LeitaiRules;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 真实地形实拍：固定种子新建一个带结构的普通世界，从出生点四周找原版村庄，按随包默认的三分之一几率看哪座抽中，
 * 把人送到抽中的那座村子，等论剑观武台由正式流程落签、量地、整地、建成；拍远景，再在石台上开一场擂台事件拍开打。
 */
public final class LeitaiTerrainRecording implements FabricClientGameTest {
    static final String SCENE = "leitai-terrain";
    private static final long SEED = 20261129L;
    private static final int LOCATE_RADIUS = 100;
    private static final int LOCATE_STEP = 700;
    private static final int LOCATE_RINGS = 2;
    private static final int ARRIVE_HEIGHT = 30;
    private static final int BUILD_TIMEOUT = 4800;
    private static final int BODY_TIMEOUT = 600;
    private static final int SETTLE = 60;
    private static final int FAR_BACK = 50;
    private static final int FAR_UP = 34;
    private static final int FAR_PITCH = 30;
    /** 测试框架把视距固定在 5 个区块：从台心上空朝村子俯看，门楼在近处，村子近边的房子在 80 格以内。 */
    private static final int VILLAGE_BACK = 6;
    private static final int VILLAGE_UP = 48;
    private static final int VILLAGE_PITCH = 36;
    private static final int GATE_OUT = 46;
    private static final int GATE_UP = 9;
    private static final int GATE_PITCH = 6;
    private static final int SIDE_OUT = 44;
    private static final int SIDE_UP = 40;
    private static final int SIDE_PITCH = 40;
    private static final int FIGHT_TICKS = 24;
    /** 玩家在台心西侧、对手在东侧：朝东北偏北看，镜头落在西南方的身后。 */
    private static final int FIGHT_YAW = -140;
    private static final int FIGHT_PITCH = 14;
    private static final int RELIEF = 40;

    /** 一座找到的村子：结构起点所在区块，按默认几率有没有抽中。 */
    private record Village(long id, BlockPos start, boolean drawn) { }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(settings -> settings.setSeed(Long.toString(SEED))).create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            host.runCommand("gamemode creative @a");
            var report = new StringBuilder("种子 " + SEED + "\n");
            var villages = host.computeOnServer(LeitaiTerrainRecording::villages);
            long built = Long.MIN_VALUE;
            for (var village : villages) {
                report.append("村庄起点 ").append(village.start().toShortString())
                        .append(village.drawn() ? "：按三分之一抽中\n" : "：没抽中\n");
                if (!village.drawn() || built != Long.MIN_VALUE) {
                    continue;
                }
                if (awaitBuilt(context, world, village, report)) {
                    built = village.id();
                }
            }
            isTrue(built != Long.MIN_VALUE, "找到的 %d 座村子都没有建成论剑观武台：%s", villages.size(), report);
            long id = built;
            String described = host.computeOnServer(server -> describe(server, id));
            report.append(described);
            far(context, world, id);
            fight(context, world, id, report);
            Files.writeString(Path.of("leitai-terrain.txt"), report.toString());
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static List<Village> villages(MinecraftServer server) {
        // 以出生点为中心铺一张五乘五的网，每个网点各找一次最近的村庄，去掉重复的。
        var level = server.overworld();
        var wanted = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(StructureTags.VILLAGE);
        var spawn = level.getRespawnData().globalPos().pos();
        var seen = new LinkedHashSet<Long>();
        var found = new ArrayList<Village>();
        for (int dx = -LOCATE_RINGS; dx <= LOCATE_RINGS; dx++) {
            for (int dz = -LOCATE_RINGS; dz <= LOCATE_RINGS; dz++) {
                var from = spawn.offset(dx * LOCATE_STEP, 0, dz * LOCATE_STEP);
                var located = level.getChunkSource().getGenerator().findNearestMapStructure(level, wanted, from,
                        LOCATE_RADIUS, false /* createReference */);
                if (located == null) {
                    continue;
                }
                var start = located.getFirst();
                long id = ChunkPos.containing(start).pack();
                if (seen.add(id)) {
                    found.add(new Village(id, start, LeitaiRules.chosen(level.getSeed(), id, LeitaiRules.DEFAULT)));
                }
            }
        }
        return found;
    }

    private static boolean awaitBuilt(ClientGameTestContext context, TestSingleplayerContext world, Village village,
                                      StringBuilder report) {
        // 人落到村子里，周围区块生成出来以后，论剑观武台由每刻的正式流程自己推进；这里只等，不代它做任何一步。
        var host = world.getServer();
        int y = host.computeOnServer(server -> {
            var level = server.overworld();
            level.getChunkAt(village.start());
            return level.getHeight(Heightmap.Types.MOTION_BLOCKING, village.start().getX(), village.start().getZ());
        });
        host.runCommand("tp @a " + village.start().getX() + " " + (y + ARRIVE_HEIGHT) + " " + village.start().getZ());
        for (int tick = 0; tick < BUILD_TIMEOUT; tick++) {
            var phase = host.computeOnServer(server -> LeitaiSites.get(server.overworld()).site(village.id())
                    .map(LeitaiSites.Site::phase).orElse(Phase.SKIPPED));
            if (phase == Phase.BUILT) {
                report.append("到村后 ").append(tick).append(" 刻建成\n");
                return true;
            }
            if (phase == Phase.UNFIT) {
                String why = host.computeOnServer(server -> LeitaiSites.get(server.overworld())
                        .site(village.id()).orElseThrow().rejected());
                String tally = host.computeOnServer(server -> LeitaiSites.get(server.overworld())
                        .site(village.id()).orElseThrow().tally());
                report.append("这座村子四边都不宜，量地 ").append(tally).append("；最后一块：").append(why).append("\n");
                return false;
            }
            context.waitTick();
        }
        String tally = host.computeOnServer(server -> LeitaiSites.get(server.overworld())
                .site(village.id()).map(LeitaiSites.Site::tally).orElse("没有落签"));
        report.append("这座村子 ").append(BUILD_TIMEOUT).append(" 刻内没有建成，量地 ").append(tally).append("\n");
        return false;
    }

    private static String describe(MinecraftServer server, long id) {
        // 记下村子外框、台址、朝向、群系和台址周围的地形起伏，证明不是平地上摆出来的。
        var level = server.overworld();
        var site = LeitaiSites.get(level).site(id).orElseThrow();
        var plot = site.plot().orElseThrow();
        var center = LeitaiStage.of(plot).center();
        var biome = level.getBiome(center).unwrapKey().map(key -> key.identifier().toString()).orElse("?");
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (int dx = -RELIEF; dx <= RELIEF; dx += 2) {
            for (int dz = -RELIEF; dz <= RELIEF; dz += 2) {
                if (plot.distance(center.getX() + dx, center.getZ() + dz) == 0) {
                    continue;
                }
                int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, center.getX() + dx,
                        center.getZ() + dz);
                low = Math.min(low, top);
                high = Math.max(high, top);
            }
        }
        return "村子外框 " + site.bounds() + "\n台址西北角 " + plot.origin().toShortString() + "，朝向 "
                + plot.rotation().getSerializedName() + "，门楼朝 " + plot.rotation().rotate(Direction.WEST)
                + "\n台心 " + center.toShortString() + "，群系 " + biome
                + "\n量地时估的整地改动 " + site.earthwork() + " 格；占地外 ±" + RELIEF + " 格地表高差 " + (high - low)
                + "（y " + low + "–" + high + "），台基 y=" + plot.origin().getY()
                + "\n施工 " + site.clock() + "\n";
    }

    private static void far(ClientGameTestContext context, TestSingleplayerContext world, long id) {
        // 远景：从台后高处看整座台；从台心上空越过门楼望向村子；再从村子一侧看门楼，从侧上方看全貌。
        var host = world.getServer();
        var plot = host.computeOnServer(server -> LeitaiSites.get(server.overworld()).site(id).orElseThrow()
                .plot().orElseThrow());
        var center = LeitaiStage.of(plot).center();
        var gate = plot.rotation().rotate(Direction.WEST);
        host.runCommand("gamemode spectator @a");
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        shoot(context, world, "far", center.relative(gate.getOpposite(), FAR_BACK).above(FAR_UP), gate, FAR_PITCH);
        shoot(context, world, "village", center.relative(gate.getOpposite(), VILLAGE_BACK).above(VILLAGE_UP), gate,
                VILLAGE_PITCH);
        shoot(context, world, "gate", center.relative(gate, GATE_OUT).above(GATE_UP), gate.getOpposite(), GATE_PITCH);
        var side = gate.getClockWise();
        shoot(context, world, "side", center.relative(side, SIDE_OUT).above(SIDE_UP), side.getOpposite(), SIDE_PITCH);
    }

    private static void shoot(ClientGameTestContext context, TestSingleplayerContext world, String name, BlockPos eye,
                              Direction facing, int pitch) {
        world.getServer().runCommand("tp @a " + eye.getX() + " " + eye.getY() + " " + eye.getZ() + " "
                + (int) facing.toYRot() + " " + pitch);
        context.waitTicks(SETTLE);
        world.getConnection().waitForChunksRender();
        context.takeScreenshot("leitai-terrain-" + name);
    }

    private static void fight(ClientGameTestContext context, TestSingleplayerContext world, long id,
                              StringBuilder report) {
        // 台上开打：选好出身，在石台上开一场擂台事件，从发赏人处上台，和白巾拳手对上几拍，第三人称拍下来。
        var host = world.getServer();
        host.runCommand("gamemode survival @a");
        boolean ready = false;
        for (int tick = 0; tick < BODY_TIMEOUT && !ready; tick++) {
            ready = host.computeOnServer(server -> CrisisEncounters.current(player(server)).isPresent());
            context.waitTick();
        }
        isTrue(ready, "%d 刻内身体没有就绪", BODY_TIMEOUT);
        host.computeOnServer(server -> {
            var player = player(server);
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                    "meridian debug origin set " + player.getScoreboardName() + " meridian_story:ordinary");
            return true;
        });
        context.waitTicks(SETTLE);
        var venue = host.computeOnServer(server -> {
            var player = player(server);
            player.setGameMode(GameType.SURVIVAL);
            var plot = LeitaiSites.get(server.overworld()).site(id).orElseThrow().plot().orElseThrow();
            var stage = LeitaiStage.of(plot);
            var scene = VenueScene.onSite(player, stage.center(), VenueScene.GOOD);
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
            var round = scene.open(VillageRing.KIND, stage.center());
            scene.move(scene.role(round, "patron").blockPosition().north());
            isTrue(scene.click(round, VillageRing.ENTER), "不能从发赏人处上台");
            isTrue(stage.holds(player) && stage.holds(scene.role(round, "white")), "上台后两人不在石台上");
            player.lookAt(Anchor.EYES, scene.role(round, "white").getEyePosition());
            return scene;
        });
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        });
        for (int tick = 0; tick < FIGHT_TICKS; tick++) {
            host.runOnServer(server -> {
                venue.tick();
                var round = venue.current();
                if (round.getKind().equals(VillageRing.KIND)) {
                    player(server).lookAt(Anchor.EYES, venue.role(round, "white").getEyePosition());
                }
            });
            context.waitTick();
        }
        // 机位在人身后：把人转开一个角度，对手和石台都露出来。
        host.runCommand("execute as @a at @s run tp @s ~ ~ ~ " + FIGHT_YAW + " " + FIGHT_PITCH);
        context.waitTicks(2);
        world.getConnection().waitForChunksRender();
        context.takeScreenshot("leitai-terrain-fight");
        String fought = host.computeOnServer(server -> {
            var round = venue.current();
            var player = player(server);
            return "台上开打：事件 " + round.getKind() + " 阶段 " + round.getStage() + "，玩家 "
                    + player.blockPosition().toShortString() + "，白巾拳手 "
                    + venue.role(round, "white").blockPosition().toShortString() + "\n";
        });
        report.append(fought);
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
