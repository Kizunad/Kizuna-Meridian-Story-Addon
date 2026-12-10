package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaEntry;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 传言纸实拍：一个名满江湖的人站在村子里，地上刷出一张传言纸（走正式的刷纸入口，落在他视线外），
 * 转身看见、走过去、出提示、踩上去捡起、右键翻开读。拍三张定格（地上的纸、提示、翻开的一页），
 * 全程逐刻截图留给拼 mp4（rumor-walk-NNN.png）。
 */
public final class RumorPaperRecording implements FabricClientGameTest {
    static final String SCENE = "rumor-papers";
    private static final int READY_TIMEOUT = 1200;
    private static final int SETTLE = 40;
    private static final int READ_HOLD = 50;
    private static final int TRIES = 400;
    /** 走路速度（格每刻），和平地上步行差不多。 */
    private static final double STEP = 0.2;
    /** 定格「地上的纸」时站在纸前几格。 */
    private static final double SIGHT = 9;
    private static final int PATH_HALF = 14;
    private static final double EYE_PITCH = 28;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("gamerule advance_time false");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            int ready = waitFor(context, host, server -> start(player(server)), READY_TIMEOUT);
            isTrue(ready < READY_TIMEOUT, "%d 刻内出身和剧情进度没就绪", READY_TIMEOUT);
            ready = waitFor(context, host, server -> village(player(server)), READY_TIMEOUT);
            isTrue(ready < READY_TIMEOUT, "%d 刻内村子没登记上", READY_TIMEOUT);
            // 走正式的刷纸入口：清掉冷却一直掷，直到刷出一张。
            var spot = host.computeOnServer(server -> spawn(player(server)));
            isTrue(spot.isPresent(), "名满江湖在村子里也刷不出传言纸");
            var paper = spot.get();
            context.runOnClient(client -> client.gui.setScreen(null));
            // 转身面向那张纸，退到 SIGHT 格外定格一张「地上的纸」。
            var start = paper.add(-SIGHT, 0, 0);
            host.runCommand(tp(start, paper));
            context.waitTicks(SETTLE);
            world.getConnection().waitForChunksRender();
            context.takeScreenshot("rumor-01-ground");
            int frame = 0;
            // 一步步走过去：到 6 格内出提示，踩上去捡起来。
            var at = start;
            boolean noticed = false;
            while (at.distanceTo(paper) > STEP) {
                at = at.add(STEP, 0, 0);
                host.runCommand(tp(at, paper));
                context.waitTick();
                context.takeScreenshot(String.format("rumor-walk-%03d", frame++));
                if (!noticed && host.computeOnServer(server -> noticed(player(server)))) {
                    noticed = true;
                    context.waitTicks(4);
                    context.takeScreenshot("rumor-02-notice");
                }
            }
            isTrue(noticed, "走到纸跟前也没有提示");
            int picked = 0;
            while (picked < SETTLE && !host.computeOnServer(server -> carries(player(server)))) {
                context.waitTick();
                context.takeScreenshot(String.format("rumor-walk-%03d", frame++));
                picked++;
            }
            isTrue(picked < SETTLE, "踩在纸上也没捡起来");
            // 拿到手上右键翻读：走物品的正式使用，服务端叫客户端开书页。
            host.runOnServer(server -> hold(player(server)));
            context.waitTicks(4);
            context.runOnClient(client -> client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND));
            for (int i = 0; i < READ_HOLD; i++) {
                context.waitTick();
                context.takeScreenshot(String.format("rumor-walk-%03d", frame++));
            }
            isTrue(context.computeOnClient(client -> client.gui.screen() instanceof BookViewScreen),
                    "右键没打开传言纸");
            context.takeScreenshot("rumor-03-read");
            Files.writeString(Path.of("rumor-papers.txt"), "纸 " + paper + "\n逐刻截图 " + frame + " 张\n");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static ServerPlayer player(MinecraftServer server) {
        var players = server.getPlayerList().getPlayers();
        return players.isEmpty() ? null : players.getFirst();
    }

    /** 落定平常出身，选问剑，再记五案善行到侠义：名满江湖。 */
    private static boolean start(ServerPlayer player) {
        if (player == null || CrisisEncounters.current(player).isEmpty()) {
            return false;
        }
        var records = StoryChat.wuxia.records;
        if (records.read(player).isEmpty()) {
            var server = player.level().getServer();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                    "meridian debug origin set " + player.getScoreboardName() + " meridian_story:ordinary");
            return false;
        }
        player.setGameMode(GameType.SURVIVAL);
        records.change(player, (journey, day) ->
                WuxiaRules.start(journey, WuxiaRules.Path.SWORD, WuxiaRules.Path.SWORD.aptitude));
        records.change(player, (journey, day) -> journey.getLedgerCount() > 1 ? Optional.empty()
                : Optional.of(famous(journey)));
        return records.read(player).filter(journey -> journey.getMorality() >= WuxiaRules.Band.CHIVALROUS.floor)
                .isPresent();
    }

    /** 五案善行，每案 +15：品德到侠义，名气 2 档。 */
    private static WuxiaJourney famous(
            WuxiaJourney journey) {
        var builder = journey.toBuilder();
        int morality = journey.getMorality();
        for (int i = 0; i < 5; i++) {
            builder.putLedger("rumor_recording" + i + "/good",
                    WuxiaEntry.newBuilder().setDelta(15)
                            .setReason("rumor_recording.good").setNominal(15).build());
            morality += 15;
        }
        return builder.setMorality(Math.min(WuxiaRules.MORALITY_MAX, morality)).build();
    }

    /** 本人脚下铺一条东西向的土径、东边立一口钟并登记成村子的聚会点。 */
    private static boolean village(ServerPlayer player) {
        var level = player.level();
        var feet = player.blockPosition();
        var bell = feet.offset(PATH_HALF + 2, 0, 3);
        if (!level.getBlockState(bell).is(Blocks.BELL)) {
            for (int x = -PATH_HALF * 2; x <= PATH_HALF * 2; x++) {
                for (int z = -1; z <= 1; z++) {
                    var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet.offset(x, 0, z))
                            .below();
                    level.setBlockAndUpdate(ground, Blocks.DIRT_PATH.defaultBlockState());
                }
            }
            level.setBlockAndUpdate(bell.below(), Blocks.COBBLESTONE.defaultBlockState());
            level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        }
        if (!level.isVillage(bell)) {
            level.getPoiManager().take(type -> type.is(PoiTypes.MEETING), (t, p) -> p.equals(bell), bell, 1);
        }
        return level.isVillage(bell) && level.isVillage(feet);
    }

    private static Optional<Vec3> spawn(ServerPlayer player) {
        var log = RumorPapers.Log.get(player.level().getServer());
        var random = new SplittableRandom(20261207L);
        for (int i = 0; i < TRIES; i++) {
            log.forget(player.getUUID());
            var paper = StoryFabric.papers.tick(player, random);
            if (paper.isPresent()) {
                return Optional.of(paper.get().position());
            }
        }
        return Optional.empty();
    }

    private static boolean noticed(ServerPlayer player) {
        return player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(RumorPapers.FAR),
                entity -> entity.getItem().is(RumorPapers.ITEM)).stream()
                .anyMatch(entity -> RumorPapers.noticed(entity.getItem()).contains(player.getStringUUID()));
    }

    private static boolean carries(ServerPlayer player) {
        return player.getInventory().getNonEquipmentItems().stream().anyMatch(stack -> stack.is(RumorPapers.ITEM));
    }

    /** 把捡到的纸换到主手那一格。 */
    private static void hold(ServerPlayer player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getNonEquipmentItems().size(); slot++) {
            if (inventory.getNonEquipmentItems().get(slot).is(RumorPapers.ITEM)) {
                var paper = inventory.getNonEquipmentItems().get(slot).copy();
                inventory.getNonEquipmentItems().get(slot).setCount(0);
                player.setItemInHand(InteractionHand.MAIN_HAND, paper);
                return;
            }
        }
    }

    /** 站在 at，眼睛朝着纸、略低头看地。 */
    private static String tp(Vec3 at, Vec3 paper) {
        double dx = paper.x - at.x;
        double dz = paper.z - at.z;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        return "tp @a " + at.x + " " + at.y + " " + at.z + " " + yaw + " " + EYE_PITCH;
    }

    private static int waitFor(ClientGameTestContext context, TestServerContext host,
                               Function<MinecraftServer, Boolean> done, int limit) {
        int ticks = 0;
        while (ticks < limit && !host.computeOnServer(server -> done.apply(server))) {
            context.waitTick();
            ticks++;
        }
        return ticks;
    }
}
