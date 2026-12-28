package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.origin.fabric.client.StoryOriginCards;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import dev.kizuna.meridian.story.server.WagerRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 坠星赌剑的真客户端录像：本人坐满三天榜首，按着 W 走近费听潮，他当面提赌剑，聊天里真点应下；真伤对打，本人只用走位键和
 * 攻击键，先站着硬砍一阵，再改成见他起手就退；他认输交剑、换铁剑，再拍夜里场边的两盏灯。硬砍那一阵会伤到手、剑脱手，录像要录到打赢：
 * 换打法之前、血低过一半、躲着打时剑又脱了手，都由服务端把伤养好、剑放回手里，日志里各记一行。
 * 每刻从侧面（side）和本人背后（back）各存一帧，frames.tsv 记那一刻的段落、两人的血和他手里的剑。
 */
public final class WagerRecording implements FabricClientGameTest {
    static final String SCENE = "wuxia-wager";
    private static final Path FRAMES = Path.of(System.getProperty("meridian.story.frames", "../wuxia-wager-frames"));
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int READY = 1200;
    private static final int WALK = 200;
    private static final int READING = 50;
    /** 站着硬砍这么久，再改成躲着打。 */
    private static final int STAND = 260;
    private static final int FIGHT = 3600;
    /** 他起手时退到这么远才停；离场地中心这么远以内才往后退。 */
    private static final double BACK_OFF = 4;
    private static final double ROOM = 7;
    /** 脱手的剑在这么远以内找。 */
    private static final double DROPPED = 24;
    private static final int AFTER = 120;
    /** 侧面机位离两人中点至少这么远，两人隔得开就按间距再退。 */
    private static final double SIDE_NEAR = 4.5;
    private static final double SIDE_RISE = 0.6;
    /** 侧面机位每刻往该在的地方挪这么一截，不跟着步子抖。 */
    private static final double SIDE_EASE = 0.15;
    private static final int NIGHT = 70;
    /** 练武场放在出生点西边这么远。 */
    private static final int WEST = 130;
    /** 从东边这么远走过去：还在石台上，再远一格就掉到台下。 */
    private static final double START = 8;
    private static final double CLOSE = 2.4;
    private final ChatChoices choices = new ChatChoices(WuxiaRoad.ACTION);
    private final StoryBodies bodies = new StoryBodies();
    private final List<String> rows = new ArrayList<>();
    private static volatile View view;
    /** 夜里拍灯：两盏灯各一个机位，人站在机位背后，不进画面。 */
    private static final double LAMP_NEAR = 3.5;
    private static final double LAMP_RISE = 0.4;
    private static final int LAMP_PLAYER = 6;
    private final List<View> lamps = new ArrayList<>();
    private Vec3 side;
    private Vec3 middle;
    private ClientGameTestContext context;
    private TestServerContext host;
    private UUID fei;

    /** 侧面机位，朝向按原版的度数。 */
    public record View(double x, double y, double z, float yaw, float pitch) { }

