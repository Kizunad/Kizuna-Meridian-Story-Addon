package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 鬼市指路的真客户端录像（新玩家走查 K11，orch 12-04 要 mp4）。逐刻存帧到 ../market-signs-frames/，frames.tsv 记段落：
 * <ol>
 *   <li>far：子夜，站在庙前庭以南远处，朝北看，庙上空一点幽蓝鬼火；</li>
 *   <li>walk：一路走近；</li>
 *   <li>open：走到前庭开市，这一帧响钟（frames.tsv 记 chime，拼片时按这一帧混入原版钟声）；</li>
 *   <li>rumor1、rumor2：白天在村里，两个村民先后说传闻，口气各不同。</li>
 * </ol>
 */
public final class MarketSignsRecording implements FabricClientGameTest {
    static final String SCENE = "market-signs";
    private static final Path FRAMES = Path.of("../market-signs-frames");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int OFFSET = 256;
    private static final int FAR = 80;
    private static final int NEAR = 12;
    private static final int SETTLE = 200;
    private static final int HOLD_FAR = 80;
    private static final int WALK = 160;
    private static final int HOLD_OPEN = 70;
    private static final int HOLD_RUMOR = 250;
    /** 跳到白天、换了站位后等客户端跟上，村民也收回垂手站。 */
    private static final int MORNING = 40;
    private static final int EVERY = 2;
    private static final int LAMP_WAIT = 200;
    private static final double EYE = 1.62;
    private static final int RENDER_DISTANCE = 12;

