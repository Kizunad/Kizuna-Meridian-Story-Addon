package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.YunxiPracticeBody;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import static dev.kizuna.meridian.story.fabric.YunxiForms.*;

/**
 * 按客户端每刻连续截图，录下直刺和斜劈命中的整段画面，供拼成视频比较打击表现。
 * 无界面环境渲染很慢，录制时把游戏调到每秒一刻，每刻都等得到新画面；表现跟游戏时间走，回放按每秒二十帧就是原速。
 * 启动参数 meridian.story.shots 为 off 时先写一份关掉镜头震动和视角冲击的配置，其余相同。
 */
public final class YunxiFeelClient implements ClientModInitializer {
    private enum Stage { ORIGIN, SETTLE, SETUP, RECORD, DRAIN, DONE }

    private record Take(String name, String form, CameraType camera, double reach) { }

    private static final String THRUST_FORM = "meridian_story:wind_thrust";
    private static final List<Take> TAKES = List.of(
            new Take("thrust-third", THRUST_FORM, CameraType.THIRD_PERSON_BACK, 2.4),
            new Take("cleave-third", CLEAVE, CameraType.THIRD_PERSON_BACK, 1.8),
            new Take("thrust-first", THRUST_FORM, CameraType.FIRST_PERSON, 2.4),
            new Take("cleave-first", CLEAVE, CameraType.FIRST_PERSON, 1.8));
    private static final String OFF = """
            camera_shake = false
            view_punch = false
            slow_motion = false
            flash = false
            """;
    private static final int TIMEOUT = 4000;
    private static final int ORIGIN_SETTLE = 40;
    private static final int LEAD_IN = 10;
    private static final int TAKE_TICKS = 50;
    private static final int COOLDOWN_GAP = 100;
    private static final float RECORD_TICK_RATE = 1;
    private static final float NORMAL_TICK_RATE = 20;
    /** 背后视角压低俯角，越过本人头顶看到身前的目标。 */
    private static final float THIRD_PITCH = 38;
    private final String label = System.getProperty("meridian.story.shots", "on");
    private final AtomicInteger pending = new AtomicInteger();
    private Stage stage = Stage.ORIGIN;
    private int take;
    private int frame;
    private int wait;
    private int ticks;

    @Override
    public void onInitializeClient() {
        if (!"yunxi-feel".equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        if ("off".equals(label)) {
            try {
                Path config = Path.of("config", "meridian-technique-feel.toml");
                Files.createDirectories(config.getParent());
                Files.writeString(config, OFF);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        if (stage == Stage.DONE) {
            return;
        }
        try {
            if (++ticks > TIMEOUT) {
                throw new IllegalStateException("打击表现录制超时 " + stage);
            }
            if (client.player == null || client.getSingleplayerServer() == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            advance(client);
        } catch (RuntimeException failure) {
            finish(client, failure.toString());
        }
    }

    private void advance(Minecraft client) {
        var server = client.getSingleplayerServer();
        UUID id = client.player.getUUID();
        switch (stage) {
            case ORIGIN -> {
                server.submit(() -> YunxiScrolls.origin(server.getPlayerList().getPlayer(id), GraveVisits.ORIGIN))
                        .join();
                stage = Stage.SETTLE;
            }
            case SETTLE -> {
                if (++wait >= ORIGIN_SETTLE) {
                    wait = 0;
                    client.gui.setScreen(null);
                    server.submit(() -> prepare(server.getPlayerList().getPlayer(id))).join();
                    stage = Stage.SETUP;
                }
            }
            case SETUP -> {
                // 每段换一头牛、切好视角，等上一段的冷却走完再开录。
                Take current = TAKES.get(take);
                if (wait == 0) {
                    client.options.setCameraType(current.camera());
                    // 第三人称藏掉界面；第一人称留着，藏界面会连手里的剑一起藏掉。
                    boolean hide = current.camera() != CameraType.FIRST_PERSON;
                    if (client.gui.hud.isHidden() != hide) {
                        client.gui.hud.toggle();
                    }
                    server.submit(() -> target(server.getPlayerList().getPlayer(id), current.reach())).join();
                }
                if (++wait >= COOLDOWN_GAP) {
                    wait = 0;
                    frame = 0;
                    server.submit(() -> server.tickRateManager().setTickRate(RECORD_TICK_RATE)).join();
                    stage = Stage.RECORD;
                }
            }
            case RECORD -> record(client, id);
            case DRAIN -> {
                if (pending.get() == 0) {
                    finish(client, "");
                }
            }
            default -> { }
        }
    }

    private void record(Minecraft client, UUID id) {
        Take current = TAKES.get(take);
        if (current.camera() == CameraType.THIRD_PERSON_BACK) {
            client.player.setXRot(THIRD_PITCH);
        } else {
            client.player.setXRot(0);
        }
        if (client.gui.screen() != null) {
            throw new IllegalStateException("画面被界面挡住 " + client.gui.screen().getClass().getSimpleName());
        }
        if (frame == LEAD_IN) {
            var server = client.getSingleplayerServer();
            server.submit(() -> start(server.getPlayerList().getPlayer(id), current.form())).join();
        }
        capture(client, current.name(), frame);
        if (++frame >= TAKE_TICKS) {
            var server = client.getSingleplayerServer();
            server.submit(() -> server.tickRateManager().setTickRate(NORMAL_TICK_RATE)).join();
            take++;
            if (take >= TAKES.size()) {
                stage = Stage.DRAIN;
            } else {
                stage = Stage.SETUP;
            }
        }
    }

    private static void prepare(ServerPlayer player) {
        // 生存模式的真炁剑手，会直刺和斜劈，主手铁剑。
        player.setGameMode(GameType.SURVIVAL);
        YunxiPracticeBody.practitioner(player);
        var service = TechniqueFabric.service();
        service.learn(player.getUUID(), THRUST_FORM);
        service.learn(player.getUUID(), CLEAVE);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
    }

    private static void target(ServerPlayer player, double reach) {
        // 清掉上一段的牛，在正前方够得着的地方放一头不会动的。
        var level = player.level();
        for (Cow old : level.getEntitiesOfClass(Cow.class, player.getBoundingBox().inflate(reach + reach))) {
            old.discard();
        }
        Vec3 look = player.getLookAngle().multiply(1, 0, 1).normalize();
        Vec3 spot = player.position().add(look.scale(reach));
        var cow = new Cow(EntityTypes.COW, level);
        cow.setPos(spot.x, spot.y, spot.z);
        cow.setNoAi(true /* noAi */);
        if (!level.addFreshEntity(cow)) {
            throw new IllegalStateException("录制目标未生成");
        }
        YunxiPracticeBody.fill(player);
    }

    private static void start(ServerPlayer player, String form) {
        var outcome = cast(player, form);
        if (!outcome.hasBinding()) {
            throw new IllegalStateException("录制起手失败 " + form + " " + outcome);
        }
    }

    private void capture(Minecraft client, String name, int index) {
        pending.incrementAndGet();
        String file = String.format("../feel-%s-%s-%03d.png", label, name, index);
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(Path.of(file));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            } finally {
                pending.decrementAndGet();
            }
        });
    }

    private void finish(Minecraft client, String error) {
        stage = Stage.DONE;
        try {
            Files.writeString(Path.of("../clienttest-results.txt"), "success=" + error.isEmpty() + "\nerror=" + error);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        client.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
        client.stop();
    }
}