    /** 此刻的侧面机位，不在拍侧面就是空；录像相机 mixin 来取。 */
    public static View view() {
        return view;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        this.context = context;
        choices.listen();
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            host = world.getServer();
            Files.createDirectories(FRAMES.resolve("side"));
            Files.createDirectories(FRAMES.resolve("back"));
            prepare();
            until(READY, "费听潮没到场", () -> host.computeOnServer(server ->
                    WuxiaRiver.GROUND.actor(server.overworld()).isPresent()));
            context.runOnClient(client -> opponent(client).ifPresent(entity ->
                    client.player.lookAt(Anchor.EYES, entity.getEyePosition())));
            context.waitTicks(READING);
            world.getConnection().waitForChunksRender();
            context.runOnClient(client -> {
                // 开局那条问去向的邀请和赌剑同一个动作名，不放下会被当成他已经开口。
                choices.dismiss();
                client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
                // 问去向时聊天框会自己打开，开着就走不动。
                client.gui.setScreen(null);
            });
            try {
                film();
            } finally {
                Files.writeString(FRAMES.resolve("frames.tsv"), "frame\tpart\tplayer\tfei\tsword\n"
                        + String.join("\n", rows) + "\n");
            }
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private void film() {
        var input = context.getInput();
        input.holdKey(options -> options.keyUp);
        roll("走近", WALK, "走到跟前他没提赌剑", () -> {
            if (context.computeOnClient(client -> client.gui.screen() != null)) {
                // 半路又有界面弹出来，按键已经被松开：合上重新按住。
                context.runOnClient(client -> client.gui.setScreen(null));
                input.releaseKey(options -> options.keyUp);
                input.holdKey(options -> options.keyUp);
            }
            // 他隔着六格就开口，应约要到跟前。
            boolean near = distance() < CLOSE + 1;
            if (near) {
                input.releaseKey(options -> options.keyUp);
            }
            return near && choices.offered();
        });
        input.releaseKey(options -> options.keyUp);
        roll("说条件", READING);
        roll("选", READY, "聊天里找不到赌剑的选项", () -> context.computeOnClient(choices::locate));
        roll("选", READING);
        context.runOnClient(client -> {
            choices.click(client);
            client.gui.setScreen(null);
        });
        roll("开打", READING, "应下以后没开场", this::active);
        boolean[] keys = new boolean[Step.values().length];
        // 先站着硬砍一阵，看他让开、还手；再改成见他起手就退，等这一剑过去再上。
        roll("硬砍", STAND, () -> fight(keys, false /* evading */));
        isTrue(active(), "硬砍那一阵就分出了胜负");
        host.runOnServer(server -> recover(player(server)));
        roll("躲着打", FIGHT, "打了三分钟没分出胜负", () -> {
            // 先问分没分胜负：他认输时说的话不能被下面清掉。
            if (!active()) {
                return true;
            }
            fight(keys, true /* evading */);
            return false;
        });
        hold(keys, null);
        roll("交剑", AFTER);
        String end = host.computeOnServer(server -> {
            var held = WuxiaRiver.GROUND.actor(server.overworld()).orElseThrow().getMainHandItem();
            return StoryDivine.bears(player(server), StoryDivine.FALLING_STAR) && held.is(Items.IRON_SWORD) ? ""
                    : "本人有坠星 " + StoryDivine.bears(player(server), StoryDivine.FALLING_STAR) + "，他手里 " + held;
        });
        isTrue(end.isEmpty(), "赌赢了剑没换手：%s", end);
        until(READY, "场边没立起两盏灯", () -> host.computeOnServer(server ->
                RiverLanterns.lamps(server.overworld()).size() == 2));
        host.runCommand("time set midnight");
        lamps.addAll(host.computeOnServer(server -> {
            var player = player(server);
            var center = WuxiaRiver.GROUND.center(server.overworld()).orElseThrow();
            var spots = new ArrayList<View>();
            for (var lamp : RiverLanterns.lamps(server.overworld())) {
                var eye = Vec3.atCenterOf(lamp);
                var in = Vec3.atCenterOf(center).subtract(eye).multiply(1, 0, 1).normalize();
                var at = eye.add(in.scale(LAMP_NEAR)).add(0, LAMP_RISE, 0);
                spots.add(looking(at, eye));
                var feet = server.overworld().getHeightmapPos(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        BlockPos.containing(eye.add(in.scale(LAMP_PLAYER))));
                player.teleportTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
                player.lookAt(Anchor.EYES, eye);
            }
            return spots;
        }));
        fei = null;
        roll("夜里的灯", NIGHT);
    }

    /** 走位的四个键。 */
    private enum Step { FORWARD, BACK, LEFT, RIGHT }

    /** 只按着这一个走位键，空就是全松开。 */
    private void hold(boolean[] held, Step step) {
        var input = context.getInput();
        for (var each : Step.values()) {
            boolean want = each == step;
            if (want == held[each.ordinal()]) {
                continue;
            }
            held[each.ordinal()] = want;
            Function<Options, KeyMapping> key =
                    options -> switch (each) {
                        case FORWARD -> options.keyUp;
                        case BACK -> options.keyDown;
                        case LEFT -> options.keyLeft;
                        case RIGHT -> options.keyRight;
                    };
            if (want) {
                input.holdKey(key);
            } else {
                input.releaseKey(key);
            }
        }
    }

    /** 这一刻怎么打：够得着、冷却满了就砍，够不着就上前；要躲的话，他错步、起手时只管退。 */
    private void fight(boolean[] held, boolean evading) {
        // 聊天框挡着两人下半身，对打时收掉。
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false /* clearSentHistory */));
        boolean threatened = evading && host.computeOnServer(server -> {
            var id = player(server).getUUID();
            return StoryChat.wuxia.river.slipping(id) || StoryChat.wuxia.river.casting(id).isPresent();
        });
        if (threatened) {
            hold(held, distance() < BACK_OFF ? retreat() : null);
        } else {
            boolean near = distance() < CLOSE;
            hold(held, near ? null : Step.FORWARD);
            if (near && context.computeOnClient(client -> client.player.getAttackStrengthScale(0) >= 1)) {
                context.getInput().pressKey(options -> options.keyAttack);
            }
        }
        host.runOnServer(server -> {
            var player = player(server);
            boolean disarmed = evading && !player.getMainHandItem().is(Items.DIAMOND_SWORD);
            if (disarmed || player.getHealth() < player.getMaxHealth() / 2) {
                recover(player);
            }
        });
    }

    /** 伤养好，脱手的剑放回手里。原版 heal 救不回打残的手，手残着剑还会再掉。 */
    private void recover(ServerPlayer player) {
        System.out.printf("[赌剑录像] 第 %d 帧替本人养好伤：血 %.2f，手里 %s%n", rows.size(), player.getHealth(),
                player.getMainHandItem());
        bodies.mend(player, "meridian_story:wager_recording");
        if (player.getMainHandItem().is(Items.DIAMOND_SWORD)) {
            return;
        }
        player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(DROPPED),
                item -> item.getItem().is(Items.DIAMOND_SWORD)).forEach(Entity::discard);
        player.getInventory().clearOrCountMatchingItems(stack -> stack.is(Items.DIAMOND_SWORD), -1,
                player.inventoryMenu.getCraftSlots());
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_SWORD));
    }

    /** 往后退；再退就快出场子了，改往靠场地中心的那一侧让。 */
    private Step retreat() {
        return host.computeOnServer(server -> {
            var player = player(server);
            var center = Vec3.atCenterOf(WuxiaRiver.GROUND.center(server.overworld()).orElseThrow());
            var out = player.position().subtract(center).multiply(1, 0, 1);
            var back = Vec3.directionFromRotation(0, player.getYRot()).scale(-BACK_OFF);
            if (out.add(back).length() < ROOM) {
                return Step.BACK;
            }
            // 本人左手边。
            var left = new Vec3(-back.z, 0, back.x);
            return out.dot(left) < 0 ? Step.LEFT : Step.RIGHT;
        });
    }

    // ---- 备场 ----

    private void prepare() {
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        host.runCommand("gamerule advance_time false");
        host.runCommand("effect give @a saturation infinite 255 true");
        host.runOnServer(server -> {
            var commands = server.getCommands();
            commands.performPrefixedCommand(server.createCommandSourceStack(), "meridian debug origin set "
                    + player(server).getScoreboardName() + " " + PhysiqueScene.ORDINARY);
            // 和平难度下他打不到人；野怪碰到任一方都算搅场。
            server.setDifficulty(Difficulty.NORMAL, true /* forced */);
            var level = server.overworld();
            level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.SPAWN_MONSTERS, false, server);
            var enemies = new ArrayList<Entity>();
            level.getAllEntities().forEach(entity -> {
                if (entity instanceof Enemy) {
                    enemies.add(entity);
                }
            });
            enemies.forEach(Entity::discard);
        });
        until(READY, "剧情进度没接上", () -> host.computeOnServer(server -> StoryChat.wuxia.records
                .read(player(server)).isPresent() && CrisisEncounters.current(player(server)).isPresent()));
        host.runOnServer(server -> {
            var player = player(server);
            var scene = new WuxiaScene(player, player.blockPosition().east(WEST));
            var bell = scene.village.bell();
            var origin = new BlockPos(bell.getX() - WEST, WuxiaRiverClient.RIVER_FLOOR,
                    bell.getZ() - WuxiaRiverClient.ANCHOR.getZ());
            WuxiaRiverClient.place(player.level(), origin);
            WuxiaRiver.assign(player.level(), origin.offset(WuxiaRiverClient.ANCHOR));
            StoryChat.wuxia.records.change(player, (journey, day) -> {
                long then = day - WagerRules.SETTLED_DAYS;
                var next = WuxiaRules.start(journey, WuxiaRules.Path.SWORD, WuxiaRules.Path.SWORD.aptitude)
                        .flatMap(WuxiaRules::introduce).flatMap(met -> WuxiaRules.settle(met, Fare.REFUND));
                for (var master : List.of(Master.HE_DENGCAO, Master.YE_TINGJIANG, Master.GUAN_BOSHENG,
                        Master.JIANG_ZHAOYAN, Master.FEI_TINGCHAO)) {
                    next = next.map(climbed -> WuxiaRules.finish(climbed, master, Outcome.WON, then));
                }
                return next;
            });
            isTrue(StoryChat.wuxia.records.read(player).orElseThrow().getSeat() == WuxiaRules.FIRST_SEAT,
                    "备场没坐上榜首");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_SWORD));
            var post = WuxiaRiver.GROUND.post(player.level()).orElseThrow();
            scene.move(post.east((int) START));
            // 有人看着岗位他就不现身：先背过身，等他到了再转回来。
            scene.turnFrom(post);
            fei = WuxiaRiver.GROUND.identity(WuxiaRiver.GROUND.center(player.level()).orElseThrow());
        });
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            // 场子中间是石台，追下台阶还得上得来。
            client.options.autoJump().set(true);
        });
    }

    // ---- 逐刻 ----

    private void roll(String part, int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            frame(part);
        }
    }

    private void roll(String part, int ticks, Runnable act) {
        for (int tick = 0; tick < ticks; tick++) {
            act.run();
            frame(part);
        }
    }

    private void roll(String part, int limit, String fault, BooleanSupplier done) {
        for (int tick = 0; tick < limit; tick++) {
            if (done.getAsBoolean()) {
                return;
            }
            frame(part);
        }
        throw new IllegalStateException(fault);
    }

    /** 眼睛跟着他，走一刻，存一帧。 */
    private void frame(String part) {
        context.runOnClient(client -> opponent(client).ifPresent(entity ->
                client.player.lookAt(Anchor.EYES, entity.getEyePosition())));
        context.waitTick();
        String name = String.format(Locale.ROOT, "frame-%05d.png", rows.size());
        context.runOnClient(client -> {
            client.gui.toastManager().clear();
            closeLots(client);
            if (!lamps.isEmpty()) {
                shoot(client, lamps.get(0), "back", name);
                shoot(client, lamps.get(1), "side", name);
                return;
            }
            ClientFrames.capture(client, FRAMES.resolve("back").resolve(name), WIDTH, HEIGHT);
            var opponent = opponent(client);
            if (opponent.isPresent()) {
                shoot(client, beside(client.player.position(), opponent.get().position()), "side", name);
            }
        });
        rows.add(rows.size() + "\t" + part + "\t" + host.computeOnServer(server -> {
            var actor = WuxiaRiver.GROUND.actor(server.overworld());
            return player(server).getHealth() + "\t" + actor.map(mob -> mob.getHealth() + "\t"
                    + mob.getMainHandItem()).orElse("-\t-");
        }));
    }

    private static void shoot(Minecraft client, View from, String folder, String name) {
        view = from;
        try {
            ClientFrames.capture(client, FRAMES.resolve(folder).resolve(name), WIDTH, HEIGHT);
        } finally {
            view = null;
        }
    }

    /** 出身候选的签筒会自己弹出来盖住画面：合上。 */
    private static void closeLots(Minecraft client) {
        if (StoryOriginCards.lotsOpen(client.gui.screen())) {
            client.gui.setScreen(null);
        }
    }

    /** 站到两人连线的一侧看中点。 */
    private View beside(Vec3 self, Vec3 other) {
        var gap = other.subtract(self).multiply(1, 0, 1);
        var eye = self.add(other).scale(0.5).add(0, 1, 0);
        var across = new Vec3(-gap.z, 0, gap.x).normalize().scale(Math.max(SIDE_NEAR, gap.length()));
        var spot = eye.add(across).add(0, SIDE_RISE, 0);
        side = side == null ? spot : side.lerp(spot, SIDE_EASE);
        middle = middle == null ? eye : middle.lerp(eye, SIDE_EASE);
        return looking(side, middle);
    }

    /** 站在 at 看着 target。 */
    private static View looking(Vec3 at, Vec3 target) {
        var look = target.subtract(at);
        return new View(at.x, at.y, at.z, (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                (float) -Math.toDegrees(Math.atan2(look.y, look.horizontalDistance())));
    }

    private void until(int limit, String fault, BooleanSupplier done) {
        for (int tick = 0; tick < limit; tick++) {
            if (done.getAsBoolean()) {
                return;
            }
            context.waitTick();
        }
        throw new IllegalStateException(fault);
    }

    private java.util.Optional<Entity> opponent(Minecraft client) {
        for (var entity : client.level.entitiesForRendering()) {
            if (entity.getUUID().equals(fei)) {
                return java.util.Optional.of(entity);
            }
        }
        return java.util.Optional.empty();
    }

    private double distance() {
        return context.computeOnClient(client -> opponent(client).map(entity -> (double) client.player
                .distanceTo(entity)).orElse(Double.MAX_VALUE));
    }

    private boolean active() {
        return host.computeOnServer(server -> StoryChat.wuxia.river.active(player(server).getUUID()));
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
