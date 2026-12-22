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
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 鬼市摊主被打死、空摊三夜、来新摊主的真客户端录像（用户 12-18）：开市后站在药摊前看药婆，先寻常打她一下，
 * 整市散开、她从摊后逃出去，镜头跟着；逃开以后再一下打死。第二夜同一机位看空着的药摊（别的摊照开）；第四夜本人
 * 一直站在药摊前看着，新摊主从看不见的地方一路走到摊后（orch 12-22），镜头跟着转（动手的人永远进不了这座庙的市，
 * 不上前搭话）。
 * 每两刻存一帧到 ../ghost-market-successor-frames/，frames.tsv 记段落和药摊上的人。
 */
public final class GhostSuccessorRecording implements FabricClientGameTest {
    static final String SCENE = "ghost-market-successor";
    /** 帧目录：-PstoryFramesDir 给了就写到那里，不给写 ../ghost-market-successor-frames。 */
    private static final Path FRAMES = Path.of(System.getProperty("meridian.story.frames",
            "../ghost-market-successor-frames"));
    private static final Stall STALL = Stall.MEDICINE;
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int OFFSET = 256;
    private static final int SETTLE = 200;
    private static final int HOLD = 64;
    private static final int FALL = 100;
    private static final int EVERY = 2;
    private static final int GUI_SCALE = 2;
    private static final double CHAT_WIDTH = 0.6;
    private static final double BRIGHT = 1.0;
    private static final double CHEST = 1.1;
    private static final double EYE = 1.62;
    private static final double HEAD = 1.6;
    private static final float BLOW = 2F;
    private static final float LETHAL_DAMAGE = 10_000F;
    /** 逃出这么远（离摊位）就拍下一段；最多跟这么多刻，至少要跑出这么远才算逃了。 */
    private static final double FLED = 9;
    private static final int CHASE_TICKS = 160;
    private static final double RAN = 4;
    /** 跟拍：看不见人这么多刻、或离得比这远，就换一处近的机位。 */
    private static final int LOST_TICKS = 8;
    private static final double FAR = 9;
    private static final double CLOSE = 3.5;
    /** 新摊主走来：最多等这么久；离本人这么近、看得见了才开始存帧；到摊后再多拍一会儿。 */
    private static final int WALK_WAIT = 4800;
    private static final double IN_SIGHT = 20;
    private static final int MIN_WALK_FRAMES = 10;
    /** 空着的那几夜拍第二夜，第四夜（空满三夜后）来新人。 */
    private static final int EMPTY_NIGHT = 2;
    private static final int NEW_NIGHT = TempleMarkets.VACANT_NIGHTS + 1;

