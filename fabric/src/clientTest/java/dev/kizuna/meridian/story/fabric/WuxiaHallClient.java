package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.Vec3;

/**
 * 第三席实拍：超平坦世界里在村钟西边放下用户搭的白苇馆（江湖布局用的同一份模板），院子定在馆中练武的空场。
 * 平常出身问剑、证钱已退，第五、第四席照正式擂约的结果记下；人到院子里，潜行找关泊声说话，他先说定收手规矩，
 * 真点 [依规矩比一场] 开场，拍一张；再隔开了打三下占第三席，跑一遍 /meridian progression jianghu，拍席次存档
 * （这一屏里有「榜上近况」：他败后在养伤）。然后再找他说话拍见面话，回钟边点钟拍传闻。
 */
public final class WuxiaHallClient implements ClientModInitializer {
    private enum Stage { PREPARE, ARRIVE, TALK, AGREE, FIGHT, WON, GREET, BELL, DONE }

    private static final String SCENE = "wuxia_hall";
    private static final int LIMIT = 8000;
    private static final int SETTLE = 24;
    private static final int AWAY = 96;
    /** 白苇馆放在钟西边这么远，不压钟边三人。 */
    private static final int HALL_WEST = 110;
    /** 超平坦地面在 y −61（草皮），模板地面那一层是第 2 层：脚下第 3 层对齐 y −60。 */
    private static final int HALL_FLOOR = -63;
    /** 模板里院子当中那一格（无旋转）。 */
    private static final BlockPos COURTYARD = new BlockPos(38, 3, 32);
    private static final Identifier TEMPLATE = Identifier.parse("meridian_story:jianghu/baiwei_guan");
    private static final int VIEW_BACK = 3;
    private static final int BACK_OFF = 5;
    /** 隔开一串连击要等多久：新开的世界里他的成长等级是 0，照表里第 0 档的连击时限再多等 10 刻。 */
    private static final int APART = SeatRules.defaults().tier(Master.GUAN_BOSHENG, 0).ticks(SeatRules.CHAIN) + 10;
    private final ChatChoices choices = new ChatChoices(WuxiaRoad.ACTION);
    private Stage stage = Stage.PREPARE;
    private boolean capturing;
    private WuxiaScene scene;
    private BlockPos center;
    private java.util.UUID id;
    private int ticks;
    private int steady;
    private int wait;
    private boolean rung;

    @Override
    public void onInitializeClient() {
        if (SCENE.equals(System.getProperty("meridian.story.scene"))) {
            choices.listen();
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        }
    }

