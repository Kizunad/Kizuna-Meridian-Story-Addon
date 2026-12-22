package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.server.StoryProgress;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 周前辈被打死的真客户端录像（用户 12-18：周前辈能打死，死后永不再来，长线没透露的断刃从他身上掉出来）：
 * 平地上建好剑冢，本人以守墓人出身登记、签拨到他来的那一趟，等他走到碑前站定；空手打两下（掉血、还手），
 * 再一下打死，接着看他倒下、断刃落地。每两刻存一帧到 ../grave-friend-slain-frames/，frames.tsv 记世界刻、
 * 他的血量、地上的断刃数。
 */
public final class GraveSlainRecording implements FabricClientGameTest {
    static final String SCENE = "grave-friend-slain";
    /** 帧目录：-PstoryFramesDir 给了就写到那里（kz 收尾清 build 也不丢），不给写 ../grave-friend-slain-frames。 */
    private static final Path FRAMES = Path.of(System.getProperty("meridian.story.frames",
            "../grave-friend-slain-frames"));
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;
    private static final BlockPos NORTH_WEST = new BlockPos(-20, 64, -20);
    private static final int BUILD_TIMEOUT = 2400;
    private static final int GIFT_TIMEOUT = 1200;
    /** 签要在冢前待满一签（{@link GraveVisits#DRAW}）才抽，他再从没人看见的地方走来；录像机上服务端常落后一两百刻。 */
    private static final int ARRIVE_TIMEOUT = 7200;
    private static final int SEARCH = 2000;
    private static final int DISTANT = 100;
    private static final int SETTLE = 40;
    private static final int TICKS = 260;
    private static final int EVERY = 2;
    private static final int[] HITS = {30, 80};
    private static final int LETHAL = 150;
    /** 挨了两下以后他会贴到本人跟前、绕到镜头外；致命一下前这么多刻把他请回碑前站住，本人退回原处看着他。 */
    private static final int REFRAME = 20;
    /** 镜头往他脚下压一点，倒下和落地的断刃都在画面中间。 */
    private static final double AIM = 0.5;
    private static final float LETHAL_DAMAGE = 10_000F;
    /** 站远一点：断刃落地后不给本人一伸手就捡走，画面里要看得见它躺在地上。 */
    private static final int STANDOFF = 3;
    private static final float WEST = 90;
    /** 等他来时背对空坪（同 GraveGameTest.move）：有人盯着那一格，来客不在那里现身。 */
    private static final float EAST = -90;
    private static final int WAITING = 1;
    private static final double LOOK_AROUND = 8;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("time set noon");
            host.runCommand("weather clear");
            host.runCommand("gamerule advance_time false");
            String reserved = host.computeOnServer(server -> {
                var level = server.overworld();
                level.getChunkAt(NORTH_WEST);
                return GraveSite.get(level).reserve(level, NORTH_WEST).toString();
            });
            waitFor(context, host, BUILD_TIMEOUT, server -> {
                var site = GraveSite.get(server.overworld());
                site.advance(server.overworld());
                return site.anchor().isPresent();
            }, "平地没有建成剑冢：" + reserved);
            // 守墓人出身：登记冢主、交开局遗物。
            host.runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                    "meridian debug origin set " + player(server).getScoreboardName() + " " + GraveVisits.ORIGIN));
            waitFor(context, host, GIFT_TIMEOUT, server -> grave(player(server)) != null
                    && grave(player(server)).getDelivered() == GraveItems.GIFTS.size(), "开局遗物没交齐");
            // 签拨到下一回该周前辈来的前一签，本人走远过一天再回冢前，等他走来站定。
            host.runOnServer(server -> {
                var player = player(server);
                player.setGameMode(GameType.CREATIVE);
                var site = GraveSite.get(player.level());
                selectFriend(player, site);
                stand(player, site.guest().east(DISTANT), WEST);
                StoryRaidFixture.passDay(player);
            });
            context.waitTicks(SETTLE);
            host.runOnServer(server -> {
                var player = player(server);
                stand(player, GraveSite.get(player.level()).guest().east(WAITING), EAST);
            });
            try {
                waitFor(context, host, ARRIVE_TIMEOUT, server -> friend(player(server)) instanceof Mob friend
                        && HumanoidVisitors.ready(friend), "周前辈没走到冢前");
            } catch (IllegalStateException late) {
                throw new IllegalStateException(late.getMessage() + "：" + host.computeOnServer(server -> {
                    var player = player(server);
                    var grave = grave(player);
                    var friend = friend(player);
                    return "签 " + grave.getVisits() + " " + grave.getLot() + "，来客 " + GraveVisits.visitor(player, grave)
                            + (friend == null ? " 不在" : " 在 " + friend.blockPosition() + " ready="
                            + HumanoidVisitors.ready(friend)) + "，本人 " + player.blockPosition() + "，空坪 "
                            + GraveSite.get(player.level()).guest();
                }), late);
            }
            host.runOnServer(server -> {
                var player = player(server);
                var site = GraveSite.get(player.level());
                // 本人退回碑前东边三格面朝西，正对他；遗物收起来，空手打。
                stand(player, site.guest().east(STANDOFF), WEST);
                player.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
                StoryPoses.face(friend(player), player.position());
            });
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                if (!client.gui.hud.isHidden()) {
                    client.gui.hud.toggle();
                }
            });
            context.waitTicks(SETTLE);
            world.getConnection().waitForChunksRender();
            record(context, host);
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void record(ClientGameTestContext context, TestServerContext host) throws IOException {
        var directory = Files.createDirectories(FRAMES);
        var rows = new ArrayList<String>();
        var friend = host.computeOnServer(server -> friend(player(server)).getUUID());
        for (int tick = 0; tick < TICKS; tick++) {
            int now = tick;
            for (int hit : HITS) {
                if (now == hit) {
                    host.runOnServer(server -> {
                        var player = player(server);
                        player.attack(server.overworld().getEntity(friend));
                        player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                    });
                }
            }
            // 挨打的还手反应不看 NoAi，照样把他往本人跟前带；致命一下前这几刻每刻都把他钉回碑前。
            if (now >= LETHAL - REFRAME && now <= LETHAL) {
                boolean first = now == LETHAL - REFRAME;
                host.runOnServer(server -> {
                    var player = player(server);
                    var level = server.overworld();
                    if (level.getEntity(friend) instanceof Mob guest) {
                        var site = GraveSite.get(level);
                        var spot = site.guest();
                        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types
                                .MOTION_BLOCKING_NO_LEAVES, spot.getX(), spot.getZ());
                        guest.getNavigation().stop();
                        guest.setNoAi(true);
                        guest.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                        guest.teleportTo(spot.getX() + 0.5, y, spot.getZ() + 0.5);
                        if (first) {
                            stand(player, spot.east(STANDOFF), WEST);
                            GhostMarketRecording.look(player, player.position(),
                                    new net.minecraft.world.phys.Vec3(spot.getX() + 0.5, y + AIM, spot.getZ() + 0.5));
                        }
                        StoryPoses.face(guest, player.position());
                    }
                });
            }
            if (now == LETHAL) {
                host.runOnServer(server -> {
                    var player = player(server);
                    var level = server.overworld();
                    if (level.getEntity(friend) instanceof Mob guest) {
                        player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                        guest.invulnerableTime = 0;
                        guest.hurtServer(level, level.damageSources().playerAttack(player), LETHAL_DAMAGE);
                        // 他挨了打会凑到本人跟前，断刃就落在脚边，默认十刻后本人一碰就收走了；录像里要它一直躺着。
                        groundBlades(player).forEach(ItemEntity::setNeverPickUp);
                    }
                });
            }
            context.waitTick();
            if (tick % EVERY == 0) {
                String state = host.computeOnServer(server -> {
                    var level = server.overworld();
                    var guest = level.getEntity(friend);
                    String health = guest instanceof Mob mob ? String.valueOf(mob.getHealth()) : "gone";
                    String apart = guest == null ? "-"
                            : String.format(Locale.ROOT, "%.2f", guest.distanceTo(player(server)));
                    return level.getGameTime() + "\t" + health + "\t" + apart + "\t" + blades(player(server));
                });
                var path = directory.resolve(String.format(Locale.ROOT, "frame-%04d.png", rows.size()));
                context.runOnClient(client -> {
                    client.gui.toastManager().clear();
                    ClientFrames.capture(client, path, WIDTH, HEIGHT);
                });
                rows.add(rows.size() + "\t" + state);
            }
        }
        Files.writeString(directory.resolve("frames.tsv"), "frame\tworld_tick\thealth\tapart\tblades_on_ground\n"
                + String.join("\n", rows) + "\n");
        String outcome = host.computeOnServer(server -> {
            var player = player(server);
            var guest = server.overworld().getEntity(friend);
            return (guest == null || !guest.isAlive()) + " " + grave(player).getFriendSlain() + " " + blades(player);
        });
        isTrue(outcome.startsWith("true true ") && !outcome.endsWith(" 0"),
                "周前辈没死、没记已故或断刃没落地（死了 已故 地上断刃）：%s", outcome);
    }

    private static long blades(ServerPlayer player) {
        return groundBlades(player).size();
    }

    private static java.util.List<ItemEntity> groundBlades(ServerPlayer player) {
        var site = GraveSite.get(player.level());
        return player.level().getEntitiesOfClass(ItemEntity.class, new AABB(site.guest()).inflate(LOOK_AROUND),
                item -> item.getItem().is(GraveItems.FRAGMENT));
    }

    private static void selectFriend(ServerPlayer player, GraveSite site) {
        var bodies = new StoryBodies();
        var body = bodies.read(player).orElseThrow();
        var progress = StoryProgress.read(body);
        var grave = progress.getGrave();
        for (int visit = grave.getVisits() + 1; visit < SEARCH; visit++) {
            if (GraveVisits.lot(player, site, visit).equals("friend")) {
                // 长线还没透露：断刃才会从他身上掉出来。
                var prepared = grave.toBuilder().setVisits(visit - 1).setLastFragment(visit - 1).build();
                isTrue(bodies.write(player, body, progress.toBuilder().setGrave(prepared).build()), "签没拨成");
                return;
            }
        }
        throw new IllegalStateException("没找到周前辈那一签");
    }

    private static GraveKeeper grave(ServerPlayer player) {
        return new StoryBodies().read(player).map(body -> StoryProgress.read(body).getGrave()).orElse(null);
    }

    private static Mob friend(ServerPlayer player) {
        var grave = grave(player);
        return grave == null ? null : player.level().getEntity(GraveVisits.visitor(player, grave)) instanceof Mob mob
                ? mob : null;
    }

    private static void stand(ServerPlayer player, BlockPos feet, float yaw) {
        var level = player.level();
        level.getChunkAt(feet);
        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                feet.getX(), feet.getZ());
        player.teleportTo(level, feet.getX() + 0.5, y, feet.getZ() + 0.5, Set.of(), yaw, 0, true /* resetCamera */);
    }

    private static void waitFor(ClientGameTestContext context, TestServerContext host, int timeout,
                                java.util.function.Function<MinecraftServer, Boolean> done, String failure) {
        for (int tick = 0; tick < timeout; tick++) {
            if (host.computeOnServer(done::apply)) {
                return;
            }
            context.waitTick();
        }
        throw new IllegalStateException(failure + "（等了 " + timeout + " 刻）");
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
