package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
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
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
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

/**
 * 榜首实拍：超平坦世界里在村钟西边放下用户搭的河湾练武场（江湖布局用的同一份模板），场地中心照布局取占地中心、
 * 模板地面那一层，他站到练武场上。平常出身问剑、证钱已退，第五到第二席照正式约战的结果记下；人进练武场，潜行找费听潮说话，
 * 真点 [下场连比两场] 开场，拍一张；第一场站着看他使完三式，第二场他上前时起守式、接住一剑收架打中他，三回占榜首，
 * 跑一遍 /meridian progression jianghu，拍席次存档。
 */
public final class WuxiaRiverClient implements ClientModInitializer {
    private enum Stage { PREPARE, ARRIVE, TALK, AGREE, FIGHT, WON, DONE }

    private static final String SCENE = "wuxia_river";
    private static final int LIMIT = 8000;
    private static final int SETTLE = 24;
    private static final int AWAY = 96;
    /** 练武场放在钟西边这么远，不压钟边三人。 */
    private static final int RIVER_WEST = 130;
    /** 超平坦地面在 y −61（草皮），模板地面那一层是第 3 层：脚下第 4 层对齐 y −60。 */
    private static final int RIVER_FLOOR = -64;
    /** 模板占地中心、地面那一层（无旋转）：和江湖布局给的 anchor 同一格，场面在它上面四层。 */
    private static final BlockPos ANCHOR = new BlockPos(56, 3, 50);
    private static final Identifier TEMPLATE = Identifier.parse("meridian_story:jianghu/river_training");
    private static final int VIEW_BACK = 3;
    private static final String STEP = "meridian_story:side_step";
    private final ChatChoices choices = new ChatChoices(WuxiaRoad.ACTION);
    private Stage stage = Stage.PREPARE;
    private boolean capturing;
    private WuxiaScene scene;
    private BlockPos center;
    private java.util.UUID id;
    private int ticks;
    private int steady;
    private int wait;
    /** 第二场已经应对过几式。 */
    private int answered;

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
                throw new IllegalStateException("练武场实拍超时 " + stage);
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
                // 人进练武场，等费听潮到场、场子画好。
                boolean there = server.submit(() -> WuxiaRiver.GROUND.actor(server.overworld()).isPresent()).join();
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
                // 他说定两场、聊天里列出约战：悬停在选项上拍一张，再真点它。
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
                if (server.submit(() -> StoryChat.wuxia.river.active(id)).join()) {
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
                capture(client, "ladder", () -> finish(client, ""));
            }
            default -> { }
        }
    }

    private void fight(Minecraft client, MinecraftServer server) {
        // 第一场站着看他使完三式；第二场在拍上错步化开、打中他，三着占榜首。
        look(client);
        if (server.submit(() -> journey().getSeat() == WuxiaRules.FIRST_SEAT).join()) {
            server.submit(() -> {
                var player = scene.player;
                player.level().getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(),
                        "meridian progression jianghu");
            }).join();
            stage = Stage.WON;
            return;
        }
        if (!server.submit(() -> StoryChat.wuxia.river.active(id)).join()) {
            throw new IllegalStateException("练武场上的场次提前收了 " + journey().getMatchesMap()
                    + " " + StoryChat.wuxia.river.trail(id));
        }
        if (wait-- > 0) {
            return;
        }
        server.submit(() -> {
            // 第一场站着看。第二场：他每出一式，顿剑直刺就在拍上错步（客户端真走这一步），撤步回撩就退开不接；
            // 化开以后每刻打他一下，宿主缓过来、打中算上为止。
            var fei = WuxiaRiver.GROUND.actor(scene.player.level()).orElseThrow(() -> new IllegalStateException(
                    "费听潮不在场 " + StoryChat.wuxia.river.trail(id)));
            var player = scene.player;
            player.lookAt(Anchor.EYES, fei.getEyePosition());
            if (StoryChat.wuxia.river.window(id)) {
                player.attack(fei);
                player.connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
                return;
            }
            int forms = StoryChat.wuxia.river.trail(id).orElse("").split("第2场第", -1).length - 1;
            var casting = StoryChat.wuxia.river.casting(id);
            if (forms > answered && casting.isPresent()) {
                answered = forms;
                if (casting.get().equals(WuxiaRiver.LIFT)) {
                    var away = player.position().subtract(fei.position()).multiply(1, 0, 1).normalize().scale(4);
                    var to = player.position().add(away);
                    player.teleportTo(to.x, to.y, to.z);
                } else {
                    YunxiForms.cast(player, STEP);
                }
            }
        }).join();
        wait = 0;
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
        var origin = new BlockPos(bell.getX() - RIVER_WEST, RIVER_FLOOR, bell.getZ() - ANCHOR.getZ());
        place(level, origin);
        center = origin.offset(ANCHOR);
        WuxiaRiver.assign(level, center);
        StoryChat.wuxia.records.change(player, (journey, day) -> WuxiaRules.start(journey, Path.SWORD,
                Path.SWORD.aptitude).flatMap(WuxiaRules::introduce).flatMap(next -> WuxiaRules.settle(next,
                Fare.REFUND)).map(next -> WuxiaRules.finish(WuxiaRules.finish(WuxiaRules.finish(next,
                Master.HE_DENGCAO, Outcome.WON, day), Master.YE_TINGJIANG, Outcome.WON, day), Master.GUAN_BOSHENG,
                Outcome.WON, day)).map(next -> WuxiaRules.finish(next, Master.JIANG_ZHAOYAN, Outcome.WON, day)));
        // 错步要学会、要握剑。
        TechniqueFabric.service().learn(player.getUUID(), STEP);
        player.setItemInHand(InteractionHand.MAIN_HAND, new net.minecraft.world.item.ItemStack(
                net.minecraft.world.item.Items.IRON_SWORD));
        WuxiaRiver.GROUND.post(level).ifPresent(post -> scene.move(post.east(2)));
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
        var fei = WuxiaRiver.GROUND.actor(player.level()).orElseThrow();
        fei.setCustomNameVisible(true /* visible */);
        scene.move(fei.blockPosition().east());
        player.lookAt(Anchor.EYES, fei.getEyePosition());
        player.setShiftKeyDown(true /* sneaking */);
        UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, fei, null);
        player.setShiftKeyDown(false /* sneaking */);
        scene.move(fei.blockPosition().east(VIEW_BACK));
        player.lookAt(Anchor.EYES, fei.getEyePosition());
    }

    private WuxiaJourney journey() {
        return StoryChat.wuxia.records.read(scene.player).orElseThrow();
    }

    private Optional<Entity> fei(Minecraft client) {
        var identity = WuxiaRiver.GROUND.identity(center);
        for (var entity : client.level.entitiesForRendering()) {
            if (entity.getUUID().equals(identity)) {
                return Optional.of(entity);
            }
        }
        return Optional.empty();
    }

    private void look(Minecraft client) {
        fei(client).ifPresent(entity -> client.player.lookAt(Anchor.EYES, entity.getEyePosition()));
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