    private void tick(Minecraft client) {
        if (stage == Stage.DONE || capturing) {
            return;
        }
        try {
            if (++ticks > LIMIT) {
                throw new IllegalStateException("白苇馆实拍超时 " + stage);
            }
            var server = client.getSingleplayerServer();
            if (server == null || client.player == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            id = client.player.getUUID();
            advance(client, server);
        } catch (RuntimeException failed) {
            finish(client, failed.toString());
        }
    }

    private void advance(Minecraft client, MinecraftServer server) {
        switch (stage) {
            case PREPARE -> {
                if (server.submit(() -> prepare(player(server))).join()) {
                    stage = Stage.ARRIVE;
                }
            }
            case ARRIVE -> {
                // 人到院子里，等关泊声到场、院子画好。
                boolean there = server.submit(() -> WuxiaHall.actor(server.overworld()).isPresent()).join();
                if (!there || !client.levelRenderer.isSectionCompiledAndVisible(center)) {
                    steady = 0;
                    return;
                }
                if (++steady < SETTLE) {
                    return;
                }
                steady = 0;
                client.options.setCameraType(CameraType.FIRST_PERSON);
                client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
                server.submit(this::talk).join();
                stage = Stage.TALK;
            }
            case TALK -> {
                // 他说定规矩、聊天里列出约战：悬停在选项上拍一张，再真点它。
                look(client);
                if (!choices.offered() || !choices.locate(client)) {
                    steady = 0;
                    return;
                }
                choices.hover(client);
                if (++steady < SETTLE) {
                    return;
                }
                steady = 0;
                capture(client, "terms", () -> {
                    choices.click(client);
                    client.gui.setScreen(null);
                    stage = Stage.AGREE;
                });
            }
            case AGREE -> {
                if (server.submit(() -> StoryChat.wuxia.hall.active(id)).join()) {
                    wait = 0;
                    stage = Stage.FIGHT;
                }
            }
            case FIGHT -> fight(client, server);
            case WON -> {
                if (++steady < SETTLE) {
                    return;
                }
                steady = 0;
                look(client);
                // 席次存档那一屏里，「榜上近况」一行有他败后在养伤。
                capture(client, "ladder", () -> {
                    client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
                    server.submit(this::talk).join();
                    stage = Stage.GREET;
                });
            }
            case GREET -> {
                // 胜过他以后再找他说话：他记着这一场，先说一句见面话，再说不必再比。
                look(client);
                if (++steady < SETTLE) {
                    return;
                }
                steady = 0;
                capture(client, "greeting", () -> {
                    client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
                    server.submit(() -> scene.move(scene.village.bell().west(VIEW_BACK))).join();
                    stage = Stage.BELL;
                });
            }
            case BELL -> {
                // 回钟边点钟：状态行后面是榜上近况和钟边听来的传闻。这口钟要先登记成村庄，点了才有回应。
                var bell = scene.village.bell();
                if (!rung) {
                    if (!server.submit(() -> scene.ready()).join()) {
                        return;
                    }
                    if (server.submit(() -> StoryNotables.rumors(server).isEmpty()).join()) {
                        throw new IllegalStateException("胜过关泊声以后钟边没有传闻");
                    }
                    server.submit(() -> {
                        // 这段拍的是钟边的戏，不是走来：先背对钟叫齐三人（没人看得见就当场站到位），再敲钟开场。
                        scene.gatherOutOfSight();
                        scene.ringBell();
                        scene.move(bell.west(VIEW_BACK));
                    }).join();
                    rung = true;
                    steady = 0;
                    return;
                }
                client.player.lookAt(Anchor.EYES, Vec3.atCenterOf(bell));
                if (!client.levelRenderer.isSectionCompiledAndVisible(bell)) {
                    steady = 0;
                    return;
                }
                if (++steady < SETTLE) {
                    return;
                }
                steady = 0;
                capture(client, "rumor", () -> finish(client, ""));
            }
            default -> { }
        }
    }

    private void fight(Minecraft client, MinecraftServer server) {
        // 隔开了打：上前打一下、退开，等过一串连击的时限再来；三下落实占第三席。
        look(client);
        if (server.submit(() -> journey().getSeat() == WuxiaRules.THIRD_SEAT).join()) {
            server.submit(() -> {
                var player = scene.player;
                player.level().getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(),
                        "meridian progression jianghu");
            }).join();
            stage = Stage.WON;
            return;
        }
        if (!server.submit(() -> StoryChat.wuxia.hall.active(id)).join()) {
            throw new IllegalStateException("院子里的场次提前收了 " + journey().getMatchesMap()
                    + " " + StoryChat.wuxia.hall.trail(id));
        }
        if (wait-- > 0) {
            return;
        }
        server.submit(() -> {
            var guan = WuxiaHall.actor(scene.player.level()).orElseThrow();
            scene.move(guan.blockPosition().east());
            scene.player.lookAt(Anchor.EYES, guan.getEyePosition());
            scene.player.attack(guan);
            scene.player.swing(InteractionHand.MAIN_HAND);
            scene.move(guan.blockPosition().east(BACK_OFF));
            scene.player.lookAt(Anchor.EYES, guan.getEyePosition());
        }).join();
        wait = APART;
    }

