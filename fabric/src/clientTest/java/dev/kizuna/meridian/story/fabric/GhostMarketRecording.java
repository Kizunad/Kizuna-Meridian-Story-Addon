package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 鬼市做买卖的真客户端录像：开市，旧物摊看两件货、问价、压一成、买下，书摊压狠了被收货，药摊让半成买下，把紫水晶卖给收货人，最后回旧物摊问来路被赶、药摊也不接。
 * 四个摊主的外形、闲时动作、手势和聊天里的对话都在画面里。每两刻存一帧到 ../ghost-market-frames/，frames.tsv 记段落。
 */
public final class GhostMarketRecording implements FabricClientGameTest {
    static final String SCENE = "ghost-market";
    private static final Path FRAMES = Path.of("../ghost-market-frames");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int OFFSET = 256;
    private static final int SETTLE = 200;
    private static final int HOLD_OPEN = 80;
    private static final int HOLD = 64;
    private static final int EVERY = 2;
    private static final int GUI_SCALE = 2;
    /** 聊天收窄到快捷栏左边，不压着血条；亮度调到最高，夜里看得清摊主的动作。 */
    private static final double CHAT_WIDTH = 0.6;
    private static final double BRIGHT = 1.0;
    /** 机位最多偏到摊主正面两侧这么多（余弦），货看得见几件算几件、最多记三件。 */
    private static final double FRONTAL = 0.6;
    private static final long WARES_COUNTED = 3;
    /** 绕到侧面、背后的扣分：正面实在没有看得见人的地方才用。 */
    private static final double SIDEWAYS = 20;
    /** 两肩、脸两侧每挡住一处扣的分。 */
    private static final double HIDDEN = 6;
    private static final int SILVER = 20;
    private static final int COPPER = 64;
    private static final double EYE = 1.62;
    /** 摊主的脸、胸口、腰：机位要看得见这三处，柜台上的货越多越好。 */
    private static final double HEAD = 1.6;
    private static final double CHEST = 1.1;
    private static final double WAIST = 0.8;
    private static final double SHOULDER = 0.35;
    /** 问价、还价时两手伸到身前多远、多高（袖里捏指就在这儿，挡住了等于没拍）。 */
    private static final double REACH = 0.4;
    private static final double HANDS = 0.95;
    private static final double WARE_LIFT = 0.15;
    /** 找机位的范围（离摊主几格、高出他脚下几格；本人飞着，可以悬在柜台上方往下看）和步长。 */
    private static final double NEAREST = 1.9;
    private static final double FARTHEST = 4.0;
    private static final double BEST = 2.6;
    private static final double HIGHEST = 2.5;
    /** 每高出一格扣的分：平视看得清就不往上飘。 */
    private static final double LIFTED = 0.25;
    /** 按外框查挡视线时沿线取点的间隔。 */
    private static final double PROBE = 0.05;
    private static final double STEP = 0.25;
    /** 离别的摊前至少这么远，免得那座摊先来打招呼。 */
    private static final double CLEAR = 3.0;
    /** 镜头往左偏一点，人落在画面右半，不给左下角的聊天挡住。 */
    private static final float ASIDE = 14;
    /** 旧物摊写死的机位：从摊主站位往他面朝的方向挪这么多格，再往他右手边（朝南时是西边）挪这么多格。 */
    private static final double WARES_AHEAD = 1.05;
    private static final double WARES_ASIDE = 2.0;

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
                player.setGameMode(GameType.ADVENTURE);
                scene = new MidnightScene(player, player.blockPosition().east(OFFSET));
                scene.midnight(MidnightScene.MarketOutcome.SILVER);
                player.getInventory().add(VenueScene.coins("silver_fragment", SILVER));
                player.getInventory().add(VenueScene.coins("copper_cash", COPPER));
                scene.invite();
                var yard = scene.site.yard();
                look(player, Vec3.atBottomCenterOf(yard.south(4)), Vec3.atCenterOf(yard.north(4).above(1)));
            });
            context.runOnClient(client -> {
                client.options.guiScale().set(GUI_SCALE);
                client.options.chatWidth().set(CHAT_WIDTH);
                client.options.gamma().set(BRIGHT);
                client.gui.setScreen(null);
            });
            context.waitTicks(SETTLE);
            var directory = Files.createDirectories(FRAMES);
            record(context, directory, "open", HOLD_OPEN);

            visit(context, host, directory, Stall.WARES);
            act(context, host, directory, Stall.WARES, GhostCounter.LOOK, "look");
            act(context, host, directory, Stall.WARES, GhostCounter.NEXT, "next");
            act(context, host, directory, Stall.WARES, GhostCounter.ASK, "ask");
            act(context, host, directory, Stall.WARES, GhostCounter.CUT_SMALL, "cut");
            act(context, host, directory, Stall.WARES, GhostCounter.PAY, "pay");

            visit(context, host, directory, Stall.BOOKS);
            act(context, host, directory, Stall.BOOKS, GhostCounter.LOOK, "look");
            act(context, host, directory, Stall.BOOKS, GhostCounter.ASK, "ask");
            act(context, host, directory, Stall.BOOKS, GhostCounter.CUT_BIG, "refuse");

            visit(context, host, directory, Stall.MEDICINE);
            act(context, host, directory, Stall.MEDICINE, GhostCounter.LOOK, "look");
            act(context, host, directory, Stall.MEDICINE, GhostCounter.ASK, "ask");
            act(context, host, directory, Stall.MEDICINE, GhostCounter.CUT_SMALL, "counter");
            act(context, host, directory, Stall.MEDICINE, GhostCounter.PAY, "pay");

            visit(context, host, directory, Stall.BUYER);
            act(context, host, directory, Stall.BUYER, GhostCounter.LOOK, "look");
            act(context, host, directory, Stall.BUYER, GhostCounter.SELL, "sell");

            // 问来路：被这一摊赶走，别的摊也不接了。
            visit(context, host, directory, Stall.WARES);
            act(context, host, directory, Stall.WARES, GhostCounter.LOOK, "again");
            act(context, host, directory, Stall.WARES, GhostCounter.ORIGIN, "origin");
            visit(context, host, directory, Stall.MEDICINE);
            isTrue(host.computeOnServer(server -> scene.record().getBought() && scene.record().getSold()),
                    "录完没有买也没有卖");
            Files.writeString(directory.resolve("frames.tsv"), "frame\tpart\n" + String.join("\n", rows) + "\n");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 走到这座摊前打招呼，再挪到看得清摊主和货的地方。 */
    private void visit(ClientGameTestContext context, TestServerContext host, Path directory, Stall stall) {
        host.runOnServer(server -> {
            var player = player(server);
            scene.greet(stall);
            var keeper = scene.site.actor(server.overworld(), stall);
            player.getAbilities().mayfly = true;
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            Vec3 feet;
            if (stall == Stall.WARES && !scene.site.layout().legacy()) {
                feet = waresSpot(scene.site);
                var eye = feet.add(0, EYE, 0);
                isTrue(player.level().noCollision(player, player.getDimensions(player.getPose()).makeBoundingBox(feet))
                                && seesPast(player, eye, keeper.position().add(0, HEAD, 0))
                                && seesPast(player, eye, keeper.position().add(0, CHEST, 0)),
                        "旧物摊写死的机位 %s 站不下人或看不见摊主", feet);
            } else {
                feet = vantage(scene.site, player, stall, keeper, true);
                if (feet == null) {
                    feet = vantage(scene.site, player, stall, keeper, false);
                }
            }
            isTrue(feet != null, "%s 四周没有看得见摊主的地方", stall);
            look(player, feet, keeper.position().add(0, CHEST, 0));
            player.teleportTo(player.level(), feet.x, feet.y, feet.z, Set.of(), player.getYRot() - ASIDE,
                    player.getXRot(), true /* resetCamera */);
        });
        record(context, directory, stall.key() + "-greet", HOLD);
    }

    /**
     * 第二版旧物摊的机位，写死，不走 {@link #vantage}：铁砧正摆在摊主身前那格柜台上，棚檐的活板门压在铁砧上方，
     * 从正前方或越过铁砧都看不见他的脸和手，自动找机位三轮都落在铁砧后头。这里站在柜台西头、花盆外侧，
     * 摊主前方一格多、西边两格，眼睛和他上身齐平：视线从花盆上方、铁砧西侧过去，脸、身前捏指的手和柜台上的货都在。
     */
    static Vec3 waresSpot(TempleMarkets.Site site) {
        var stall = Stall.WARES;
        var facing = Vec3.directionFromRotation(0, site.facing(stall));
        var side = new Vec3(-facing.z, 0, facing.x);
        return Vec3.atBottomCenterOf(site.stall(stall)).add(facing.scale(WARES_AHEAD)).add(side.scale(WARES_ASIDE));
    }

    /**
     * 摊子四周挨个试：站得下人、看得见摊主的脸和上身，再挑货露得多、正对着他、远近合适的。
     * boxed 为真时，挡视线按每个方块的整个外框算——铁砧腰细，按真形状射线会从腰旁漏过去，
     * 机位就挑到铁砧正后头；整框都找不到机位时才退回真形状。
     */
    static Vec3 vantage(TempleMarkets.Site site, ServerPlayer player, Stall stall, Mob keeper, boolean boxed) {
        var level = player.level();
        var facing = Vec3.directionFromRotation(0, site.facing(stall));
        var side = new Vec3(-facing.z, 0, facing.x);
        Vec3 best = null;
        double top = 0;
        for (double dx = -FARTHEST; dx <= FARTHEST; dx += STEP) {
            for (double dz = -FARTHEST; dz <= FARTHEST; dz += STEP) {
                for (double dy = 0; dy <= HIGHEST; dy += STEP) {
                    var feet = keeper.position().add(dx, dy, dz);
                    double distance = Math.hypot(dx, dz);
                    if (distance < NEAREST || distance > FARTHEST
                            || !level.noCollision(player, player.getDimensions(player.getPose()).makeBoundingBox(feet))
                            || site.stalls().stream().anyMatch(other -> other != stall
                                    && feet.closerThan(Vec3.atBottomCenterOf(site.front(other)), CLEAR))) {
                        continue;
                    }
                    var eye = feet.add(0, EYE, 0);
                    if (!unblocked(boxed, player, eye, keeper.position().add(0, HEAD, 0))
                            || !unblocked(boxed, player, eye, keeper.position().add(0, CHEST, 0))) {
                        continue;
                    }
                    // 只看两条中线射线时，铁砧这类半格的东西会挡掉大半个人：两肩、脸两侧、身前比划捏指的两手也要看得见，缺一处扣一大截。
                    long hidden = Stream.of(side.scale(SHOULDER).add(0, CHEST, 0), side.scale(-SHOULDER).add(0, CHEST, 0),
                                    side.scale(SHOULDER).add(0, HEAD, 0), side.scale(-SHOULDER).add(0, HEAD, 0),
                                    side.scale(SHOULDER).add(facing.scale(REACH)).add(0, HANDS, 0),
                                    side.scale(-SHOULDER).add(facing.scale(REACH)).add(0, HANDS, 0),
                                    facing.scale(REACH).add(0, HANDS, 0))
                            .filter(part -> !unblocked(boxed, player, eye, keeper.position().add(part))).count();
                    double front = facing.dot(new Vec3(dx, 0, dz).normalize());
                    long body = unblocked(boxed, player, eye, keeper.position().add(0, WAIST, 0)) ? 1 : 0;
                    long wares = site.counter(stall).stream().filter(cell -> unblocked(boxed, player, eye, new Vec3(
                            cell.getX() + 0.5, GhostWares.surface(level, cell) + WARE_LIFT, cell.getZ() + 0.5))).count();
                    double score = front * 2 - (front < FRONTAL ? SIDEWAYS : 0) - hidden * HIDDEN + body * 2
                            + Math.min(WARES_COUNTED, wares) - Math.abs(distance - BEST) - dy * LIFTED;
                    if (best == null || score > top) {
                        best = feet;
                        top = score;
                    }
                }
            }
        }
        return best;
    }

    /** 沿视线每隔 PROBE 格取一点，落进哪个方块的外框（不是真形状）就算挡住。 */
    private static boolean seesPast(ServerPlayer player, Vec3 eye, Vec3 target) {
        var level = player.level();
        var path = target.subtract(eye);
        int steps = (int) Math.ceil(path.length() / PROBE);
        for (int i = 1; i < steps; i++) {
            var point = eye.add(path.scale((double) i / steps));
            var cell = BlockPos.containing(point);
            var shape = level.getBlockState(cell).getShape(level, cell);
            if (!shape.isEmpty() && shape.bounds().move(cell).contains(point)) {
                return false;
            }
        }
        return true;
    }

    private static boolean unblocked(boolean boxed, ServerPlayer player, Vec3 eye, Vec3 target) {
        return boxed ? seesPast(player, eye, target) && sees(player, eye, target) : sees(player, eye, target);
    }

    static boolean sees(ServerPlayer player, Vec3 eye, Vec3 target) {
        return player.level().clip(new ClipContext(eye, target, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                player)).getType() == HitResult.Type.MISS;
    }

    private void act(ClientGameTestContext context, TestServerContext host, Path directory, Stall stall, int action,
                     String part) {
        isTrue(host.computeOnServer(server -> scene.act(stall, action)), "%s 这一步没成：%s", stall, part);
        record(context, directory, stall.key() + "-" + part, HOLD);
    }

    private void record(ClientGameTestContext context, Path directory, String part, int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            context.waitTick();
            if (tick % EVERY == 0) {
                var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", rows.size()));
                context.runOnClient(client -> ClientFrames.capture(client, path, WIDTH, HEIGHT));
                rows.add(rows.size() + "\t" + part);
            }
        }
    }

    static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    static void look(ServerPlayer player, Vec3 feet, Vec3 target) {
        var look = target.subtract(feet.add(0, EYE, 0));
        float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(look.y, Math.hypot(look.x, look.z)));
        player.teleportTo(player.level(), feet.x, feet.y, feet.z, Set.of(), yaw, pitch, true /* resetCamera */);
    }
}