    private final List<String> rows = new ArrayList<>();
    private MidnightScene scene;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("gamerule spawn_wandering_traders false");
            host.runCommand("weather clear");
            host.runCommand("gamerule advance_time false");
            host.runOnServer(server -> {
                var player = player(server);
                player.setGameMode(GameType.CREATIVE);
                scene = new MidnightScene(player, player.blockPosition().east(OFFSET));
                // 搭景的夹具会改回生存；录像里的传闻由下面自己触发，创造模式下庙市不会抢先说一遍。
                player.setGameMode(GameType.CREATIVE);
                scene.midnight(MidnightScene.MarketOutcome.ANY);
                stand(player, scene.site.yard().south(FAR));
            });
            context.runOnClient(client -> {
                // 远处的灯要在视距内：渲染距离 12 区块，单机服务端随之把实体同步距离放到 192 格。
                client.options.renderDistance().set(RENDER_DISTANCE);
                client.gui.setScreen(null);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            int waited = 0;
            while (!host.computeOnServer(server -> !MarketSigns.lamps(server.overworld(),
                    MarketSigns.lampAt(scene.site)).isEmpty()) && waited++ < LAMP_WAIT) {
                context.waitTick();
            }
            isTrue(waited < LAMP_WAIT, "子夜 %d 刻内庙上没有亮灯", LAMP_WAIT);
            // 视距 12 区块在软件渲染下等不到全部画完（waitForChunksRender 会超时），改成定长等着让远处区块铺开。
            context.waitTicks(SETTLE);
            var directory = Files.createDirectories(FRAMES);
            record(context, host, directory, "far", HOLD_FAR, tick -> { });
            record(context, host, directory, "walk", WALK, tick -> host.runOnServer(server ->
                    stand(player(server), scene.site.yard().south(FAR - (FAR - NEAR) * (tick + 1) / WALK))));
            String opened = host.computeOnServer(server -> {
                var player = player(server);
                var site = TempleMarkets.get(server.overworld()).open(player, scene.site);
                return site == null ? "" : "open";
            });
            isTrue(!opened.isEmpty(), "走到前庭没能开市");
            rows.add(rows.size() + "\tchime");
            record(context, host, directory, "open", HOLD_OPEN, tick -> { });
            int previous = -1;
            for (int round = 0; round < 2; round++) {
                String part = "rumor" + (round + 1);
                int avoid = previous;
                UUID teller = host.computeOnServer(server -> village(server, avoid));
                previous = MarketSigns.voice(teller, 0);
                context.waitTicks(MORNING);
                record(context, host, directory, part, HOLD_RUMOR, tick -> {
                    if (tick == EVERY * 2) {
                        String why = host.computeOnServer(server -> {
                            var player = player(server);
                            var level = server.overworld();
                            if (MarketSigns.rumor(player, TempleMarkets.get(level), level.getGameTime(), 0)) {
                                return "";
                            }
                            var villager = level.getEntity(teller);
                            return "钟点 " + Math.floorMod(level.getOverworldClockTime(), MidnightMarket.DAY)
                                    + "，村子 " + level.isVillage(player.blockPosition())
                                    + "，村民 " + (villager == null ? "不在" : villager.position() + " 看得见 "
                                    + ((net.minecraft.world.entity.LivingEntity) villager).hasLineOfSight(player))
                                    + "，本人 " + player.position();
                        });
                        isTrue(why.isEmpty(), "村民没说传闻：%s", why);
                    }
                });
                host.runOnServer(server -> server.overworld().getEntity(teller).discard());
            }
            Files.writeString(directory.resolve("frames.tsv"), "frame\tpart\n" + String.join("\n", rows) + "\n");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private interface Step {
        void at(int tick);
    }

    private void record(ClientGameTestContext context, TestServerContext host, Path directory, String part, int ticks,
                        Step step) {
        for (int tick = 0; tick < ticks; tick++) {
            step.at(tick);
            context.waitTick();
            if (tick % EVERY == 0) {
                var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", rows.size()));
                context.runOnClient(client -> ClientFrames.capture(client, path, WIDTH, HEIGHT));
                rows.add(rows.size() + "\t" + part);
            }
        }
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    /** 站到地面上，朝庙上那盏灯看。 */
    private void stand(ServerPlayer player, BlockPos at) {
        var level = player.level();
        // 远处的区块不一定载着：先载上再取地面高，不然高度落到世界底，人掉出世界。
        level.getChunkAt(at);
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ());
        var eye = new Vec3(at.getX() + 0.5, y + EYE, at.getZ() + 0.5);
        var lamp = Vec3.atCenterOf(MarketSigns.lampAt(scene.site));
        var look = lamp.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(look.y, Math.hypot(look.x, look.z)));
        player.teleportTo(level, eye.x, y, eye.z, Set.of(), yaw, pitch, true /* resetCamera */);
    }

    /** 白天，庙南边一块空地：摆一口钟算村子，一个村民站在身前两格，面朝本人；口气和上一个不同。返回村民 UUID。 */
    private UUID village(MinecraftServer server, int avoid) {
        var level = server.overworld();
        // 跳到下一个正午：site.dawn() 加四分之一天落在子夜（上轮钟点读出来是 18000），传闻只在黄昏前说。
        long now = level.getOverworldClockTime();
        scene.clock(now - Math.floorMod(now, MidnightMarket.DAY) + MidnightMarket.DAY + MidnightMarket.DAY / 4);
        var player = player(server);
        var feet = scene.site.yard().south(FAR / 2);
        level.getChunkAt(feet);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet.getX(), feet.getZ());
        var ground = new BlockPos(feet.getX(), y, feet.getZ());
        // 野地高低不平，村民一落地就可能嵌进坡里、看不见本人：先平出一块空地，脚下铺草，上面四格清空。
        for (var at : BlockPos.betweenClosed(ground.offset(-5, -1, -5), ground.offset(5, -1, 2))) {
            level.setBlockAndUpdate(at, Blocks.GRASS_BLOCK.defaultBlockState());
        }
        for (var at : BlockPos.betweenClosed(ground.offset(-5, 0, -5), ground.offset(5, 3, 2))) {
            level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        }
        var bell = ground.east(4);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        // 原版只把有人占着的村庄兴趣点算村子中心：替村民把这口钟认下，不然 isVillage 为假，传闻一句也不说。
        // 第二轮还是这口钟，已经认下了就不再认（只容一人，再认会落空）。
        if (!level.isVillage(ground)) {
            level.getPoiManager().take(type -> type.is(net.minecraft.world.entity.ai.village.poi.PoiTypes.MEETING),
                    (type, at) -> at.equals(bell), bell, 1).orElseThrow(() -> new AssertionError("钟没登记成聚会点"));
        }
        var villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.EVENT);
        while (MarketSigns.voice(villager.getUUID(), 0) == avoid) {
            villager.setUUID(UUID.randomUUID());
        }
        villager.setPos(ground.getX() + 0.5, y, ground.getZ() - 2.5);
        villager.setYRot(0);
        villager.setYHeadRot(0);
        villager.setNoAi(true);
        level.addFreshEntity(villager);
        var eye = new Vec3(ground.getX() + 0.5, y + EYE, ground.getZ() + 0.5);
        var look = villager.getEyePosition().add(0, 0.6, 0).subtract(eye);
        float pitch = (float) -Math.toDegrees(Math.atan2(look.y, Math.hypot(look.x, look.z)));
        player.teleportTo(level, eye.x, y, eye.z, Set.of(), 180.0F, pitch, true /* resetCamera */);
        return villager.getUUID();
    }
}