    private ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayer(id);
    }

    private boolean prepare(ServerPlayer player) {
        if (player == null || CrisisEncounters.current(player).isEmpty()) {
            return false;
        }
        var server = player.level().getServer();
        var commands = server.getCommands();
        commands.performPrefixedCommand(server.createCommandSourceStack(),
                "meridian debug origin set " + player.getScoreboardName() + " " + PhysiqueScene.ORDINARY);
        commands.performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        // 和平难度下他那一掌打不到人；超平坦世界里的史莱姆碰到任一方都算搅场：关掉自然刷怪，清走已在场的敌对生物。
        server.setDifficulty(Difficulty.NORMAL, true /* forced */);
        var level = server.overworld();
        level.getGameRules().set(GameRules.SPAWN_MONSTERS, false /* value */, server);
        var enemies = new ArrayList<Entity>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof Enemy) {
                enemies.add(entity);
            }
        }
        enemies.forEach(Entity::discard);
        scene = new WuxiaScene(player, player.blockPosition().east(AWAY));
        var bell = scene.village.bell();
        var origin = new BlockPos(bell.getX() - HALL_WEST, HALL_FLOOR, bell.getZ() - COURTYARD.getZ());
        place(level, origin);
        center = origin.offset(COURTYARD);
        WuxiaHall.assign(level, center);
        StoryChat.wuxia.records.change(player, (journey, day) -> WuxiaRules.start(journey, Path.SWORD,
                Path.SWORD.aptitude).flatMap(WuxiaRules::introduce).flatMap(next -> WuxiaRules.settle(next,
                Fare.REFUND)).map(next -> WuxiaRules.finish(WuxiaRules.finish(next, Master.HE_DENGCAO, Outcome.WON,
                day), Master.YE_TINGJIANG, Outcome.WON, day)));
        scene.move(center.east(2));
        return true;
    }

    private static void place(ServerLevel level, BlockPos origin) {
        var template = level.getStructureManager().get(TEMPLATE).orElseThrow();
        var size = template.getSize();
        for (int x = 0; x < size.getX(); x += 16) {
            for (int z = 0; z < size.getZ(); z += 16) {
                level.getChunkAt(origin.offset(x, 0, z));
            }
        }
        template.placeInWorld(level, origin, origin, new StructurePlaceSettings(), RandomSource.create(0),
                Block.UPDATE_CLIENTS);
    }

    /** 潜行找他说话，再退开几步，他和头顶的话都入画。 */
    private void talk() {
        var player = scene.player;
        var guan = WuxiaHall.actor(player.level()).orElseThrow();
        guan.setCustomNameVisible(true /* visible */);
        scene.move(guan.blockPosition().east());
        player.lookAt(Anchor.EYES, guan.getEyePosition());
        player.setShiftKeyDown(true /* sneaking */);
        UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, guan, null);
        player.setShiftKeyDown(false /* sneaking */);
        scene.move(guan.blockPosition().east(VIEW_BACK));
        player.lookAt(Anchor.EYES, guan.getEyePosition());
    }

    private WuxiaJourney journey() {
        return StoryChat.wuxia.records.read(scene.player).orElseThrow();
    }

    private Optional<Entity> guan(Minecraft client) {
        var identity = WuxiaHall.GROUND.identity(center);
        for (var entity : client.level.entitiesForRendering()) {
            if (entity.getUUID().equals(identity)) {
                return Optional.of(entity);
            }
        }
        return Optional.empty();
    }

    private void look(Minecraft client) {
        guan(client).ifPresent(entity -> client.player.lookAt(Anchor.EYES, entity.getEyePosition()));
    }

    private void capture(Minecraft client, String name, Runnable then) {
        capturing = true;
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(java.nio.file.Path.of("../" + SCENE + "-" + name + ".png"));
                client.execute(() -> {
                    capturing = false;
                    try {
                        then.run();
                    } catch (RuntimeException failed) {
                        finish(client, failed.toString());
                    }
                });
            } catch (IOException failed) {
                client.execute(() -> finish(client, failed.toString()));
            }
        });
    }

    private void finish(Minecraft client, String error) {
        stage = Stage.DONE;
        capturing = false;
        try {
            Files.writeString(java.nio.file.Path.of("../clienttest-results.txt"),
                    "success=" + error.isEmpty() + "\nerror=" + error);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        if (client.level != null) {
            client.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
        }
        client.stop();
    }
}