    private final List<String> rows = new ArrayList<>();
    private MidnightScene scene;
    private Vec3 camera;
    private UUID first;
    private int lost;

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
                scene.midnight(MidnightScene.MarketOutcome.ANY);
                scene.invite();
            });
            context.runOnClient(client -> {
                client.options.guiScale().set(GUI_SCALE);
                client.options.chatWidth().set(CHAT_WIDTH);
                client.options.gamma().set(BRIGHT);
                client.gui.setScreen(null);
            });
            context.waitTicks(SETTLE);
            var directory = Files.createDirectories(FRAMES);

            // 第一夜：看药婆，寻常一下打跑，逃开后再一下打死。
            host.runOnServer(server -> {
                var player = player(server);
                var keeper = scene.site.actor(server.overworld(), STALL);
                isTrue(keeper != null, "开市后药摊没人");
                first = keeper.getUUID();
                // 空手：画面右下不挂着出身给的东西，打死那一下也是空手。
                player.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
                fly(player);
                camera = GhostMarketRecording.vantage(scene.site, player, STALL, keeper, true);
                if (camera == null) {
                    camera = GhostMarketRecording.vantage(scene.site, player, STALL, keeper, false);
                }
                isTrue(camera != null, "药摊四周没有看得见摊主的地方");
                aim(player);
            });
            record(context, host, directory, "keeper", HOLD);
            host.runOnServer(server -> strike(player(server), BLOW));
            for (int tick = 0; tick < CHASE_TICKS && host.computeOnServer(server -> gone(server) < FLED); tick++) {
                host.runOnServer(server -> follow(player(server), (Mob) server.overworld().getEntity(first)));
                record(context, host, directory, "struck-flees", 1, tick);
            }
            isTrue(host.computeOnServer(GhostSuccessorRecording.this::gone) >= RAN, "药婆挨了一下没逃开");
            isTrue(host.computeOnServer(server -> !server.overworld().getEntity(first).isInvisible()), "药婆逃着逃着隐身了");
            host.runOnServer(server -> {
                var player = player(server);
                var keeper = (Mob) server.overworld().getEntity(first);
                isTrue(keeper != null && keeper.isAlive(), "药婆逃开时就没了");
                closeUp(player, keeper);
                strike(player, LETHAL_DAMAGE);
            });
            record(context, host, directory, "slain", FALL);
            isTrue(host.computeOnServer(server -> {
                var keeper = server.overworld().getEntity(first);
                return keeper == null || !keeper.isAlive();
            }), "药婆挨了致命一下还活着");

            night(context, host, directory, EMPTY_NIGHT, "empty");
            isTrue(host.computeOnServer(server -> scene.site.actor(server.overworld(), STALL) == null),
                    "第 %d 夜药摊就来了人", EMPTY_NIGHT);

            walkIn(context, host, directory);
            isTrue(host.computeOnServer(server -> {
                var keeper = scene.site.actor(server.overworld(), STALL);
                return keeper != null && !keeper.getUUID().equals(first) && !keeper.isInvisible()
                        && keeper.entityTags().contains(TempleMarkets.SUCCESSOR);
            }), "第 %d 夜药摊没来新摊主", NEW_NIGHT);
            // 动过手的人这座庙的市永远不让进（TempleMarkets.retiring 记进 refused），上前打招呼是开不了案的：
            // 只在原机位多看一会儿新摊主站摊。
            record(context, host, directory, "successor-stay", HOLD);

            Files.writeString(directory.resolve("frames.tsv"), "frame\tpart\tkeeper\n" + String.join("\n", rows) + "\n");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private void strike(ServerPlayer player, float damage) {
        var level = player.level();
        var keeper = (Mob) level.getEntity(first);
        AttackEntityCallback.EVENT.invoker().interact(player, level, InteractionHand.MAIN_HAND, keeper, null);
        player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
        keeper.invulnerableTime = 0;
        keeper.hurtServer(level, level.damageSources().playerAttack(player), damage);
    }

    /** 药婆离摊位多远；人没了算没跑。 */
    private double gone(MinecraftServer server) {
        var keeper = server.overworld().getEntity(first);
        return keeper == null ? 0 : keeper.position().distanceTo(Vec3.atBottomCenterOf(scene.site.stall(STALL)));
    }

    /** 站着不动、转头跟着看；被挡住久了或离远了，就挪到近处看得见的地方。 */
    private void follow(ServerPlayer player, Mob target) {
        if (target == null) {
            return;
        }
        boolean seen = clear(player, player.position(), target) && player.distanceTo(target) <= FAR;
        lost = seen ? 0 : lost + 1;
        if (lost >= LOST_TICKS) {
            lost = 0;
            closeUp(player, target);
            return;
        }
        GhostMarketRecording.look(player, player.position(), target.position().add(0, CHEST, 0));
    }

    private static boolean clear(ServerPlayer player, Vec3 feet, Mob target) {
        var eye = feet.add(0, EYE, 0);
        return GhostMarketRecording.sees(player, eye, target.position().add(0, HEAD, 0))
                && GhostMarketRecording.sees(player, eye, target.position().add(0, CHEST, 0));
    }

    /** 挪到这个人身边看得见他、又尽量还在原来那一侧的地方（逃的人背着本人跑，换到另一侧会把他赶回来）。 */
    private static void closeUp(ServerPlayer player, Mob target) {
        var back = player.position().subtract(target.position()).multiply(1, 0, 1).normalize();
        Vec3 best = null;
        double top = 0;
        for (int angle = 0; angle < 360; angle += 15) {
            for (double lift = 0; lift <= 1.5; lift += 0.5) {
                double turn = Math.toRadians(angle);
                var side = new Vec3(Math.cos(turn), 0, Math.sin(turn));
                var feet = target.position().add(side.scale(CLOSE)).add(0, lift, 0);
                if (!player.level().noCollision(player, player.getDimensions(player.getPose()).makeBoundingBox(feet))
                        || !clear(player, feet, target)) {
                    continue;
                }
                double score = side.dot(back) - lift / 2;
                if (best == null || score > top) {
                    best = feet;
                    top = score;
                }
            }
        }
        GhostMarketRecording.look(player, best == null ? player.position() : best, target.position().add(0, CHEST, 0));
    }

    /** 第四夜：本人先站到药摊前看着，再照正式流程开市、补请，新摊主只能从看不见的地方走来。 */
    private void walkIn(ClientGameTestContext context, TestServerContext host, Path directory) {
        host.runOnServer(server -> {
            var player = player(server);
            var level = server.overworld();
            var markets = TempleMarkets.get(level);
            // 这时 scene.site 还是第二夜的。
            scene.clock(scene.site.dawn() + (NEW_NIGHT - EMPTY_NIGHT - 1) * (long) MidnightMarket.DAY
                    + MidnightMarket.MIDNIGHT);
            markets.tick(level);
            fly(player);
            aim(player);
            player.setYHeadRot(player.getYRot());
            isTrue(dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.seen(level, scene.site.stall(STALL)),
                    "本人站在药摊前却看不见摊位");
            var next = markets.open(player, markets.site(scene.altar));
            isTrue(next != null, "第 %d 夜没开市：%s", NEW_NIGHT, TempleMarkets.refusal);
            scene.site = next;
        });
        int shot = 0;
        boolean ready = false;
        for (int tick = 0; tick < WALK_WAIT && !ready; tick++) {
            boolean visible = host.computeOnServer(server -> {
                var player = player(server);
                TempleMarkets.fill(player, scene.site);
                var keeper = scene.site.actor(server.overworld(), STALL);
                if (keeper == null || !dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.onTheWay(keeper)
                        || player.distanceTo(keeper) > IN_SIGHT || !clear(player, player.position(), keeper)) {
                    return false;
                }
                isTrue(!keeper.isInvisible(), "新摊主走来的路上隐身了");
                isTrue("old_woman".equals(keeper.getAttached(StorySkins.SKIN)), "新摊主走来的路上不是自己的脸");
                return true;
            });
            if (visible || shot > 0) {
                host.runOnServer(server -> {
                    var player = player(server);
                    var keeper = scene.site.actor(server.overworld(), STALL);
                    if (keeper != null) {
                        GhostMarketRecording.look(player, player.position(), keeper.position().add(0, CHEST, 0));
                    }
                });
                record(context, host, directory, "successor-walks-in", 1, shot++);
            } else {
                context.waitTick();
            }
            ready = host.computeOnServer(server -> {
                var keeper = scene.site.actor(server.overworld(), STALL);
                return keeper != null && dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.ready(keeper);
            });
        }
        isTrue(ready, "等了 %d 刻新摊主还没走到摊后", WALK_WAIT);
        isTrue(shot >= MIN_WALK_FRAMES * EVERY, "新摊主走来只拍到 %d 刻", shot);
        host.runOnServer(server -> aim(player(server)));
    }

    /** 拨到第几夜子时、开市，回到同一机位看药摊。 */
    private void night(ClientGameTestContext context, TestServerContext host, Path directory, int night, String part) {
        host.runOnServer(server -> {
            var player = player(server);
            var level = server.overworld();
            var markets = TempleMarkets.get(level);
            long dawn = scene.site.dawn();
            scene.clock(dawn + (night - 1) * (long) MidnightMarket.DAY + MidnightMarket.MIDNIGHT);
            markets.tick(level);
            var current = markets.site(scene.altar);
            var next = current.phase() == TempleMarkets.Phase.OPEN && current.dawn() > dawn
                    ? current : MidnightScene.open(player, current);
            isTrue(next != null, "第 %d 夜没开市：%s（%s）", night, TempleMarkets.refusal, current.phase());
            scene.site = next;
            fly(player);
            aim(player);
        });
        record(context, host, directory, part, HOLD);
    }

    private void aim(ServerPlayer player) {
        GhostMarketRecording.look(player, camera, Vec3.atBottomCenterOf(scene.site.stall(STALL)).add(0, CHEST, 0));
        player.teleportTo(player.level(), camera.x, camera.y, camera.z, Set.of(), player.getYRot(), player.getXRot(),
                true /* resetCamera */);
    }

    private static void fly(ServerPlayer player) {
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
    }

    private void record(ClientGameTestContext context, TestServerContext host, Path directory, String part, int ticks) {
        record(context, host, directory, part, ticks, 0);
    }

    /** {@code from}：这一段已经拍过几刻，逐刻调用时隔几刻存一帧照样对得上。 */
    private void record(ClientGameTestContext context, TestServerContext host, Path directory, String part, int ticks,
                        int from) {
        for (int tick = from; tick < from + ticks; tick++) {
            context.waitTick();
            if (tick % EVERY == 0) {
                String keeper = host.computeOnServer(server -> {
                    var mob = scene.site.actor(server.overworld(), STALL);
                    return mob == null ? "-" : mob.getUUID().equals(first) ? "original" : "new";
                });
                var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", rows.size()));
                // 进度弹窗挡住摊子上方；聊天栏留着（散市、空摊的旁白要看得见）。
                context.runOnClient(client -> {
                    client.gui.toastManager().clear();
                    ClientFrames.capture(client, path, WIDTH, HEIGHT);
                });
                rows.add(rows.size() + "\t" + part + "\t" + keeper);
            }
        }
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
